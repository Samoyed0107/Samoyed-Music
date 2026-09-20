package com.wenking.samoyedmusic.core.transfer

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/** Synchronous HTTP byte transport for one admitted source URL. */
class OkHttpByteRangeTransferTransport(
    private val client: OkHttpClient = OkHttpClient(),
) : ByteRangeTransferTransport {
    override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
        openCancellable(url, startByte, ByteTransferControl())

    override fun openCancellable(
        url: String,
        startByte: Long,
        control: ByteTransferControl,
    ): ByteRangeTransferResponse {
        require(startByte >= 0L) { "Byte range start must be non-negative." }
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept-Encoding", "identity")
            .apply {
                if (startByte > 0L) header("Range", "bytes=$startByte-")
            }
            .build()
        val call = client.newCall(request)
        control.registerCancellation(call::cancel)
        val response = call.execute()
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
            cancelAction = call::cancel,
            closeAction = response::close,
        )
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
