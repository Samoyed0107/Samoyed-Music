package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.wenking.samoyedmusic.core.transfer.SafeMediaRedirectSupport
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Credential-free, safe-redirect-enforced DataSource factory for unguarded Cloud media playback.
 * Accepts public standard-port HTTPS/HTTP URIs without maintaining a brittle domain allowlist.
 */
@UnstableApi
internal class CloudSafeMediaDataSourceFactory(
    private val client: OkHttpClient = DEFAULT_CLIENT,
    private val isAllowedInitialUri: (URI) -> Boolean = SafeMediaRedirectSupport::isApprovedCloudMediaUri,
    private val isAllowedRedirectUri: (URI) -> Boolean = SafeMediaRedirectSupport::isApprovedCloudMediaUri,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = CloudSafeMediaDataSource(
        client = client,
        isAllowedInitialUri = isAllowedInitialUri,
        isAllowedRedirectUri = isAllowedRedirectUri,
    )

    companion object {
        val DEFAULT_CLIENT: OkHttpClient = SafeMediaRedirectSupport.defaultTransferClient()
            .newBuilder()
            .retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            // Progressive audio responses may stay open for the duration of playback; readTimeout bounds stalls.
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
}

/**
 * Progressive HTTP/HTTPS DataSource for unguarded Cloud tracks (standalone Cloud & Cloud fallback).
 * Strips ambient credentials, rejects unsafe caller headers, validates initial & redirect URIs,
 * enforces byte-range responses on seek, and surfaces truncated HTTP bodies as network load errors.
 */
@UnstableApi
internal class CloudSafeMediaDataSource(
    private val client: OkHttpClient = CloudSafeMediaDataSourceFactory.DEFAULT_CLIENT,
    private val isAllowedInitialUri: (URI) -> Boolean = SafeMediaRedirectSupport::isApprovedCloudMediaUri,
    private val isAllowedRedirectUri: (URI) -> Boolean = SafeMediaRedirectSupport::isApprovedCloudMediaUri,
) : BaseDataSource(true) {
    private val stateLock = Any()
    private val transferLock = Any()
    private var response: Response? = null
    private var input: InputStream? = null
    private var openedUri: Uri? = null
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var expectedBodyBytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var opened = false
    private val started = AtomicBoolean(false)
    @Volatile private var activeCall: okhttp3.Call? = null
    @Volatile private var currentCancelToken: AtomicBoolean? = null

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) {
            throw IOException("Cloud media source transport policy rejected method")
        }
        if (dataSpec.httpBody != null) {
            throw IOException("Cloud media source transport policy rejected request body")
        }
        if (!dataSpec.httpRequestHeaders.isMedia3IcyMetadataOnlyOrEmpty()) {
            throw IOException("Cloud media source transport policy rejected request headers")
        }
        if (dataSpec.position < 0L ||
            dataSpec.length < C.LENGTH_UNSET.toLong() ||
            (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.position > Long.MAX_VALUE - dataSpec.length)
        ) {
            throw IOException("Invalid Cloud media byte range")
        }

        val initialUri = SafeMediaRedirectSupport.requireAllowedInitialUri(
            rawUrl = dataSpec.uri.toString(),
            isAllowed = isAllowedInitialUri,
            errorMessage = "Cloud media URI rejected by transport policy",
        )

        val rangeHeader = if (dataSpec.position > 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
            val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                ""
            } else {
                (dataSpec.position + dataSpec.length - 1L).toString()
            }
            "bytes=${dataSpec.position}-$end"
        } else {
            null
        }

        val cancelToken = AtomicBoolean(false)
        synchronized(stateLock) {
            check(!opened) { "Cloud media DataSource is already open." }
            opened = true
            currentCancelToken = cancelToken
        }

        transferInitializing(dataSpec)
        val execution = try {
            SafeMediaRedirectSupport.executeWithSafeRedirects(
                client = client,
                initialUrl = initialUri.toASCIIString(),
                buildRequest = { targetUrl ->
                    Request.Builder()
                        .url(targetUrl)
                        .get()
                        .header("Accept-Encoding", "identity")
                        .apply { if (rangeHeader != null) header("Range", rangeHeader) }
                        .build()
                },
                registerCall = { call ->
                    activeCall = call
                    if (cancelToken.get()) call.cancel()
                },
                isSafeRedirect = { targetUri, _ -> isAllowedRedirectUri(targetUri) },
                onRedirectRejection = { code -> throw RemoteMediaHttpException(code) },
            )
        } catch (error: Exception) {
            close()
            throw error
        }

        val reply = execution.response
        if (cancelToken.get()) {
            runCatching { reply.close() }
            close()
            throw InterruptedIOException("Cloud media open canceled")
        }

        val code = reply.code
        if (dataSpec.position > 0L && code == 200) {
            runCatching { reply.close() }
            close()
            throw IOException("Cloud media source ignored byte range")
        }
        if (code != 200 && code != 206) {
            runCatching { reply.close() }
            close()
            throw RemoteMediaHttpException(code)
        }

        val body = reply.body
        val contentLength = body.contentLength()
        val computedRemaining: Long
        val computedExpectedBody: Long
        if (code == 206) {
            val validated = validatePartialResponseLength(dataSpec, reply.header("Content-Range"), contentLength)
            if (validated == null) {
                runCatching { reply.close() }
                close()
                throw IOException("Cloud media source Content-Range rejected")
            }
            computedRemaining = validated
            computedExpectedBody = validated
        } else {
            computedRemaining = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() && contentLength >= 0L ->
                    minOf(dataSpec.length, contentLength)
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                else -> contentLength
            }
            computedExpectedBody = if (contentLength >= 0L) computedRemaining else C.LENGTH_UNSET.toLong()
        }

        synchronized(transferLock) {
            synchronized(stateLock) {
                if (cancelToken.get() || !opened) {
                    runCatching { reply.close() }
                    clearOpenStateLocked(cancelToken)
                    throw InterruptedIOException("Cloud media open canceled")
                }
                response = reply
                openedUri = Uri.parse(execution.finalUri.toASCIIString())
                bytesRemaining = computedRemaining
                expectedBodyBytesRemaining = computedExpectedBody
                input = body.byteStream()
                started.set(true)
            }
            transferStarted(dataSpec)
        }
        return computedRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val source: InputStream
        val remainingBeforeRead: Long
        val expectedBeforeRead: Long
        val cancelToken: AtomicBoolean?
        synchronized(stateLock) {
            remainingBeforeRead = bytesRemaining
            if (remainingBeforeRead == 0L) return C.RESULT_END_OF_INPUT
            expectedBeforeRead = expectedBodyBytesRemaining
            cancelToken = currentCancelToken
            source = input ?: throw IOException("Cloud media source is closed")
        }
        val amount = if (remainingBeforeRead == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(remainingBeforeRead, length.toLong()).toInt()
        }
        val count = try {
            source.read(buffer, offset, amount)
        } catch (error: IOException) {
            val canceled = cancelToken?.get() == true || activeCall?.isCanceled() != false
            if (!canceled && expectedBeforeRead != C.LENGTH_UNSET.toLong() && expectedBeforeRead > 0L && error.isTruncatedStream()) {
                throw RemoteMediaLoadException(
                    RemoteMediaLoadFailure.Network,
                    "Cloud media HTTP body ended before its declared length",
                    error,
                )
            }
            throw error
        }
        if (count == -1) {
            val canceled = cancelToken?.get() == true || activeCall?.isCanceled() != false
            if (expectedBeforeRead != C.LENGTH_UNSET.toLong() && expectedBeforeRead > 0L) {
                close()
                if (canceled) throw InterruptedIOException("Cloud media read canceled")
                throw RemoteMediaLoadException(
                    RemoteMediaLoadFailure.Network,
                    "Cloud media premature EOF: declared media range was truncated",
                )
            }
            return C.RESULT_END_OF_INPUT
        }
        synchronized(stateLock) {
            if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                bytesRemaining = maxOf(0L, bytesRemaining - count.toLong())
            }
            if (expectedBodyBytesRemaining != C.LENGTH_UNSET.toLong()) {
                expectedBodyBytesRemaining = maxOf(0L, expectedBodyBytesRemaining - count.toLong())
            }
        }
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = synchronized(stateLock) { openedUri }

    override fun getResponseHeaders(): Map<String, List<String>> =
        synchronized(stateLock) { response }?.headers?.toMultimap().orEmpty()

    override fun close() {
        val callToCancel: okhttp3.Call?
        val responseToClose: Response?
        synchronized(stateLock) {
            currentCancelToken?.set(true)
            callToCancel = activeCall
            responseToClose = response
            clearOpenStateLocked(null)
        }
        // Cancel immediately without holding transferLock so blocked socket reads unblock promptly.
        callToCancel?.cancel()
        runCatching { responseToClose?.close() }
        synchronized(transferLock) {
            if (started.compareAndSet(true, false)) {
                transferEnded()
            }
        }
    }

    private fun clearOpenStateLocked(expectedToken: AtomicBoolean?) {
        if (expectedToken != null && currentCancelToken !== expectedToken) return
        opened = false
        currentCancelToken = null
        activeCall = null
        input = null
        openedUri = null
        bytesRemaining = C.LENGTH_UNSET.toLong()
        expectedBodyBytesRemaining = C.LENGTH_UNSET.toLong()
        response = null
    }

    private fun validatePartialResponseLength(
        dataSpec: DataSpec,
        rawContentRange: String?,
        contentLength: Long,
    ): Long? {
        val range = SafeMediaRedirectSupport.parseContentRange(rawContentRange) ?: return null
        if (range.end < range.start) return null
        val span = range.end - range.start
        if (span == Long.MAX_VALUE) return null
        val rangeLength = span + 1L
        if (range.start != dataSpec.position ||
            (range.total != null && range.total <= range.end) ||
            (contentLength >= 0L && contentLength != rangeLength) ||
            (dataSpec.length != C.LENGTH_UNSET.toLong() && rangeLength > dataSpec.length)
        ) {
            return null
        }
        return if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(dataSpec.length, rangeLength)
        } else {
            rangeLength
        }
    }
}

private fun IOException.isTruncatedStream(): Boolean {
    val rootCause = cause ?: this
    return this is EOFException ||
        rootCause is EOFException ||
        ((this is ProtocolException || rootCause is ProtocolException) &&
            (message == "unexpected end of stream" || rootCause.message == "unexpected end of stream"))
}

private fun Map<String, String>.isMedia3IcyMetadataOnlyOrEmpty(): Boolean {
    if (isEmpty()) return true
    if (size != 1) return false
    val (name, value) = entries.single()
    return name.equals("Icy-MetaData", ignoreCase = true) && value == "1"
}
