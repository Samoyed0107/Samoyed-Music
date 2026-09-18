package com.wenking.samoyedmusic.feature.download

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/** Synchronous byte transport intended to be driven by a later background/platform owner. */
class OkHttpDownloadTransferTransport(
    private val client: OkHttpClient = OkHttpClient(),
) : DownloadTransferTransport {
    override fun open(url: String, offset: Long): DownloadTransferResponse =
        openCancellable(url, offset, DownloadTransferControl())

    override fun openCancellable(
        url: String,
        offset: Long,
        control: DownloadTransferControl,
    ): DownloadTransferResponse {
        require(offset >= 0L) { "Download range offset must be non-negative." }
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept-Encoding", "identity")
            .apply {
                if (offset > 0L) header("Range", "bytes=$offset-")
            }
            .build()
        val call = client.newCall(request)
        control.registerCancellation(call::cancel)
        val response = call.execute()
        if (response.code !in 200..299) {
            val code = response.code
            response.close()
            throw DownloadTransferHttpException(code)
        }
        val body = response.body
        val contentLength = body.contentLength().takeIf { it >= 0L }
        val range = parseContentRange(response.header("Content-Range"))
        return DownloadTransferResponse(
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

class DownloadTransferHttpException(
    val statusCode: Int,
) : IOException("Download source HTTP $statusCode")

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
    return ParsedContentRange(start = start, end = end, total = total)
}

private val CONTENT_RANGE = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
