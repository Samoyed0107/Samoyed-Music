package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferHttpException
import com.wenking.samoyedmusic.core.transfer.OkHttpByteRangeTransferTransport
import java.io.IOException
import okhttp3.OkHttpClient

class OkHttpDownloadTransferTransport(
    client: OkHttpClient = OkHttpClient(),
) : DownloadTransferTransport {
    private val delegate = OkHttpByteRangeTransferTransport(client)

    override fun open(url: String, startByte: Long): DownloadTransferResponse =
        translateHttpFailure { delegate.open(url, startByte) }

    override fun openCancellable(
        url: String,
        startByte: Long,
        control: DownloadTransferControl,
    ): DownloadTransferResponse = translateHttpFailure {
        delegate.openCancellable(url, startByte, control)
    }

    private inline fun translateHttpFailure(block: () -> DownloadTransferResponse): DownloadTransferResponse = try {
        block()
    } catch (failure: ByteRangeTransferHttpException) {
        throw DownloadTransferHttpException(failure.statusCode)
    }
}

class DownloadTransferHttpException(
    val statusCode: Int,
) : IOException("Download source HTTP $statusCode")
