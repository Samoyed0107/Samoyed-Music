package com.wenking.samoyedmusic.feature.localmusic

import android.media.MediaDataSource
import java.io.Closeable

internal interface KgmRandomAccessSource : Closeable {
    val size: Long?

    fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int
}

/** Metadata-only bridge. H2 playback DataSource wiring is deliberately outside this class. */
internal class KgmRandomAccessMediaDataSource(
    private val source: KgmRandomAccessSource,
    private val audioOffset: Long,
    private val transform: KgmV3Transform,
) : MediaDataSource() {
    private val logicalSize: Long? = source.size?.let { outerSize ->
        require(audioOffset >= KUGOU_DESCRIPTOR_SIZE && audioOffset < outerSize) {
            "audio offset must leave a non-empty logical payload"
        }
        outerSize - audioOffset
    }

    init {
        require(audioOffset >= KUGOU_DESCRIPTOR_SIZE) { "audio offset must follow the descriptor" }
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        require(position >= 0L) { "logical read position must not be negative" }
        require(offset >= 0 && size >= 0 && offset <= buffer.size - size) {
            "read range must be within the destination buffer"
        }
        if (size == 0) return 0

        val knownSize = logicalSize
        if (knownSize != null && position >= knownSize) return -1
        val requestedSize = if (knownSize == null) {
            size
        } else {
            minOf(size.toLong(), knownSize - position).toInt()
        }
        require(position <= Long.MAX_VALUE - audioOffset) { "outer read position overflow" }
        val bytesRead = source.readAt(audioOffset + position, buffer, offset, requestedSize)
        if (bytesRead <= 0) return bytesRead
        check(bytesRead <= requestedSize) { "source returned more bytes than requested" }
        transform.transformInPlace(buffer, offset, bytesRead, position)
        return bytesRead
    }

    override fun getSize(): Long = logicalSize ?: -1L

    override fun close() {
        source.close()
    }
}
