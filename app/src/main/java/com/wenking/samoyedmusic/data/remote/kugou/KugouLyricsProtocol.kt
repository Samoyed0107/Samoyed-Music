package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal enum class KugouLyricFormat(val queryValue: String) {
    Krc("krc"),
    Lrc("lrc"),
}

internal class KugouLyricsSearchRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(
        songRef: RemoteCatalogRef,
        fileHash: String,
        durationMs: Long,
    ): Request {
        require(songRef.provider == RemoteCatalogProvider.Kugou) {
            "Kugou lyrics search requires a Kugou catalog reference."
        }
        require(songRef.entityKind == RemoteCatalogEntityKind.Song) {
            "Kugou lyrics search requires a Song catalog reference."
        }
        val normalizedHash = fileHash.trim().takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Kugou lyrics search requires a Song hash.")
        require(durationMs >= 0L) { "Kugou lyrics durationMs must be non-negative." }

        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "album_audio_id" to songRef.nativeId,
            "appid" to KUGOU_APP_ID,
            "clienttime" to clientTime,
            "clientver" to KUGOU_CLIENT_VERSION,
            "duration" to durationMs.toString(),
            "hash" to normalizedHash,
            "keyword" to "",
            "mid" to context.mid,
            "userid" to context.userId,
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters)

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
    ): Request {
        val normalizedId = lyricId.trim().takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Kugou lyrics download requires a lyric ID.")
        val normalizedAccessKey = accessKey.trim().takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Kugou lyrics download requires an access key.")
        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "accesskey" to normalizedAccessKey,
            "appid" to KUGOU_APP_ID,
            "charset" to "utf8",
            "client" to "mobi",
            "clienttime" to clientTime,
            "clientver" to KUGOU_CLIENT_VERSION,
            "fmt" to format.queryValue,
            "id" to normalizedId,
            "mid" to context.mid,
            "userid" to context.userId,
            "ver" to "1",
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters)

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
