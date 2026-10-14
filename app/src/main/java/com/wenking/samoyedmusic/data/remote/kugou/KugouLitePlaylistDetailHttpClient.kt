package com.wenking.samoyedmusic.data.remote.kugou

import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.GzipSource
import okio.InflaterSource
import okio.Source
import java.util.zip.Inflater

/** One wire exchange per operation, including OkHttp's internal 503/421/407 follow-up paths. */
internal fun newKugouLitePlaylistDetailHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .callTimeout(15, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .proxy(Proxy.NO_PROXY)
    .authenticator(Authenticator.NONE)
    .proxyAuthenticator(Authenticator.NONE)
    .cookieJar(CookieJar.NO_COOKIES)
    .addInterceptor { chain ->
        val request = chain.request()
        val exchange = LiteDetailExchange()
        val response = chain.proceed(request.newBuilder().tag(LiteDetailExchange::class.java, exchange).build())
        val actualCode = exchange.code ?: response.code
        val originalBody = response.body
        // Explicit Accept-Encoding disables stock Bridge transparent decoding. The original
        // application interceptor accepts gzip/deflate; decode those encodings here, once.
        val source: Source = when (response.header("Content-Encoding")?.lowercase()) {
            null, "identity" -> originalBody.source()
            "gzip" -> GzipSource(originalBody.source())
            "deflate" -> InflaterSource(originalBody.source(), Inflater())
            else -> { response.close(); throw IOException("Unsupported Lite Detail content encoding") }
        }
        val bytes = source.use {
            val buffer = Buffer()
            while (it.read(buffer, 8192) != -1L) {
                if (buffer.size > 1_048_576) throw IOException("Lite Detail response exceeds bound")
            }
            buffer.readByteArray()
        }
        response.newBuilder().request(request).code(actualCode)
            .removeHeader("Content-Encoding").removeHeader("Content-Length")
            .body(bytes.toResponseBody(originalBody.contentType()))
            .networkResponse(response.networkResponse?.newBuilder()?.code(actualCode)?.build()).build()
    }
    .addNetworkInterceptor(LiteDetailSingleExchange)
    .build()

private class LiteDetailExchange {
    var started = false
    var code: Int? = null
}

private object LiteDetailSingleExchange : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val exchange = requireNotNull(chain.request().tag(LiteDetailExchange::class.java))
        if (exchange.started) throw IOException("Lite Playlist Detail permits one HTTP exchange")
        exchange.started = true
        val response = chain.proceed(chain.request())
        exchange.code = response.code
        return if (response.code in listOf(503, 421, 407)) response.newBuilder().code(599).build() else response
    }
}
