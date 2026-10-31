package com.wenking.samoyedmusic.feature.cloud.provider.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityRepository
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityResult
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacitySnapshot
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException

internal class BackendCloudCapacityRepository(
    private val standard: CloudCapacityRepository = KugouCloudCapacityRepository(
        expectedNamespace = KugouSessionNamespace.STANDARD,
        requestFactory = KugouStandardCloudCapacityRequestFactory(),
    ),
    private val lite: CloudCapacityRepository = KugouCloudCapacityRepository(
        expectedNamespace = KugouSessionNamespace.LITE,
        requestFactory = KugouLiteCloudCapacityRequestFactory(),
    ),
) : CloudCapacityRepository {
    override suspend fun load(
        context: AuthenticatedRequestContext,
        providerListVersion: Long?,
    ): CloudCapacityResult = when (context.sessionNamespace) {
        KugouSessionNamespace.STANDARD -> standard.load(context, providerListVersion)
        KugouSessionNamespace.LITE -> lite.load(context, providerListVersion)
        else -> CloudCapacityResult.Failure(CloudCapacityFailure.InvalidResponse)
    }
}

internal class KugouCloudCapacityRepository(
    private val expectedNamespace: KugouSessionNamespace,
    private val requestFactory: CloudCapacityRequestFactory,
) : CloudCapacityRepository {
    override suspend fun load(
        context: AuthenticatedRequestContext,
        providerListVersion: Long?,
    ): CloudCapacityResult {
        if (
            context.provider != AccountProvider.KUGOU ||
            context.accountIdentity.provider != AccountProvider.KUGOU ||
            context.sessionNamespace != expectedNamespace ||
            context.sessionGeneration.namespace != expectedNamespace
        ) {
            return invalid()
        }
        val request = requestFactory.request(providerListVersion)
        if (request.backend != expectedNamespace.backend) return invalid()
        val response = try {
            context.executor.execute(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            return CloudCapacityResult.Failure(CloudCapacityFailure.Timeout)
        } catch (_: IOException) {
            return CloudCapacityResult.Failure(CloudCapacityFailure.Network)
        } catch (_: Exception) {
            return CloudCapacityResult.Failure(CloudCapacityFailure.Network)
        }
        when (response.statusCode) {
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS ->
                return CloudCapacityResult.Failure(CloudCapacityFailure.Stale)
            429 -> return CloudCapacityResult.Failure(CloudCapacityFailure.RateLimited)
            599 -> return CloudCapacityResult.Failure(CloudCapacityFailure.Network)
            !in 200..299 -> return CloudCapacityResult.Failure(
                CloudCapacityFailure.ProviderFailure(response.statusCode, "HTTP ${response.statusCode}"),
            )
        }
        return parse(response.body, context)
    }

    private fun parse(body: String, context: AuthenticatedRequestContext): CloudCapacityResult {
        return try {
        val root = JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: return invalid()
        val status = root.strictLong("status") ?: return invalid()
        val code = root.optionalInt("error_code")
        val message = root.optionalText("error_msg") ?: root.optionalText("message") ?: root.optionalText("msg")
        if (status != 1L || (code != null && code != 0)) {
            return when (code) {
                20017 -> CloudCapacityResult.Failure(CloudCapacityFailure.SessionExpired)
                else -> CloudCapacityResult.Failure(CloudCapacityFailure.ProviderFailure(code, message))
            }
        }
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: return invalid()
        val usedField = data.capacityLong("used_size", allowUnknownMinusOne = true)
        if (usedField is CapacityNumber.Invalid) return invalid()
        val usedBytes = (usedField as? CapacityNumber.Value)?.value

        val providerListVersionField = data.capacityLong("list_ver")
        if (providerListVersionField is CapacityNumber.Invalid) return invalid()
        val providerListVersion = (providerListVersionField as? CapacityNumber.Value)?.value

        if (data.capacityLong("availble_size") is CapacityNumber.Invalid) return invalid()
        if (data.capacityLong("max_size") is CapacityNumber.Invalid) return invalid()

        val totalResult = when (expectedNamespace) {
            KugouSessionNamespace.STANDARD -> standardTotalBytes(data)
            KugouSessionNamespace.LITE -> TotalParse.Value(positiveValue(data.capacityLong("max_size")))
            else -> TotalParse.Invalid
        }
        if (totalResult is TotalParse.Invalid) return invalid()
        val totalBytes = (totalResult as TotalParse.Value).value
        if (usedBytes == null && totalBytes == null) return CloudCapacityResult.Unavailable
        CloudCapacityResult.Success(
            CloudCapacitySnapshot(
                accountIdentity = context.accountIdentity,
                sessionNamespace = context.sessionNamespace,
                sessionGeneration = context.sessionGeneration,
                usedBytes = usedBytes,
                totalBytes = totalBytes,
                providerListVersion = providerListVersion,
            ),
        )
        } catch (_: Exception) {
            invalid()
        }
    }

    private fun standardTotalBytes(data: JsonObject): TotalParse {
        val userTypeField = data.optionalStrictIntField("user_type")
        val userType = (userTypeField as? CapacityInt.Value)?.value
            ?: return TotalParse.Value(null)
        val key = when (userType) {
            0 -> "type_0"
            1 -> "type_1"
            2 -> "type_2"
            5 -> "type_5"
            else -> return TotalParse.Value(null)
        }
        val typeSizeElement = data.get("type_size") ?: return TotalParse.Value(null)
        if (!typeSizeElement.isJsonObject) return TotalParse.Invalid
        val selected = typeSizeElement.asJsonObject.capacityLong(key)
        return when (selected) {
            CapacityNumber.Missing -> TotalParse.Value(null)
            CapacityNumber.Invalid -> TotalParse.Invalid
            is CapacityNumber.Value -> TotalParse.Value(selected.value.takeIf { it > 0L })
        }
    }

    private fun positiveValue(field: CapacityNumber): Long? = when (field) {
        CapacityNumber.Missing,
        CapacityNumber.Invalid,
        -> null
        is CapacityNumber.Value -> field.value.takeIf { it > 0L }
    }

    private fun invalid() = CloudCapacityResult.Failure(CloudCapacityFailure.InvalidResponse)

    private sealed interface CapacityNumber {
        data object Missing : CapacityNumber
        data object Invalid : CapacityNumber
        data class Value(val value: Long) : CapacityNumber
    }

    private sealed interface CapacityInt {
        data object Missing : CapacityInt
        data object Invalid : CapacityInt
        data class Value(val value: Int) : CapacityInt
    }

    private sealed interface TotalParse {
        data object Invalid : TotalParse
        data class Value(val value: Long?) : TotalParse
    }

    private fun JsonObject.capacityLong(
        name: String,
        allowUnknownMinusOne: Boolean = false,
    ): CapacityNumber {
        val element = get(name) ?: return CapacityNumber.Missing
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return CapacityNumber.Invalid
        val raw = element.asJsonPrimitive.asString
        if (!INTEGER.matches(raw)) return CapacityNumber.Invalid
        val value = raw.toLongOrNull() ?: return CapacityNumber.Invalid
        if (allowUnknownMinusOne && value == -1L) return CapacityNumber.Missing
        if (value < 0L) return CapacityNumber.Invalid
        return CapacityNumber.Value(value)
    }

    private fun JsonObject.optionalStrictIntField(name: String): CapacityInt {
        val element = get(name) ?: return CapacityInt.Missing
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return CapacityInt.Invalid
        val raw = element.asJsonPrimitive.asString
        if (!NONNEGATIVE_INTEGER.matches(raw)) return CapacityInt.Invalid
        return raw.toIntOrNull()?.let(CapacityInt::Value) ?: CapacityInt.Invalid
    }

    private fun JsonObject.strictLong(name: String): Long? {
        val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
            ?.takeIf { it.isNumber } ?: return null
        val raw = primitive.asString
        if (!NONNEGATIVE_INTEGER.matches(raw)) return null
        return raw.toLongOrNull()
    }

    private fun JsonObject.optionalInt(name: String): Int? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) throw IllegalArgumentException()
        val raw = element.asJsonPrimitive.asString
        if (!INTEGER.matches(raw)) throw IllegalArgumentException()
        return raw.toIntOrNull() ?: throw IllegalArgumentException()
    }

    private fun JsonObject.optionalText(name: String): String? =
        get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive
            ?.takeIf { it.isString }?.asString?.takeIf(String::isNotBlank)

    private companion object {
        private val INTEGER = Regex("-?[0-9]+")
        private val NONNEGATIVE_INTEGER = Regex("[0-9]+")
    }
}
