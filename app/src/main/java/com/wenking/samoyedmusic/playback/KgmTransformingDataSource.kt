package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.wenking.samoyedmusic.feature.localmusic.KgmV3Transform
import com.wenking.samoyedmusic.feature.localmusic.KugouProtectedDescriptor
import java.io.IOException

internal class KgmTransformingDataSource(
    private val delegate: DataSource,
    private val descriptor: KugouProtectedDescriptor,
    private val outerLength: Long?,
) : DataSource {
    private val transform = KgmV3Transform(descriptor.cryptoKey)
    private var nextTransformPosition: Long = 0L
    private var remainingLogicalBytes: Long = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        resetOpenSessionState()
        var openSucceeded = false
        try {
            val logicalPosition = dataSpec.position
            val logicalLength = outerLength?.minus(descriptor.audioOffset)
            if (logicalLength != null && logicalPosition > logicalLength) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            val encryptedPosition = addExact(
                descriptor.audioOffset,
                logicalPosition,
                "Encrypted KGM source position overflow",
            )
            nextTransformPosition = addExact(
                dataSpec.uriPositionOffset,
                logicalPosition,
                "Logical KGM transform position overflow",
            )
            remainingLogicalBytes = dataSpec.length
            val encryptedSpec = dataSpec.buildUpon()
                .setPosition(encryptedPosition)
                .build()
            val resolvedLength = delegate.open(encryptedSpec)
            openSucceeded = true
            return when {
                dataSpec.length != C.LENGTH_UNSET.toLong() && resolvedLength != C.LENGTH_UNSET.toLong() ->
                    minOf(dataSpec.length, resolvedLength)
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                resolvedLength != C.LENGTH_UNSET.toLong() -> resolvedLength
                else -> outerLength?.minus(encryptedPosition) ?: resolvedLength
            }
        } finally {
            if (!openSucceeded) {
                resetOpenSessionState()
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remainingLogicalBytes == 0L) return C.RESULT_END_OF_INPUT
        val allowedReadLength = if (remainingLogicalBytes == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), remainingLogicalBytes).toInt()
        }
        val bytesRead = delegate.read(buffer, offset, allowedReadLength)
        if (bytesRead <= 0) return bytesRead
        check(bytesRead <= allowedReadLength) { "Delegate returned more KGM bytes than requested" }
        transform.transformInPlace(
            bytes = buffer,
            offset = offset,
            length = bytesRead,
            logicalPosition = nextTransformPosition,
        )
        nextTransformPosition = addExact(
            nextTransformPosition,
            bytesRead.toLong(),
            "Logical KGM transform position overflow",
        )
        if (remainingLogicalBytes != C.LENGTH_UNSET.toLong()) {
            remainingLogicalBytes -= bytesRead.toLong()
        }
        return bytesRead
    }

    override fun getUri(): Uri? = delegate.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun close() {
        try {
            delegate.close()
        } finally {
            resetOpenSessionState()
        }
    }

    private fun resetOpenSessionState() {
        nextTransformPosition = 0L
        remainingLogicalBytes = C.LENGTH_UNSET.toLong()
    }

    private fun addExact(left: Long, right: Long, message: String): Long = try {
        Math.addExact(left, right)
    } catch (error: ArithmeticException) {
        throw IOException(message, error)
    }
}
