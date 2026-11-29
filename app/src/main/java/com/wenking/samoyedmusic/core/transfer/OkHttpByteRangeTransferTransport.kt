package com.wenking.samoyedmusic.core.transfer

import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.util.Locale
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Synchronous HTTP byte transport for one admitted source URL. */
class OkHttpByteRangeTransferTransport(
    private val client: OkHttpClient = SafeMediaRedirectSupport.defaultTransferClient(),
    private val isAllowedInitialUri: (URI) -> Boolean = SafeMediaRedirectSupport::isApprovedTransferRedirectUri,
) : ByteRangeTransferTransport {
    override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
        openCancellable(url, startByte, ByteTransferControl())

    override fun openCancellable(
        url: String,
        startByte: Long,
        control: ByteTransferControl,
    ): ByteRangeTransferResponse {
        require(startByte >= 0L) { "Byte range start must be non-negative." }
        val initialUri = SafeMediaRedirectSupport.requireAllowedInitialUri(
            rawUrl = url,
            isAllowed = isAllowedInitialUri,
            errorMessage = "Transfer source URI rejected by transport policy.",
        )
        var currentCall: okhttp3.Call? = null
        val execution = SafeMediaRedirectSupport.executeWithSafeRedirects(
            client = client,
            initialUrl = initialUri.toASCIIString(),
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
        val range = SafeMediaRedirectSupport.parseContentRange(response.header("Content-Range"))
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

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    val PUBLIC_ONLY_DNS: Dns = publicOnlyDns(Dns.SYSTEM)

    fun defaultTransferClient(): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .dns(PUBLIC_ONLY_DNS)
            .build()

    fun publicOnlyDns(delegate: Dns = Dns.SYSTEM): Dns = Dns { hostname ->
        val addresses = delegate.lookup(hostname)
        if (addresses.isEmpty() || addresses.any { !isPublicRoutableAddress(it) }) {
            throw UnknownHostException("Disallowed non-public host address")
        }
        addresses
    }

    fun isPublicRoutableAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return false
        val bytes = address.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0) return false
            if (b0 == 100 && b1 in 64..127) return false
            if (b0 >= 240) return false
            return true
        }
        if (bytes.size == 16) {
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return false
            val isV4Mapped = (0..9).all { bytes[it] == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() &&
                bytes[11] == 0xFF.toByte()
            if (isV4Mapped) {
                return isPublicRoutableAddress(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
            return true
        }
        return false
    }

    fun requireAllowedInitialUri(
        rawUrl: String,
        isAllowed: (URI) -> Boolean,
        errorMessage: String,
    ): URI {
        if (rawUrl.isBlank() || rawUrl.any { it.isWhitespace() || it.isISOControl() }) {
            throw IOException(errorMessage)
        }
        return runCatching { URI(rawUrl) }.getOrNull()
            ?.takeIf(isAllowed)
            ?: throw IOException(errorMessage)
    }

    data class RedirectExecution(
        val response: Response,
        val finalUri: URI,
        val redirectCount: Int,
    )

    data class ParsedContentRange(
        val start: Long,
        val end: Long,
        val total: Long?,
    )

    fun parseContentRange(raw: String?): ParsedContentRange? {
        val match = raw?.trim()?.let(CONTENT_RANGE::matchEntire) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val totalToken = match.groupValues[3]
        val total = if (totalToken == "*") null else (totalToken.toLongOrNull() ?: return null)
        return ParsedContentRange(start, end, total)
    }

    fun isApprovedTransferRedirectUri(uri: URI): Boolean = isPublicStandardPortHttpOrHttpsUri(uri)

    fun isApprovedCloudMediaUri(uri: URI): Boolean = isPublicStandardPortHttpOrHttpsUri(uri)

    private fun isPublicStandardPortHttpOrHttpsUri(uri: URI): Boolean =
        isValidPublicStandardPortUri(uri) { scheme, _ ->
            scheme == "https" || scheme == "http"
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
        val normalized = host.trimEnd('.')
        if (normalized.isEmpty() ||
            normalized == "localhost" ||
            normalized.endsWith(".localhost") ||
            normalized.endsWith(".invalid") ||
            normalized.endsWith(".local") ||
            normalized.endsWith(".internal")
        ) return true
        if (':' in normalized) return true
        return normalized.all { it.isDigit() || it == '.' }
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

private val CONTENT_RANGE = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
