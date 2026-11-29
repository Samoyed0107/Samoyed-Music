package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.transfer.SafeMediaRedirectSupport
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceFailure
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceResult
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

internal val CLOUD_SOURCE_RESOLVE_PURPOSE = AuthenticatedRequestPurpose("cloud-source-resolve")
internal const val CLOUD_SOURCE_RESOLVE_URL = "https://gateway.kugou.com/bsstrackercdngz/v2/query_musicclound_url"

internal fun signCloudKey(providerHash: String): String = MessageDigest.getInstance("MD5")
    .digest(("musicclound" + providerHash.lowercase() + "20026" + "ebd1ac3134c880bda6a2194537843caa0162e2e7").toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

internal fun cloudPlaybackRequest(ref: CloudPlaybackSourceRef): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.STANDARD,
    purpose = CLOUD_SOURCE_RESOLVE_PURPOSE,
    endpoint = CLOUD_SOURCE_RESOLVE_URL,
    query = linkedMapOf(
        "hash" to ref.providerHash.lowercase(), "ssa_flag" to "is_fromtrack", "version" to "20102", "ssl" to "1",
        "album_audio_id" to (ref.albumAudioId ?: "0"), "pid" to "20026", "audio_id" to (ref.audioId ?: "0"),
        "kv_id" to "2", "key" to signCloudKey(ref.providerHash), "bucket" to "musicclound",
        "name" to (ref.fileName ?: ""), "with_res_tag" to "0",
    ),
)

internal fun parseCloudPlaybackResponse(body: String): CloudPlaybackSourceResult {
    fun failed(failure: CloudPlaybackSourceFailure) = CloudPlaybackSourceResult.Failure(failure)
    val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
        ?: return failed(CloudPlaybackSourceFailure.InvalidResponse)
    val status = root.integer("status") ?: return failed(CloudPlaybackSourceFailure.InvalidResponse)
    val code = root.integer("error_code") ?: root.integer("errcode")
    if (status != 1 || (code != null && code != 0)) return failed(CloudPlaybackSourceFailure.ProviderFailure(code))
    val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        ?: return failed(CloudPlaybackSourceFailure.InvalidResponse)
    val primary = data.get("url").candidates()
    val backups = data.get("backup_url").candidates() + data.get("backupUrl").candidates()
    val selected = selectSafeCloudPlaybackUri(primary + backups)
    if (selected != null) return CloudPlaybackSourceResult.Success(RemotePlayableSource(selected, null))
    val fields = listOf("url", "backup_url", "backupUrl").mapNotNull(data::get)
    val malformed = fields.any { !it.isEmptyCloudCandidate() }
    return failed(if (malformed) CloudPlaybackSourceFailure.InvalidResponse else CloudPlaybackSourceFailure.SourceMissing)
}

/**
 * Selects the highest-priority safe Cloud media URI across primary and backup candidates,
 * preferring HTTPS over public standard-port HTTP without rewriting signed URLs.
 */
private fun selectSafeCloudPlaybackUri(candidates: List<String>): String? {
    var firstSafeHttp: String? = null
    for (candidate in candidates) {
        val parsed = parseSafeCloudPlaybackUri(candidate) ?: continue
        when (parsed.scheme?.lowercase(Locale.ROOT)) {
            "https" -> return candidate
            "http" -> if (firstSafeHttp == null) firstSafeHttp = candidate
        }
    }
    return firstSafeHttp
}

private fun JsonElement.isEmptyCloudCandidate(): Boolean = when {
    isJsonNull -> true
    isJsonPrimitive && asJsonPrimitive.isString -> asString.isBlank()
    isJsonArray -> asJsonArray.all { it.isJsonNull || (it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString.isBlank()) }
    else -> false
}

private fun JsonElement?.candidates(): List<String> = when {
    this == null || isJsonNull -> emptyList()
    isJsonPrimitive && asJsonPrimitive.isString -> listOf(asString)
    isJsonArray -> asJsonArray.flatMap { if (it.isJsonPrimitive && it.asJsonPrimitive.isString) listOf(it.asString) else emptyList() }
    else -> emptyList()
}

private fun JsonObject.integer(key: String): Int? = runCatching {
    get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { Regex("-?[0-9]+").matches(it) }?.toIntOrNull()
}.getOrNull()

internal fun isSafeCloudPlaybackUri(value: String): Boolean =
    parseSafeCloudPlaybackUri(value) != null

private fun parseSafeCloudPlaybackUri(value: String): URI? {
    if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() }) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    return uri.takeIf(SafeMediaRedirectSupport::isApprovedCloudMediaUri)
}
