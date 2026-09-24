package com.wenking.samoyedmusic.feature.cloud.provider.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadResult
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import java.io.IOException
import java.math.BigInteger
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException

internal class KugouCloudReadRepository(
    private val requestFactory: KugouCloudReadRequestFactory = KugouCloudReadRequestFactory(),
    private val pageSize: Int = 30,
    private val maxPages: Int = 200,
) : CloudReadRepository {
    init {
        require(pageSize in 1..100)
        require(maxPages in 1..1_000)
    }

    override suspend fun load(context: AuthenticatedRequestContext): CloudReadResult {
        if (context.provider != AccountProvider.KUGOU || context.accountIdentity.provider != AccountProvider.KUGOU) {
            return invalid()
        }
        val items = mutableListOf<CloudProviderItem>()
        val firstByMembership = linkedMapOf<CloudMembershipId, CloudProviderItem>()
        var frozenTotal: Long? = null
        var rawRows = 0L

        for (page in 1..maxPages) {
            val response = when (val executed = execute(context, requestFactory.page(page, pageSize))) {
                is PageExecution.Failure -> return CloudReadResult.Failure(executed.failure)
                is PageExecution.Success -> executed.response
            }
            val pageEvidence = when (val parsed = parsePage(response, context)) {
                is PageParse.Failure -> return CloudReadResult.Failure(parsed.failure)
                is PageParse.Success -> parsed.value
            }
            if (pageEvidence.items.size > pageSize) return invalid()
            val expectedTotal = frozenTotal
            if (expectedTotal == null) frozenTotal = pageEvidence.providerTotal
            else if (expectedTotal != pageEvidence.providerTotal) return invalid()

            for (item in pageEvidence.items) {
                val previous = firstByMembership[item.membershipId]
                if (previous != null && previous != item) return invalid()
                if (previous == null) firstByMembership[item.membershipId] = item
                items += item
            }
            rawRows += pageEvidence.items.size
            val total = frozenTotal ?: pageEvidence.providerTotal
            if (rawRows > total) return invalid()
            if (rawRows < total && pageEvidence.items.size < pageSize) return invalid()
            if (rawRows == total) {
                return CloudReadResult.Success(
                    CloudReadSnapshot(
                        accountIdentity = context.accountIdentity,
                        sessionGeneration = context.sessionGeneration,
                        providerTotal = total,
                        orderedItems = items.toList(),
                    ),
                )
            }
        }
        return invalid()
    }

    private suspend fun execute(
        context: AuthenticatedRequestContext,
        request: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest,
    ): PageExecution = try {
        val response = context.executor.execute(request)
        when (response.statusCode) {
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> PageExecution.Failure(CloudReadFailure.Stale)
            429 -> PageExecution.Failure(CloudReadFailure.RateLimited)
            599 -> PageExecution.Failure(CloudReadFailure.Network)
            in 200..299 -> PageExecution.Success(response)
            else -> PageExecution.Failure(
                CloudReadFailure.ProviderFailure(response.statusCode, "HTTP ${response.statusCode}"),
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SocketTimeoutException) {
        PageExecution.Failure(CloudReadFailure.Timeout)
    } catch (_: IOException) {
        PageExecution.Failure(CloudReadFailure.Network)
    } catch (_: Exception) {
        PageExecution.Failure(CloudReadFailure.Network)
    }

    private fun parsePage(response: AuthenticatedResponse, context: AuthenticatedRequestContext): PageParse {
        return try {
        val root = JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: return PageParse.Failure(CloudReadFailure.InvalidResponse)
        val status = root.longOrNull("status") ?: return PageParse.Failure(CloudReadFailure.InvalidResponse)
        val code = root.firstInt("error_code", "errcode", "code")
        val message = root.firstText("error_msg", "errmsg", "message", "msg", "error")
        if (status != 1L || (code != null && code != 0)) {
            return PageParse.Failure(mapProviderFailure(code, message, root))
        }
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: return PageParse.Failure(CloudReadFailure.InvalidResponse)
        val total = data.longOrNull("total")?.takeIf { it >= 0L }
            ?: return PageParse.Failure(CloudReadFailure.InvalidResponse)
        val list = data.get("list")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?: return PageParse.Failure(CloudReadFailure.InvalidResponse)
        val mapped = ArrayList<CloudProviderItem>(list.size())
        for (element in list) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return PageParse.Failure(CloudReadFailure.InvalidResponse)
            mapped += mapRow(row, context)
        }
            PageParse.Success(CloudPageEvidence(total, mapped))
        } catch (_: InvalidCloudResponse) {
            PageParse.Failure(CloudReadFailure.InvalidResponse)
        } catch (_: RuntimeException) {
            PageParse.Failure(CloudReadFailure.InvalidResponse)
        }
    }

    private fun mapRow(row: JsonObject, context: AuthenticatedRequestContext): CloudProviderItem {
        val providerKvId = row.opaqueScalar("kv_id") ?: throw InvalidCloudResponse()
        val nativeId = canonicalNativeSongId(row)
        val providerHash = row.text("hash")
        val standardHash = row.text("hash_std")
        val audioId = row.opaqueScalar("audio_id")
        val albumAudioId = row.opaqueScalar("album_audio_id")
        val rawFlag = row.opaqueScalar("flag")
        val sizeBytes = if (row.has("size")) {
            row.longOrNull("size")?.takeIf { it >= 0L } ?: throw InvalidCloudResponse()
        } else null
        val fileName = row.firstText("filename", "file_name")
        val song = nativeId?.let { id ->
            val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id)
            Song(
                id = ref.canonicalId(),
                hash = providerHash,
                title = row.firstText("songname", "song_name", "name", "filename", "file_name").orEmpty(),
                artist = row.firstText("singername", "singer_name", "singer", "artist").orEmpty(),
                album = row.firstText("album_name", "albumname"),
                artworkUrl = null,
                durationMs = null,
                quality = AudioQuality.Unknown,
                playbackAccess = PlaybackAccess.Unresolved,
            )
        }
        return CloudProviderItem(
            membershipId = CloudMembershipId(context.accountIdentity, providerKvId),
            canonicalSong = song,
            providerHash = providerHash,
            providerStandardHash = standardHash,
            audioId = audioId,
            albumAudioId = albumAudioId,
            rawFlag = rawFlag,
            sizeBytes = sizeBytes,
            fileName = fileName,
        )
    }

    private fun canonicalNativeSongId(row: JsonObject): String? {
        var agreed: BigInteger? = null
        for (alias in SONG_ID_ALIASES) {
            if (!row.has(alias)) continue
            val element = row.get(alias)
            val text = element?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber) }
                ?.asString?.trim()?.takeIf(String::isNotEmpty) ?: throw InvalidCloudResponse()
            if (!text.all(Char::isDigit)) throw InvalidCloudResponse()
            val candidate = text.toBigIntegerOrNull()?.takeIf { it > BigInteger.ZERO } ?: throw InvalidCloudResponse()
            if (agreed != null && agreed != candidate) throw InvalidCloudResponse()
            agreed = candidate
        }
        return agreed?.toString()
    }

    private fun mapProviderFailure(code: Int?, message: String?, root: JsonObject): CloudReadFailure = when (code) {
        20017 -> CloudReadFailure.SessionExpired
        20028 -> root.firstText("ssaCode", "ssa_code")
            ?.let(CloudReadFailure::RiskVerificationRequired)
            ?: CloudReadFailure.ProviderFailure(code, message)
        else -> CloudReadFailure.ProviderFailure(code, message)
    }

    private fun invalid(): CloudReadResult = CloudReadResult.Failure(CloudReadFailure.InvalidResponse)

    private sealed interface PageExecution {
        data class Success(val response: AuthenticatedResponse) : PageExecution
        data class Failure(val failure: CloudReadFailure) : PageExecution
    }

    private sealed interface PageParse {
        data class Success(val value: CloudPageEvidence) : PageParse
        data class Failure(val failure: CloudReadFailure) : PageParse
    }

    private data class CloudPageEvidence(
        val providerTotal: Long,
        val items: List<CloudProviderItem>,
    )

    private class InvalidCloudResponse : RuntimeException()

    private companion object {
        val SONG_ID_ALIASES = listOf("mixsongid", "mix_song_id", "mxid", "MixSongID", "album_audio_id")
    }
}

private fun JsonObject.text(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber) }
        ?.asString?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.firstText(vararg keys: String): String? = keys.firstNotNullOfOrNull(::text)

private fun JsonObject.opaqueScalar(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber) }
        ?.asString?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.longOrNull(key: String): Long? = text(key)?.toLongOrNull()

private fun JsonObject.firstInt(vararg keys: String): Int? = keys.firstNotNullOfOrNull { text(it)?.toIntOrNull() }
