package com.wenking.samoyedmusic.core.transfer

import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Synchronous HTTP byte transport for one admitted source URL. */
class OkHttpByteRangeTransferTransport(
    private val client: OkHttpClient = SafeMediaRedirectSupport.defaultTransferClient(),
) : ByteRangeTransferTransport {
    override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
        openCancellable(url, startByte, ByteTransferControl())

    override fun openCancellable(
        url: String,
        startByte: Long,
        control: ByteTransferControl,
    ): ByteRangeTransferResponse {
        require(startByte >= 0L) { "Byte range start must be non-negative." }
        var currentCall: okhttp3.Call? = null
        val execution = SafeMediaRedirectSupport.executeWithSafeRedirects(
            client = client,
            initialUrl = url,
            buildRequest = { targetUrl ->
                Request.Builder()
                    .url(targetUrl)
                    .get()
                    .header("Accept-Encoding", "identity")
                    .apply {
                        if (startByte > 0L) header("Range", "bytes=$startByte-")
                    }
                    .build()
            },
            registerCall = { call ->
                currentCall = call
                control.registerCancellation(call::cancel)
            },
            isSafeRedirect = { targetUri, _ ->
                SafeMediaRedirectSupport.isApprovedTransferRedirectUri(targetUri)
            },
            onRedirectRejection = { code -> throw ByteRangeTransferHttpException(code) },
        )
        val response = execution.response
        if (response.code !in 200..299) {
            val code = response.code
            response.close()
            throw ByteRangeTransferHttpException(code)
        }
        val body = response.body
        val contentLength = body.contentLength().takeIf { it >= 0L }
        val range = parseContentRange(response.header("Content-Range"))
        return ByteRangeTransferResponse(
            statusCode = response.code,
            input = body.byteStream(),
            contentLength = contentLength,
            contentRangeStart = range?.start,
            contentRangeEnd = range?.end,
            contentRangeTotal = range?.total,
            cancelAction = { currentCall?.cancel() },
            closeAction = response::close,
        )
    }
}

internal object SafeMediaRedirectSupport {
    const val MAX_SAFE_REDIRECT_HOPS: Int = 3

    private val APPROVED_CLEARTEXT_CDN_HOSTS = setOf(
        "fsandroid.kugou.com",
        "fsandroid.tx.kugou.com",
        "fsmobile.kugou.com",
        "fsmobile.tx.kugou.com",
        "fs.youthandroid.kugou.com",
        "fs.youthandroid2.kugou.com",
        "fsmvandroid.kugou.com",
        "fsmvandroid.tx.kugou.com",
        "fsmvpc.kugou.com",
        "fsmvpc.tx.kugou.com",
    )

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    fun defaultTransferClient(): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .build()

    data class RedirectExecution(
        val response: Response,
        val finalUri: URI,
        val redirectCount: Int,
    )

    fun isApprovedTransferRedirectUri(uri: URI): Boolean =
        isValidPublicStandardPortUri(uri) { scheme, host ->
            when (scheme) {
                "https" -> true
                "http" -> host in APPROVED_CLEARTEXT_CDN_HOSTS
                else -> false
            }
        }

    fun isApprovedKugouMediaRedirectUri(
        uri: URI,
        approvedCleartextHosts: Set<String>,
    ): Boolean = isValidPublicStandardPortUri(uri) { scheme, host ->
        when (scheme) {
            "https" -> isKugouCdnHost(host)
            "http" -> host in approvedCleartextHosts
            else -> false
        }
    }

    private fun isKugouCdnHost(host: String): Boolean =
        host == "kugou.com" || host.endsWith(".kugou.com") ||
            host == "kgimg.com" || host.endsWith(".kgimg.com") ||
            host == "kugou.net" || host.endsWith(".kugou.net")

    private inline fun isValidPublicStandardPortUri(
        uri: URI,
        hostPolicy: (scheme: String, host: String) -> Boolean,
    ): Boolean {
        if (!uri.isAbsolute || uri.isOpaque || uri.rawUserInfo != null || uri.rawFragment != null) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = uri.host?.takeIf(String::isNotBlank)?.lowercase(Locale.ROOT) ?: return false
        if (isDisallowedHost(host)) return false
        val port = uri.port
        val validPort = port == -1 || (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        if (!validPort) return false
        return hostPolicy(scheme, host)
    }

    private fun isDisallowedHost(host: String): Boolean {
        if (host == "localhost" ||
            host.endsWith(".localhost") ||
            host.endsWith(".invalid") ||
            host.endsWith(".local") ||
            host.endsWith(".internal")
        ) return true
        if (':' in host) return true
        return host.all { it.isDigit() || it == '.' }
    }

    fun resolveRedirectTarget(currentUri: URI, rawLocation: String?): URI? {
        val location = rawLocation?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val target = try {
            currentUri.resolve(location).parseServerAuthority()
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: URISyntaxException) {
            return null
        }
        return if (target.isAbsolute && !target.host.isNullOrBlank()) target else null
    }

    fun executeWithSafeRedirects(
        client: OkHttpClient,
        initialUrl: String,
        buildRequest: (String) -> Request,
        registerCall: (okhttp3.Call) -> Unit = {},
        onHttpResponse: (Response, Int) -> Unit = { _, _ -> },
        isSafeRedirect: (URI, Int) -> Boolean,
        onRedirectRejection: (Int) -> Nothing,
    ): RedirectExecution {
        var currentUri = try {
            URI(initialUrl)
        } catch (_: URISyntaxException) {
            throw IOException("Malformed source URI.")
        }
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            val sanitizedRequest = buildRequest(currentUrl).newBuilder()
                .removeHeader("Cookie")
                .removeHeader("Authorization")
                .removeHeader("Proxy-Authorization")
                .build()
            val call = client.newCall(sanitizedRequest)
            registerCall(call)
            val response = call.execute()
            val code = response.code
            onHttpResponse(response, redirects)
            if (code in 300..399) {
                val location = response.header("Location")
                runCatching { response.close() }
                if (code !in REDIRECT_CODES || redirects >= MAX_SAFE_REDIRECT_HOPS) {
                    onRedirectRejection(code)
                }
                val nextUri = resolveRedirectTarget(currentUri, location)
                    ?: onRedirectRejection(code)
                val nextHop = redirects + 1
                if (!isSafeRedirect(nextUri, nextHop)) {
                    onRedirectRejection(code)
                }
                currentUri = nextUri
                currentUrl = nextUri.toASCIIString()
                redirects = nextHop
                continue
            }
            return RedirectExecution(response, currentUri, redirects)
        }
    }
}

class ByteRangeTransferHttpException(
    val statusCode: Int,
) : IOException("Transfer source HTTP $statusCode")

private data class ParsedContentRange(
    val start: Long,
    val end: Long,
    val total: Long?,
)

private fun parseContentRange(raw: String?): ParsedContentRange? {
    val match = raw?.trim()?.let(CONTENT_RANGE::matchEntire) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val totalToken = match.groupValues[3]
    val total = totalToken.takeUnless { it == "*" }?.toLongOrNull()
    return ParsedContentRange(start, end, total)
}

private val CONTENT_RANGE = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
