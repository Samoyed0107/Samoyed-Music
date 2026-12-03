package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import java.io.EOFException
import com.wenking.samoyedmusic.core.transfer.SafeMediaRedirectSupport
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The qualified Lite leaf supports direct progressive HTTPS, with no inherited HTTP authority. */
@UnstableApi
internal class LiteAudioMediaDataSource(
    private val guard: RemotePlaybackSourceGuard,
    private val diagnosticAttempt: PlaybackDiagnosticAttempt? = null,
    private val client: OkHttpClient = CLIENT,
    private val sourceOpenFailureContext: RemoteSourceOpenAttemptContext? = null,
) : BaseDataSource(true) {
    private var response: Response? = null
    private var input: InputStream? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var started = false
    private var hasOpenedSuccessfully = false
    private var openCurrentReported = false
    private var readCurrentReported = false
    private var firstByteReported = false
    @Volatile private var activeCall: okhttp3.Call? = null

    override fun open(dataSpec: DataSpec): Long {
        openCurrentReported = false
        readCurrentReported = false
        firstByteReported = false
        transferInitializing(dataSpec)
        trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_OPEN_START)
        LiteAudioPlaybackDiagnostics.emitSourceUriStructure(diagnosticAttempt, guard.exactUri)
        requireCurrent(GuardCheck.OPEN)
        val headers = dataSpec.httpRequestHeaders
        // ProgressiveMediaPeriod adds this internal marker. It is never inherited by the CDN Call.
        val internalIcyMarker = headers.size == 1 && headers.entries.single().let { it.key.equals("Icy-MetaData", true) && it.value == "1" }
        if (dataSpec.uri.toString() != guard.exactUri) {
            trace(LiteAudioPlaybackDiagnostics.Stage.DATASPEC_URI_MISMATCH)
            throw IOException("Lite source transport policy rejected")
        }
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) {
            trace(LiteAudioPlaybackDiagnostics.Stage.DATASPEC_METHOD_REJECTED)
            throw IOException("Lite source transport policy rejected")
        }
        if (dataSpec.httpBody != null) {
            trace(LiteAudioPlaybackDiagnostics.Stage.DATASPEC_BODY_REJECTED)
            throw IOException("Lite source transport policy rejected")
        }
        if (headers.isNotEmpty() && !internalIcyMarker) {
            trace(LiteAudioPlaybackDiagnostics.Stage.DATASPEC_HEADER_REJECTED)
            throw IOException("Lite source transport policy rejected")
        }
        if (dataSpec.position < 0 || dataSpec.length < C.LENGTH_UNSET.toLong() ||
            (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.position > Long.MAX_VALUE - dataSpec.length)) {
            trace(LiteAudioPlaybackDiagnostics.Stage.DATASPEC_RANGE_INVALID)
            throw IOException("Invalid Lite byte range")
        }
        val rangeHeader = if (dataSpec.position > 0 || dataSpec.length != C.LENGTH_UNSET.toLong()) {
            val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) "" else (dataSpec.position + dataSpec.length - 1).toString()
            "bytes=${dataSpec.position}-$end"
        } else null
        val reply = try {
            SafeMediaRedirectSupport.executeWithSafeRedirects(
                client = client,
                initialUrl = guard.exactUri,
                buildRequest = { targetUrl ->
                    Request.Builder().url(targetUrl).get()
                        .apply { if (rangeHeader != null) header("Range", rangeHeader) }
                        .build()
                },
                registerCall = { call -> activeCall = call },
                isSafeRedirect = { targetUri, _ ->
                    SafeMediaRedirectSupport.isApprovedKugouMediaRedirectUri(
                        targetUri,
                        APPROVED_CLEARTEXT_AUDIO_HOSTS,
                    )
                },
                onRedirectRejection = { code ->
                    traceHttp(code)
                    throw RemoteMediaHttpException(code)
                },
            ).response
        } catch (e: RemoteMediaHttpException) {
            close()
            throw e
        } catch (e: IOException) {
            trace(classifyNetwork(e))
            val failure = eligiblePreResponseTermination(e)
            close()
            throw if (failure == null) e else RemoteSourceOpenException(
                failure, e, canRetryInPlace = !hasOpenedSuccessfully && dataSpec.position == 0L,
            )
        }
        response = reply
        requireCurrent(GuardCheck.OPEN)
        traceHttp(reply.code)
        if (dataSpec.position > 0 && reply.code == 200) {
            trace(LiteAudioPlaybackDiagnostics.Stage.RANGE_IGNORED, httpStatus = reply.code)
            close()
            throw IOException("Lite source ignored byte range")
        }
        if (reply.code !in setOf(200, 206)) {
            close()
            throw RemoteMediaHttpException(reply.code)
        }
        val body = reply.body ?: run {
            trace(LiteAudioPlaybackDiagnostics.Stage.BODY_MISSING, httpStatus = reply.code)
            close()
            throw IOException("Lite source body missing")
        }
        val contentLength = body.contentLength()
        if (reply.code == 206) {
            val match = reply.header("Content-Range")?.let { RANGE_PATTERN.matchEntire(it.trim()) }
            val start = match?.groupValues?.get(1)?.toLongOrNull()
            val end = match?.groupValues?.get(2)?.toLongOrNull()
            val totalText = match?.groupValues?.get(3)
            val total = totalText?.takeUnless { it == "*" }?.toLongOrNull()
            val rangeLength = if (start != null && end != null && end >= start) {
                val span = end - start
                if (span == Long.MAX_VALUE) null else span + 1
            } else {
                null
            }
            if (start == null || end == null || rangeLength == null || start != dataSpec.position || end < start ||
                (totalText != "*" && (total == null || total <= end)) ||
                (contentLength >= 0 && contentLength != rangeLength) ||
                (dataSpec.length != C.LENGTH_UNSET.toLong() && rangeLength > dataSpec.length)) {
                trace(LiteAudioPlaybackDiagnostics.Stage.CONTENT_RANGE_INVALID, httpStatus = reply.code)
                close()
                throw IOException("Lite source Content-Range rejected")
            }
            remaining = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> minOf(dataSpec.length, rangeLength)
                else -> rangeLength
            }
        } else if (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.position > 0) {
            close()
            throw IOException("Lite source ignored byte range")
        } else {
            remaining = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() && contentLength >= 0 ->
                    minOf(dataSpec.length, contentLength)
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                else -> contentLength
            }
        }
        input = body.byteStream()
        started = true
        hasOpenedSuccessfully = true
        transferStarted(dataSpec)
        trace(LiteAudioPlaybackDiagnostics.Stage.SOURCE_OPEN_SUCCESS, httpStatus = reply.code)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        requireCurrent(GuardCheck.READ)
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val amount = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(remaining, length.toLong()).toInt()
        val source = input ?: run {
            trace(LiteAudioPlaybackDiagnostics.Stage.FIRST_BYTE_FAILURE, "SOURCE_CLOSED")
            throw IOException("Lite source is closed")
        }
        val count = try {
            source.read(buffer, offset, amount)
        } catch (e: IOException) {
            val truncatedRange = e is ProtocolException && e.message == "unexpected end of stream" &&
                remaining != C.LENGTH_UNSET.toLong() && remaining > 0L
            val category = if (truncatedRange) {
                LiteAudioPlaybackDiagnostics.Stage.PREMATURE_EOF
            } else {
                classifyNetwork(e)
            }
            trace(category)
            if (!firstByteReported) trace(LiteAudioPlaybackDiagnostics.Stage.FIRST_BYTE_FAILURE, category.name)
            val failure = when {
                activeCall?.isCanceled() != false -> null
                e is SocketTimeoutException -> RemoteMediaLoadFailure.Timeout
                truncatedRange -> RemoteMediaLoadFailure.Network
                e is ProtocolException || e is SSLException || e is InterruptedIOException -> null
                else -> RemoteMediaLoadFailure.Network
            }
            throw if (failure == null) e else RemoteMediaLoadException(failure, "Remote audio read interrupted", e)
        }
        requireCurrent(GuardCheck.READ)
        if (count == -1) {
            if (remaining != C.LENGTH_UNSET.toLong() && remaining > 0L) {
                trace(LiteAudioPlaybackDiagnostics.Stage.PREMATURE_EOF)
                if (!firstByteReported) trace(LiteAudioPlaybackDiagnostics.Stage.FIRST_BYTE_FAILURE, "PREMATURE_EOF")
                val canceled = activeCall?.isCanceled() != false
                close()
                if (canceled) throw InterruptedIOException("Remote audio read canceled")
                throw RemoteMediaLoadException(
                    RemoteMediaLoadFailure.Network,
                    "Lite source premature EOF: declared media range was truncated",
                )
            }
            return C.RESULT_END_OF_INPUT
        }
        if (count > 0 && !firstByteReported) {
            firstByteReported = true
            trace(LiteAudioPlaybackDiagnostics.Stage.FIRST_BYTE_SUCCESS)
        }
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= count
        bytesTransferred(count)
        return count
    }

    private enum class GuardCheck { OPEN, READ }

    private fun requireCurrent(check: GuardCheck) {
        val current = guard.isCurrent()
        if (current) {
            when (check) {
                GuardCheck.OPEN -> if (!openCurrentReported) {
                    openCurrentReported = true
                    trace(LiteAudioPlaybackDiagnostics.Stage.GUARD_OPEN_CHECK_CURRENT)
                }
                GuardCheck.READ -> if (!readCurrentReported) {
                    readCurrentReported = true
                    trace(LiteAudioPlaybackDiagnostics.Stage.GUARD_READ_CHECK_CURRENT)
                }
            }
            return
        }
        trace(
            when (check) {
                GuardCheck.OPEN -> LiteAudioPlaybackDiagnostics.Stage.GUARD_OPEN_CHECK_STALE
                GuardCheck.READ -> LiteAudioPlaybackDiagnostics.Stage.GUARD_READ_CHECK_STALE
            },
        )
        if (check == GuardCheck.OPEN) {
            trace(LiteAudioPlaybackDiagnostics.Stage.GUARD_STALE_BEFORE_OPEN)
        }
        if (!current) {
            close()
            throw RemoteMediaLoadException(RemoteMediaLoadFailure.StaleGuard, "Lite source authority expired")
        }
    }

    private fun classifyNetwork(failure: IOException): LiteAudioPlaybackDiagnostics.Stage = when (failure) {
        is UnknownHostException -> LiteAudioPlaybackDiagnostics.Stage.NETWORK_DNS
        is ConnectException -> LiteAudioPlaybackDiagnostics.Stage.NETWORK_CONNECT
        is SocketTimeoutException -> LiteAudioPlaybackDiagnostics.Stage.NETWORK_TIMEOUT
        is SSLException -> LiteAudioPlaybackDiagnostics.Stage.NETWORK_SSL
        is SocketException -> LiteAudioPlaybackDiagnostics.Stage.NETWORK_RESET
        else -> LiteAudioPlaybackDiagnostics.Stage.NETWORK_OTHER
    }

    private fun eligiblePreResponseTermination(failure: IOException): RemoteSourceOpenFailureEvent? {
        val context = sourceOpenFailureContext ?: return null
        if (
            response != null ||
            started ||
            firstByteReported ||
            !guard.isCurrent() ||
            !failure.isResponseHeaderEof()
        ) {
            return null
        }
        trace(LiteAudioPlaybackDiagnostics.Stage.PRE_RESPONSE_HEADER_EOF)
        return RemoteSourceOpenFailureEvent(
            context = context,
            kind = RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
        )
    }

    private fun IOException.isResponseHeaderEof(): Boolean {
        var cursor: Throwable? = this
        var sawEof = false
        var sawUnexpectedEnd = false
        while (cursor != null) {
            if (cursor is EOFException) sawEof = true
            if (cursor.message?.contains("unexpected end of stream", ignoreCase = true) == true) {
                sawUnexpectedEnd = true
            }
            cursor = cursor.cause
        }
        return sawEof && sawUnexpectedEnd
    }

    private fun traceHttp(status: Int) {
        trace(
            when {
                status == 200 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_200
                status == 206 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_206
                status in 300..399 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_3XX
                status == 401 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_401
                status == 403 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_403
                status == 404 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_404
                status == 429 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_429
                status in 500..599 -> LiteAudioPlaybackDiagnostics.Stage.HTTP_5XX
                else -> LiteAudioPlaybackDiagnostics.Stage.HTTP_OTHER
            },
            httpStatus = status,
        )
    }

    private fun trace(
        stage: LiteAudioPlaybackDiagnostics.Stage,
        detail: String = "NONE",
        httpStatus: Int? = null,
    ) = LiteAudioPlaybackDiagnostics.emit(diagnosticAttempt, stage, detail, httpStatus)

    override fun getUri(): Uri? = response?.let { Uri.parse(guard.exactUri) }
    override fun close() {
        // Cancel is the authoritative concurrent-close primitive in OkHttp. A response body
        // may simultaneously be blocked in Okio's socket read; closing that body from the
        // caller thread can race AsyncTimeout enter/exit bookkeeping. Cancellation already
        // tears down the exchange, so explicit Response.close() is best-effort cleanup.
        activeCall?.cancel()
        activeCall = null
        input = null
        runCatching { response?.close() }
        response = null
        if (started) { started = false; transferEnded() }
    }

    private companion object {
        val RANGE_PATTERN = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+|\\*)")
        val APPROVED_CLEARTEXT_AUDIO_HOSTS = setOf(
            "fsandroid.kugou.com",
            "fsandroid.tx.kugou.com",
            "fsmobile.kugou.com",
            "fsmobile.tx.kugou.com",
            "fs.youthandroid.kugou.com",
            "fs.youthandroid2.kugou.com",
        )
        val CLIENT = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES).proxy(Proxy.NO_PROXY)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            // A progressive response can remain active for the whole song; readTimeout bounds stalls.
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
    }
}
