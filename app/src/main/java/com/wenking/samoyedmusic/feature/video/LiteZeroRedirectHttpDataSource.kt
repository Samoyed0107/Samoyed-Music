package com.wenking.samoyedmusic.feature.video

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.wenking.samoyedmusic.core.transfer.SafeMediaRedirectSupport
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoSourceTransportPolicy
import java.io.IOException
import java.io.InputStream
import java.net.ProtocolException
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Sanitized transport failure used only to preserve an invariant across the Media3 cause chain.
 *
 * The fields are deliberately allowlisted. Never add a URL, header value, response body, token,
 * cookie, MID/DFID, signature, or arbitrary exception message here.
 */
internal class LiteVideoTransportException(
    val invariant: String,
    val httpResponseCode: Int? = null,
    val requestPositionCategory: String? = null,
    cause: Throwable? = null,
) : IOException(invariant, cause)

/**
 * Test/diagnostic seam carrying counters only. Production uses [None], so transport behavior is
 * unchanged unless a bounded test explicitly supplies an observer.
 */
internal interface LiteVideoTransportObserver {
    fun onOpen(position: Long, length: Long) = Unit
    fun onRejectedRequestHeaders() = Unit
    fun onResponse(responseCode: Int, position: Long) = Unit
    fun limitReadLength(requested: Int): Int = requested
    fun onBytesRead(count: Int) = Unit

    data object None : LiteVideoTransportObserver
}

/**
 * Lite-only HTTP executor for the accepted zero-redirect foreground lease contract.
 *
 * Redirect following, ambient cookies and authenticators are disabled. Caller-provided HTTP
 * headers are rejected rather than accidentally forwarding token/cookie/Authorization material.
 * Standard video playback continues to use Media3's existing DefaultHttpDataSource.
 */
internal class LiteZeroRedirectHttpDataSourceFactory(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .build(),
    private val observer: LiteVideoTransportObserver = LiteVideoTransportObserver.None,
    private val dataSpecTransform: (DataSpec) -> DataSpec = { it },
    private val currentAuthority: () -> Boolean = { true },
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        LiteZeroRedirectHttpDataSource(client, observer, dataSpecTransform, currentAuthority)
}

internal class LiteZeroRedirectHttpDataSource(
    private val client: OkHttpClient,
    private val observer: LiteVideoTransportObserver = LiteVideoTransportObserver.None,
    private val dataSpecTransform: (DataSpec) -> DataSpec = { it },
    private val currentAuthority: () -> Boolean = { true },
) : BaseDataSource(true) {
    private var response: Response? = null
    private var input: InputStream? = null
    private var opened = false
    private var openedUri: Uri? = null
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var activeResponseCode: Int? = null
    private var activePositionCategory: String? = null

    override fun open(dataSpec: DataSpec): Long {
        check(!opened) { "Lite zero-redirect DataSource is already open." }
        val effectiveDataSpec = dataSpecTransform(dataSpec)
        requireCurrentAuthority(effectiveDataSpec.position.positionCategory())
        observer.onOpen(
            position = effectiveDataSpec.position,
            length = effectiveDataSpec.length,
        )
        if (effectiveDataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) {
            throw LiteVideoTransportException(
                invariant = "LITE_HTTP_GET_ONLY",
                requestPositionCategory = effectiveDataSpec.position.positionCategory(),
            )
        }
        if (!effectiveDataSpec.httpRequestHeaders.isMedia3IcyMetadataOnlyOrEmpty()) {
            observer.onRejectedRequestHeaders()
            throw LiteVideoTransportException(
                invariant = "LITE_CALLER_HEADERS_REJECTED",
                requestPositionCategory = effectiveDataSpec.position.positionCategory(),
            )
        }

        transferInitializing(effectiveDataSpec)
        val rangeHeader = if (effectiveDataSpec.position != 0L || effectiveDataSpec.length != C.LENGTH_UNSET.toLong()) {
            val end = if (effectiveDataSpec.length == C.LENGTH_UNSET.toLong()) {
                ""
            } else {
                (effectiveDataSpec.position + effectiveDataSpec.length - 1L).toString()
            }
            "bytes=${effectiveDataSpec.position}-$end"
        } else null

        val execution = SafeMediaRedirectSupport.executeWithSafeRedirects(
            client = client,
            initialUrl = effectiveDataSpec.uri.toString(),
            buildRequest = { targetUrl ->
                Request.Builder()
                    .url(targetUrl)
                    .get()
                    .header("Accept-Encoding", "identity")
                    .apply { if (rangeHeader != null) header("Range", rangeHeader) }
                    .build()
            },
            onHttpResponse = { httpResponse, _ ->
                activeResponseCode = httpResponse.code
                activePositionCategory = effectiveDataSpec.position.positionCategory()
                observer.onResponse(httpResponse.code, effectiveDataSpec.position)
            },
            isSafeRedirect = { targetUri, hop ->
                LiteVideoSourceTransportPolicy.classify(targetUri, redirectCount = hop).accepted
            },
            onRedirectRejection = { code ->
                throw LiteVideoTransportException(
                    invariant = "LITE_REDIRECT_REJECTED",
                    httpResponseCode = code,
                    requestPositionCategory = effectiveDataSpec.position.positionCategory(),
                )
            },
        )
        val currentResponse = execution.response
        response = currentResponse
        openedUri = Uri.parse(execution.finalUri.toASCIIString())
        val code = currentResponse.code
        activeResponseCode = code
        activePositionCategory = effectiveDataSpec.position.positionCategory()
        if (code !in 200..299) {
            closeResponseOnly()
            throw LiteVideoTransportException(
                invariant = "LITE_HTTP_STATUS_REJECTED",
                httpResponseCode = code,
                requestPositionCategory = effectiveDataSpec.position.positionCategory(),
            )
        }
        if (effectiveDataSpec.position > 0L && code != 206) {
            closeResponseOnly()
            throw LiteVideoTransportException(
                invariant = "LITE_NONZERO_RANGE_REQUIRES_206",
                httpResponseCode = code,
                requestPositionCategory = "NONZERO",
            )
        }
        val body = currentResponse.body
        input = body.byteStream()
        bytesRemaining = when {
            effectiveDataSpec.length != C.LENGTH_UNSET.toLong() -> effectiveDataSpec.length
            body.contentLength() >= 0L -> body.contentLength()
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(effectiveDataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        requireCurrentAuthority(activePositionCategory)
        val source = input ?: throw IOException("Lite zero-redirect DataSource is not open.")
        val requested = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val boundedRequested = observer.limitReadLength(requested)
        require(boundedRequested in 1..requested) {
            "Lite transport observer must return a positive read length no greater than requested."
        }
        val count = try {
            source.read(buffer, offset, boundedRequested)
        } catch (failure: ProtocolException) {
            if (bytesRemaining != C.LENGTH_UNSET.toLong() && bytesRemaining > 0L) {
                throw LiteVideoTransportException(
                    invariant = "LITE_TRUNCATED_BODY",
                    httpResponseCode = activeResponseCode,
                    requestPositionCategory = activePositionCategory,
                    cause = failure,
                )
            }
            throw failure
        }
        if (count == -1) {
            if (bytesRemaining != C.LENGTH_UNSET.toLong() && bytesRemaining > 0L) {
                throw LiteVideoTransportException(
                    invariant = "LITE_TRUNCATED_BODY",
                    httpResponseCode = activeResponseCode,
                    requestPositionCategory = activePositionCategory,
                )
            }
            return C.RESULT_END_OF_INPUT
        }
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= count.toLong()
        observer.onBytesRead(count)
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = openedUri

    override fun getResponseHeaders(): Map<String, List<String>> =
        response?.headers?.toMultimap().orEmpty()

    override fun close() {
        val wasOpened = opened
        input = null
        bytesRemaining = C.LENGTH_UNSET.toLong()
        openedUri = null
        activeResponseCode = null
        activePositionCategory = null
        closeResponseOnly()
        opened = false
        if (wasOpened) transferEnded()
    }

    private fun requireCurrentAuthority(positionCategory: String?) {
        val current = runCatching(currentAuthority).getOrDefault(false)
        if (current) return
        throw LiteVideoTransportException(
            invariant = "LITE_AUTHORITY_NOT_CURRENT",
            requestPositionCategory = positionCategory,
        )
    }

    private fun closeResponseOnly() {
        runCatching { response?.close() }
        response = null
    }
}

private fun Long.positionCategory(): String = if (this == 0L) "ZERO" else "NONZERO"

/**
 * ProgressiveMediaPeriod adds Icy-MetaData: 1 to progressive DataSpecs. Admit only that exact
 * internal marker. This DataSource deliberately does not copy DataSpec headers into OkHttp.
 */
private fun Map<String, String>.isMedia3IcyMetadataOnlyOrEmpty(): Boolean {
    if (isEmpty()) return true
    if (size != 1) return false
    val (name, value) = entries.single()
    return name.equals("Icy-MetaData", ignoreCase = true) && value == "1"
}
