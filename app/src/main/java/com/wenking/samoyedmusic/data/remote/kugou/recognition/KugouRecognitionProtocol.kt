package com.wenking.samoyedmusic.data.remote.kugou.recognition

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouEndpointFamily
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfile
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import java.math.BigInteger
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl

private const val RECOGNITION_URL = "https://gateway.kugou.com/fingerprint.service/v1/music_trackid_mulit"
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
    private val profile: KugouRequestProfile = KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489,
) {
    init {
        require(profile.id == KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.id) {
            "Production Recognition requires the accepted Standard Recognition profile."
        }
        require(profile.id.endpointFamily == KugouEndpointFamily.RECOGNITION) {
            "Recognition profile must belong to the Recognition endpoint family."
        }
    }

    fun createRequest(fpid: String, canonicalPcm: ByteArray): Request {
        require(fpid.isNotBlank()) { "Recognition fpid must be nonblank." }
        require(canonicalPcm.isNotEmpty()) { "Recognition PCM must be nonempty." }
        val clientTime = clockSeconds().also { require(it >= 0L) }.toString()
        val parameters = linkedMapOf(
            "fpid" to fpid,
            "area_code" to "1",
            "include_unpublish" to "1",
            "useid" to "0",
            "multi_result" to "1",
            "appid" to profile.appId,
            "dfid" to context.dfid,
            "mid" to context.mid,
            "uuid" to context.uuid,
            "clientver" to profile.clientVersion,
            "clienttime" to clientTime,
        )
        parameters["signature"] = profile.sign(parameters, canonicalPcm)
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

private fun parseRecognitionResponse(response: KugouHttpResponse): RecognitionRemoteResult {
    if (response.statusCode !in 200..299) {
        return RecognitionRemoteResult.ProviderFailure(response.statusCode, null)
    }
    val root = runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrNull()
        ?: return RecognitionRemoteResult.ProviderFailure(null, "Malformed recognition response")
    val status = root.strictInt("status")
        ?: return RecognitionRemoteResult.ProviderFailure(null, "Malformed recognition response envelope")
    val code = root.strictInt("error_code")
        ?: return RecognitionRemoteResult.ProviderFailure(null, "Malformed recognition response envelope")
    val message = root.stringField("error_description")
    if (status != 1 || code != 0) {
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

private fun JsonObject.toRecognitionCandidate(): KugouRecognitionCandidate? {
    val mixSongId = authorityIdentifier("mixsongid") ?: return null
    return KugouRecognitionCandidate(
        mixSongId = mixSongId,
        trackId = nonBooleanScalarText("trackid"),
        songName = stringField("songname"),
        singerName = stringField("singername"),
        albumName = albumName(),
        artworkUrl = stringField("union_cover"),
        hash128 = stringField("hash_128"),
        hash192 = stringField("hash_192"),
        hash320 = stringField("hash_320"),
        duration128Ms = nonNegativeLong("timelength_128"),
        duration192Ms = nonNegativeLong("timelength_192"),
        duration320Ms = nonNegativeLong("timelength_320"),
    )
}

private fun JsonObject.albumName(): String? {
    val album = get("album") ?: return null
    return when {
        album.isJsonPrimitive -> album.asJsonPrimitive
            .takeIf { it.isString }
            ?.asString
            ?.trim()
            ?.takeIf(String::isNotBlank)
        album.isJsonArray -> album.asJsonArray.firstOrNull()
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?.stringField("albumname")
        else -> null
    }
}

private val SIGNED_DECIMAL_INTEGER = Regex("-?\\d+")
private val UNSIGNED_DECIMAL_INTEGER = Regex("\\d+")

private fun JsonObject.strictInt(name: String): Int? {
    val value = get(name) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    val primitive = value.asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    val raw = runCatching { primitive.asString.trim() }.getOrNull() ?: return null
    if (!SIGNED_DECIMAL_INTEGER.matches(raw)) return null
    return raw.toIntOrNull()
}

private fun JsonObject.authorityIdentifier(name: String): String? {
    val value = get(name) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    val primitive = value.asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    val raw = runCatching { primitive.asString.trim() }.getOrNull() ?: return null
    if (!UNSIGNED_DECIMAL_INTEGER.matches(raw)) return null
    return runCatching { BigInteger(raw) }
        .getOrNull()
        ?.takeIf { it.signum() >= 0 }
        ?.toString()
}

private fun JsonObject.nonBooleanScalarText(name: String): String? {
    val value = get(name) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    val primitive = value.asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    return runCatching { primitive.asString.trim() }.getOrNull()?.takeIf(String::isNotBlank)
}

private fun JsonObject.stringField(name: String): String? {
    val value = get(name) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    val primitive = value.asJsonPrimitive
    if (!primitive.isString) return null
    return runCatching { primitive.asString.trim() }.getOrNull()?.takeIf(String::isNotBlank)
}

private fun JsonObject.nonNegativeLong(name: String): Long? {
    val value = get(name) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    val primitive = value.asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    val raw = runCatching { primitive.asString.trim() }.getOrNull() ?: return null
    if (!UNSIGNED_DECIMAL_INTEGER.matches(raw)) return null
    return raw.toLongOrNull()
}
