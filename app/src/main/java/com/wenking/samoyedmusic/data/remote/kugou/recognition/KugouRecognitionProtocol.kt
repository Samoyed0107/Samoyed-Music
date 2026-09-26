package com.wenking.samoyedmusic.data.remote.kugou.recognition

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl

private const val RECOGNITION_URL = "https://gateway.kugou.com/fingerprint.service/v1/music_trackid_mulit"
private const val RECOGNITION_APP_ID = "3116"
private const val RECOGNITION_CLIENT_VERSION = "11350"
private const val RECOGNITION_APP_KEY = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
private val OCTET_STREAM = "application/octet-stream".toMediaType()

internal data class KugouRecognitionCandidate(
    val mixSongId: String?,
    val trackId: String?,
    val songName: String?,
    val singerName: String?,
    val albumName: String?,
    val artworkUrl: String?,
    val hash128: String?,
    val hash192: String?,
    val hash320: String?,
    val duration128Ms: Long?,
    val duration192Ms: Long? = null,
    val duration320Ms: Long? = null,
)

internal sealed interface RecognitionRemoteResult {
    data class Matched(val candidates: List<KugouRecognitionCandidate>) : RecognitionRemoteResult
    data object NoMatch : RecognitionRemoteResult
    data object NetworkFailure : RecognitionRemoteResult
    data object TimedOut : RecognitionRemoteResult
    data class ProviderFailure(val code: Int?, val message: String?) : RecognitionRemoteResult
}

internal fun interface RecognitionRemoteDataSource {
    suspend fun recognize(fpid: String, canonicalPcm: ByteArray): RecognitionRemoteResult
}

internal fun interface KugouRecognitionTransport {
    suspend fun execute(request: Request): RemoteDataResult<KugouHttpResponse>
}

internal class KugouRecognitionProtocol(
    private val context: KugouAnonymousContext = KugouAnonymousContext(userId = "0"),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val appKey: String = RECOGNITION_APP_KEY,
) {
    fun createRequest(fpid: String, canonicalPcm: ByteArray): Request {
        require(fpid.isNotBlank()) { "Recognition fpid must be nonblank." }
        require(canonicalPcm.isNotEmpty()) { "Recognition PCM must be nonempty." }
        val clientTime = clockSeconds().also { require(it >= 0L) }.toString()
        val parameters = linkedMapOf(
            "fpid" to fpid,
            "area_code" to "1",
            "include_unpublish" to "1",
            "userid" to "0",
            "appid" to RECOGNITION_APP_ID,
            "dfid" to context.dfid,
            "mid" to context.mid,
            "uuid" to context.uuid,
            "clientver" to RECOGNITION_CLIENT_VERSION,
            "clienttime" to clientTime,
        )
        parameters["signature"] = recognitionSignature(parameters, canonicalPcm, appKey)
        val url = RECOGNITION_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        return Request.Builder()
            .url(url)
            .post(canonicalPcm.toRequestBody(OCTET_STREAM))
            .build()
    }
}

internal class KugouRecognitionRemoteDataSource(
    private val protocol: KugouRecognitionProtocol = KugouRecognitionProtocol(),
    private val transport: KugouRecognitionTransport = defaultRecognitionTransport(),
) : RecognitionRemoteDataSource {
    override suspend fun recognize(fpid: String, canonicalPcm: ByteArray): RecognitionRemoteResult {
        val request = runCatching { protocol.createRequest(fpid, canonicalPcm) }
            .getOrElse { return RecognitionRemoteResult.ProviderFailure(null, "Invalid recognition request") }
        return when (val response = transport.execute(request)) {
            is RemoteDataResult.Failure -> response.error.toRecognitionFailure()
            is RemoteDataResult.Success -> parseRecognitionResponse(response.value)
        }
    }
}

private fun defaultRecognitionTransport(): KugouRecognitionTransport {
    val client = KugouHttpClient()
    return KugouRecognitionTransport(client::execute)
}

private fun recognitionSignature(parameters: Map<String, String>, body: ByteArray, appKey: String): String {
    require("signature" !in parameters)
    val canonical = parameters.entries.sortedBy { it.key }.joinToString(separator = "") { (key, value) -> "$key=$value" }
    val digest = MessageDigest.getInstance("MD5")
    digest.update(appKey.toByteArray(StandardCharsets.UTF_8))
    digest.update(canonical.toByteArray(StandardCharsets.UTF_8))
    digest.update(body)
    digest.update(appKey.toByteArray(StandardCharsets.UTF_8))
    return digest.digest().joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
}

private fun parseRecognitionResponse(response: KugouHttpResponse): RecognitionRemoteResult {
    if (response.statusCode !in 200..299) {
        return RecognitionRemoteResult.ProviderFailure(response.statusCode, null)
    }
    val root = runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrNull()
        ?: return RecognitionRemoteResult.ProviderFailure(null, "Malformed recognition response")
    val status = root.flexibleInt("status")
    val code = root.flexibleInt("error_code")
    val message = root.flexibleString("error_description")
    if (status != 1 || (code != null && code != 0)) {
        return RecognitionRemoteResult.ProviderFailure(code, message)
    }
    val data = root.get("data")
        ?: return RecognitionRemoteResult.ProviderFailure(code, "Recognition response omitted data")
    if (data.isJsonObject && data.asJsonObject.size() == 0) return RecognitionRemoteResult.NoMatch
    if (!data.isJsonArray) return RecognitionRemoteResult.ProviderFailure(code, "Unexpected recognition data shape")
    if (data.asJsonArray.size() == 0) return RecognitionRemoteResult.NoMatch
    val candidates = data.asJsonArray.mapNotNull { element ->
        element.takeIf(JsonElement::isJsonObject)?.asJsonObject?.toRecognitionCandidate()
    }
    return if (candidates.isEmpty()) {
        RecognitionRemoteResult.ProviderFailure(code, "Recognition candidates were malformed")
    } else {
        RecognitionRemoteResult.Matched(candidates)
    }
}

private fun RemoteDataError.toRecognitionFailure(): RecognitionRemoteResult = when (this) {
    RemoteDataError.Network -> RecognitionRemoteResult.NetworkFailure
    RemoteDataError.Timeout -> RecognitionRemoteResult.TimedOut
    is RemoteDataError.ProviderFailure -> RecognitionRemoteResult.ProviderFailure(code, message)
    else -> RecognitionRemoteResult.ProviderFailure(null, null)
}

private fun JsonObject.toRecognitionCandidate(): KugouRecognitionCandidate = KugouRecognitionCandidate(
    mixSongId = flexibleString("mixsongid"),
    trackId = flexibleString("trackid"),
    songName = flexibleString("songname"),
    singerName = flexibleString("singername"),
    albumName = albumName(),
    artworkUrl = flexibleString("union_cover"),
    hash128 = flexibleString("hash_128"),
    hash192 = flexibleString("hash_192"),
    hash320 = flexibleString("hash_320"),
    duration128Ms = flexibleLong("timelength_128"),
    duration192Ms = flexibleLong("timelength_192"),
    duration320Ms = flexibleLong("timelength_320"),
)

private fun JsonObject.albumName(): String? {
    val album = get("album") ?: return null
    return when {
        album.isJsonPrimitive -> album.asString.takeIf(String::isNotBlank)
        album.isJsonArray -> album.asJsonArray.firstOrNull()
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?.flexibleString("albumname")
        else -> null
    }
}

private fun JsonObject.flexibleString(name: String): String? = get(name)?.let { value ->
    if (value.isJsonNull || !value.isJsonPrimitive) null else runCatching { value.asString.trim() }.getOrNull()?.takeIf(String::isNotBlank)
}

private fun JsonObject.flexibleLong(name: String): Long? = flexibleString(name)?.toLongOrNull()?.takeIf { it >= 0L }
private fun JsonObject.flexibleInt(name: String): Int? = flexibleString(name)?.toIntOrNull()
