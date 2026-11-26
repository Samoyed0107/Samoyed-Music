package com.wenking.samoyedmusic.data.remote.kugou.profile

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.profile.provider.ProfileFailure
import com.wenking.samoyedmusic.feature.profile.provider.ProfileGender
import com.wenking.samoyedmusic.feature.profile.provider.ProfileProviderSnapshot
import com.wenking.samoyedmusic.feature.profile.provider.ProfileResult
import java.math.BigInteger

/** Shared Auth policy owns the provider URL, headers, credentials, device context and signing. */
internal object KugouProfileProtocol {
    fun logicalReadRequest(backend: KugouBackend = KugouBackend.STANDARD): AuthenticatedRequest = AuthenticatedRequest(
        backend = backend,
        purpose = AuthenticatedRequestPurpose("profile-read"),
        endpoint = "/v3/get_my_info",
        method = "POST",
    )

    fun parse(response: AuthenticatedResponse, identity: AccountIdentity): ProfileResult {
        response.safeProviderHeaders.entries
            .firstOrNull { (name, value) ->
                value.isNotBlank() && (
                    name.equals("ssa-code", ignoreCase = true) ||
                        name.equals("ssaCode", ignoreCase = true) ||
                        name.equals("eventid", ignoreCase = true) ||
                        name.equals("event-id", ignoreCase = true)
                    )
            }
            ?.value
            ?.let { return ProfileResult.Failure(ProfileFailure.RiskVerificationRequired(it)) }
        if (response.statusCode == 429) return ProfileResult.Failure(ProfileFailure.RateLimited)
        if (response.statusCode == 599) {
            val error = when {
                response.body.contains("Timeout", ignoreCase = true) -> ProfileFailure.Timeout
                response.body.contains("RateLimited", ignoreCase = true) -> ProfileFailure.RateLimited
                response.body.contains("Network", ignoreCase = true) -> ProfileFailure.Network
                else -> ProfileFailure.ProviderFailure(599, "Authenticated transport failure")
            }
            return ProfileResult.Failure(error)
        }
        if (response.statusCode !in 200..299) {
            return ProfileResult.Failure(ProfileFailure.ProviderFailure(response.statusCode, "HTTP ${response.statusCode}"))
        }
        val root = runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrNull()
            ?: return ProfileResult.Failure(ProfileFailure.InvalidResponse)
        val code: Int?
        val message: String?
        val status: Int?
        val riskEventId: String?
        try {
            code = root.optionalInt("error_code", "errcode")
            message = root.optionalString("error_msg", "errmsg", "error", "message")
            status = root.optionalInt("status")
            riskEventId = root.optionalString("ssaCode", "ssa_code", "eventid", "event_id")
        } catch (_: InvalidProfileField) {
            return invalid()
        }
        if (code != null && code != 0) {
            return ProfileResult.Failure(when (code) {
                20017 -> ProfileFailure.SessionExpired
                20028, 34139 -> riskEventId?.let(ProfileFailure::RiskVerificationRequired)
                    ?: ProfileFailure.ProviderFailure(code, message)
                else -> ProfileFailure.ProviderFailure(code, message)
            })
        }
        if (status != null && status != 1) {
            return ProfileResult.Failure(ProfileFailure.ProviderFailure(code, message ?: "Provider status=$status"))
        }
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
        val nativeId = normalizedUserId(identity.nativeUserId) ?: return ProfileResult.Failure(ProfileFailure.AccountIdentityMismatch)
        val returnedId = when (val element = data.get("userid")) {
            null -> null
            else -> if (element.isJsonNull) null else strictUserId(element) ?: return invalid()
        }
        if (returnedId != null && returnedId != nativeId) {
            return ProfileResult.Failure(ProfileFailure.AccountIdentityMismatch)
        }
        val snapshot = try {
            ProfileProviderSnapshot(
                accountIdentity = identity,
                providerReturnedUserId = returnedId,
                nickname = data.optionalString("nickname"),
                avatarUrl = data.optionalString("pic"),
                backgroundUrl = data.optionalDecorativeString("bg_pic"),
                staticBackgroundUrl = data.optionalDecorativeString("static_pic"),
                signature = data.optionalString("signature"),
                gender = data.optionalInt("gender", "sex")?.let { when (it) {
                    0 -> ProfileGender.Female
                    1 -> ProfileGender.Male
                    2 -> ProfileGender.Unknown
                    else -> null
                } },
                birthday = data.optionalString("birthday"),
                province = data.optionalString("province"),
                city = data.optionalString("city"),
                username = data.optionalString("username"),
                registrationTime = data.optionalStringOrUnsignedInteger("rtime", "reg_time"),
                followingCount = data.optionalCount("follows", "fol_num"),
                followerCount = data.optionalCount("fans", "fan_num"),
                visitorCount = data.optionalCount("visitors", "visit_total", "nvisitors"),
            )
        } catch (_: InvalidProfileField) {
            return invalid()
        }
        return ProfileResult.Success(snapshot)
    }

    private fun invalid(): ProfileResult = ProfileResult.Failure(ProfileFailure.InvalidResponse)

    private fun normalizedUserId(value: String): String? =
        value.takeIf { it.matches(Regex("[0-9]+")) }?.let { BigInteger(it).toString() }

    private fun strictUserId(element: JsonElement): String? {
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        if (!primitive.isString && !primitive.isNumber) return null
        return normalizedUserId(primitive.asString)
    }

    private fun JsonObject.optionalString(vararg names: String): String? = firstPresent(names) { element ->
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) throw InvalidProfileField()
        element.asString.trim().ifEmpty { null }
    }

    // Decorative provider fields are best effort: malformed backgrounds must not invalidate the profile.
    private fun JsonObject.optionalDecorativeString(name: String): String? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
        return element.asString.trim().ifEmpty { null }
    }

    private fun JsonObject.optionalStringOrUnsignedInteger(vararg names: String): String? = firstPresent(names) { element ->
        if (!element.isJsonPrimitive) throw InvalidProfileField()
        val primitive = element.asJsonPrimitive
        if (primitive.isString) return@firstPresent primitive.asString.trim().ifEmpty { null }
        if (!primitive.isNumber || !primitive.asString.matches(Regex("[0-9]+"))) throw InvalidProfileField()
        primitive.asString
    }

    private fun JsonObject.optionalInt(vararg names: String): Int? = firstPresent(names) { element ->
        if (!element.isJsonPrimitive || (!element.asJsonPrimitive.isNumber && !element.asJsonPrimitive.isString)) {
            throw InvalidProfileField()
        }
        element.asString.trim().ifEmpty { return@firstPresent null }
            .takeIf { it.matches(Regex("-?[0-9]+")) }?.toIntOrNull() ?: throw InvalidProfileField()
    }

    private fun JsonObject.optionalCount(vararg names: String): Long? = firstPresent(names) { element ->
        if (!element.isJsonPrimitive || (!element.asJsonPrimitive.isNumber && !element.asJsonPrimitive.isString)) {
            throw InvalidProfileField()
        }
        element.asString.trim().ifEmpty { return@firstPresent null }
            .takeIf { it.matches(Regex("[0-9]+")) }?.toLongOrNull() ?: throw InvalidProfileField()
    }

    private inline fun <T> JsonObject.firstPresent(
        names: Array<out String>,
        transform: (JsonElement) -> T?,
    ): T? {
        for (name in names) {
            val element = get(name) ?: continue
            if (element.isJsonNull) continue
            val value = transform(element)
            if (value != null) return value
        }
        return null
    }

    private class InvalidProfileField : RuntimeException()
}
