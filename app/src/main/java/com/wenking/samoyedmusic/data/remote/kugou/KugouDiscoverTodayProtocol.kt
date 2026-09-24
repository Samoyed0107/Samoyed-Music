package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val KUGOU_DISCOVER_TODAY_URL = "https://gateway.kugou.com/everyday_song_recommend"
private const val KUGOU_DISCOVER_TODAY_ROUTER = "everydayrec.service.kugou.com"

internal class KugouDiscoverTodayRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(): Request {
        val clientTime = clockSeconds().toString()
        val parameters = commonDiscoverParameters(context, clientTime).apply {
            put("platform", "ios")
        }
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val url = KUGOU_DISCOVER_TODAY_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(ByteArray(0).toRequestBody())
            .kugouAndroidHeaders(
                router = KUGOU_DISCOVER_TODAY_ROUTER,
                context = context,
                clientTime = clientTime,
            )
            .build()
    }
}
