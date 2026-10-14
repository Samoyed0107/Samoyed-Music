package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The qualified Lite leaf supports direct progressive HTTPS, with no inherited HTTP authority. */
@UnstableApi
internal class LiteAudioMediaDataSource(private val guard: RemotePlaybackSourceGuard) : BaseDataSource(true) {
    private var response: Response? = null
    private var input: InputStream? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var started = false
    @Volatile private var activeCall: okhttp3.Call? = null

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        requireCurrent()
        val headers = dataSpec.httpRequestHeaders
        // ProgressiveMediaPeriod adds this internal marker. It is never inherited by the CDN Call.
        val internalIcyMarker = headers.size == 1 && headers.entries.single().let { it.key.equals("Icy-MetaData", true) && it.value == "1" }
        if (dataSpec.uri.toString() != guard.exactUri || dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET ||
            dataSpec.httpBody != null || (headers.isNotEmpty() && !internalIcyMarker)) throw IOException("Lite source transport policy rejected")
        val builder = Request.Builder().url(guard.exactUri).get()
        if (dataSpec.position > 0 || dataSpec.length != C.LENGTH_UNSET.toLong()) {
            val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) "" else (dataSpec.position + dataSpec.length - 1).toString()
            builder.header("Range", "bytes=${dataSpec.position}-$end")
        }
        val call = CLIENT.newCall(builder.build())
        activeCall = call
        val reply = call.execute()
        response = reply
        requireCurrent()
        if (reply.code !in setOf(200, 206) || (dataSpec.position > 0 && reply.code != 206)) {
            close()
            throw IOException("Lite source HTTP admission rejected")
        }
        val body = reply.body ?: throw IOException("Lite source body missing")
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else body.contentLength()
        input = body.byteStream()
        started = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        requireCurrent()
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val amount = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(remaining, length.toLong()).toInt()
        val count = input?.read(buffer, offset, amount) ?: throw IOException("Lite source is closed")
        requireCurrent()
        if (count == -1) return C.RESULT_END_OF_INPUT
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= count
        bytesTransferred(count)
        return count
    }

    private fun requireCurrent() {
        if (!guard.isCurrent()) {
            close()
            throw IOException("Lite source authority expired")
        }
    }

    override fun getUri(): Uri? = response?.let { Uri.parse(guard.exactUri) }
    override fun close() {
        activeCall?.cancel()
        activeCall = null
        input = null
        response?.close()
        response = null
        if (started) { started = false; transferEnded() }
    }

    private companion object {
        val CLIENT = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES).proxy(Proxy.NO_PROXY)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
}
