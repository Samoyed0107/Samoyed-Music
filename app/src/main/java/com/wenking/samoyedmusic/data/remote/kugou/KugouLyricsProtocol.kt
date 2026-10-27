package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
import com.wenking.samoyedmusic.core.remote.KugouBackend
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal enum class KugouLyricFormat(val queryValue: String) {
    Krc("krc"),
    Lrc("lrc"),
}

internal data class KugouLyricsRequestProfile(
    val backend: KugouBackend,
    val appId: String,
    val clientVersion: String,
    val signingProfile: KugouSigningProfile,
)

internal fun kugouLyricsRequestProfile(backend: KugouBackend): KugouLyricsRequestProfile = when (backend) {
    KugouBackend.STANDARD -> KugouRequestProfiles.STANDARD_MAIN_1005_20489.let {
        KugouLyricsRequestProfile(backend, it.appId, it.clientVersion, it.signingProfile)
    }
    KugouBackend.LITE -> KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520.let {
        KugouLyricsRequestProfile(backend, it.appId, it.clientVersion, it.signingProfile)
    }
}

internal class KugouLyricsSearchRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(evidence: LyricsLookupEvidence): Request {
        val profile = kugouLyricsRequestProfile(evidence.backend)
        val normalizedHash = evidence.hash?.trim()?.takeIf(String::isNotEmpty)
        val normalizedKeyword = evidence.keyword?.trim()?.takeIf(String::isNotEmpty)
        require(normalizedHash != null || normalizedKeyword != null) {
            "Kugou lyrics search requires a usable hash or keyword."
        }
        val albumAudioId = evidence.providerAlbumAudioId?.trim()?.takeIf(String::isNotEmpty) ?: "0"
        val durationMs = evidence.durationMs ?: 0L
        require(durationMs >= 0L) { "Kugou lyrics durationMs must be non-negative." }

        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "album_audio_id" to albumAudioId,
            "appid" to profile.appId,
            "clienttime" to clientTime,
            "clientver" to profile.clientVersion,
            "duration" to durationMs.toString(),
            "hash" to normalizedHash.orEmpty(),
            "keyword" to normalizedKeyword.orEmpty(),
            "mid" to context.mid,
            "userid" to context.userId,
        )
        parameters["signature"] = profile.signingProfile.sign(parameters)

        val url = "https://lyrics.kugou.com/v1/search"
            .toHttpUrl()
            .newBuilder()
            .apply {
                parameters.forEach { (key, value) -> addQueryParameter(key, value) }
            }
            .build()

        return Request.Builder()
            .url(url)
            .get()
            .kugouAndroidHeaders(context = context, clientTime = clientTime)
            .build()
    }
}

internal class KugouLyricsDownloadRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(
        lyricId: String,
        accessKey: String,
        format: KugouLyricFormat = KugouLyricFormat.Krc,
        backend: KugouBackend = KugouBackend.STANDARD,
    ): Request {
        val profile = kugouLyricsRequestProfile(backend)
        val normalizedId = lyricId.trim().takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Kugou lyrics download requires a lyric ID.")
        val normalizedAccessKey = accessKey.trim().takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Kugou lyrics download requires an access key.")
        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "accesskey" to normalizedAccessKey,
            "appid" to profile.appId,
            "charset" to "utf8",
            "client" to "mobi",
            "clienttime" to clientTime,
            "clientver" to profile.clientVersion,
            "fmt" to format.queryValue,
            "id" to normalizedId,
            "mid" to context.mid,
            "userid" to context.userId,
            "ver" to "1",
        )
        parameters["signature"] = profile.signingProfile.sign(parameters)

        val url = "https://lyrics.kugou.com/download"
            .toHttpUrl()
            .newBuilder()
            .apply {
                parameters.forEach { (key, value) -> addQueryParameter(key, value) }
            }
            .build()

        return Request.Builder()
            .url(url)
            .get()
            .kugouAndroidHeaders(context = context, clientTime = clientTime)
            .build()
    }
}
