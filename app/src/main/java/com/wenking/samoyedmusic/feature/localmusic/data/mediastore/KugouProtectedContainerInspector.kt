package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.media.MediaMetadataRetriever
import android.media.MediaDataSource
import android.net.Uri
import com.wenking.samoyedmusic.feature.localmusic.KUGOU_DESCRIPTOR_SIZE
import com.wenking.samoyedmusic.feature.localmusic.KgmRandomAccessMediaDataSource
import com.wenking.samoyedmusic.feature.localmusic.KgmRandomAccessSource
import com.wenking.samoyedmusic.feature.localmusic.KgmV3Transform
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerCapability
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerProbeResult
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerUnreadableReason
import com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri
import com.wenking.samoyedmusic.feature.localmusic.probeKugouProtectedContainer
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal class KugouProtectedContainerInspector(
    private val sourceOpener: (ContentUri) -> KgmRandomAccessSource?,
    private val transformedDurationProbe: (KgmRandomAccessMediaDataSource) -> Long?,
    private val transformedMetadataProbe: (KgmRandomAccessMediaDataSource) -> TransformedAudioMetadata? = { null },
) : ProtectedContainerInspector {
    override fun inspect(
        contentUri: ContentUri,
        displayName: String?,
        knownSize: Long?,
        needsDuration: Boolean,
    ): ProtectedContainerInspection {
        val source = try {
            sourceOpener(contentUri)
        } catch (error: SecurityException) {
            throw error
        } catch (_: FileNotFoundException) {
            null
        } ?: return unreadable(null, ProtectedContainerUnreadableReason.SourceMissing)

        var sourceNeedsClose = true
        var recognizedFamily: com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerFamily? = null
        return try {
            val headerPrefix = source.readPrefix(position = 0L, maximumSize = KUGOU_DESCRIPTOR_SIZE)
            val probe = probeKugouProtectedContainer(
                displayName = displayName,
                headerPrefix = headerPrefix,
                sourceLength = source.size ?: knownSize,
            )
            val protected = probe as? ProtectedContainerProbeResult.KugouProtected
            recognizedFamily = protected?.descriptor?.family
            if (
                protected == null ||
                protected.descriptor.capability != ProtectedContainerCapability.SupportedV3Slot1
            ) {
                return ProtectedContainerInspection(probe)
            }

            val dataSource = KgmRandomAccessMediaDataSource(
                source = source,
                audioOffset = protected.descriptor.audioOffset,
                transform = KgmV3Transform(protected.descriptor.cryptoKey),
            )
            sourceNeedsClose = false
            try {
                val prefixSize = dataSource.size
                    .takeIf { it >= 0L }
                    ?.coerceAtMost(MAXIMUM_INNER_PREFIX_SIZE.toLong())
                    ?.toInt()
                    ?: MAXIMUM_INNER_PREFIX_SIZE
                val transformedPrefix = ByteArray(prefixSize)
                val bytesRead = dataSource.readAt(0L, transformedPrefix, 0, transformedPrefix.size)
                if (bytesRead <= 0) {
                    return unreadable(
                        family = protected.descriptor.family,
                        reason = ProtectedContainerUnreadableReason.SourceReadFailed,
                    )
                }
                val transformedMetadata = transformedMetadataProbe(dataSource)
                ProtectedContainerInspection(
                    probeResult = probe,
                    transformedPrefix = transformedPrefix.copyOf(bytesRead),
                    transformedDurationMs = if (needsDuration) {
                        transformedDurationProbe(dataSource)?.takeIf { it > 0L }
                    } else {
                        null
                    },
                    transformedMetadata = transformedMetadata,
                )
            } finally {
                dataSource.close()
            }
        } catch (error: SecurityException) {
            throw error
        } catch (_: FileNotFoundException) {
            unreadable(recognizedFamily, ProtectedContainerUnreadableReason.SourceMissing)
        } catch (_: IOException) {
            unreadable(recognizedFamily, ProtectedContainerUnreadableReason.SourceReadFailed)
        } finally {
            if (sourceNeedsClose) source.close()
        }
    }

    private fun unreadable(
        family: com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerFamily?,
        reason: ProtectedContainerUnreadableReason,
    ): ProtectedContainerInspection = ProtectedContainerInspection(
        ProtectedContainerProbeResult.Unreadable(family = family, reason = reason),
    )

    private fun KgmRandomAccessSource.readPrefix(position: Long, maximumSize: Int): ByteArray {
        val buffer = ByteArray(maximumSize)
        var total = 0
        while (total < buffer.size) {
            val count = readAt(position + total, buffer, total, buffer.size - total)
            if (count <= 0) break
            total += count
        }
        return buffer.copyOf(total)
    }

    private companion object {
        const val MAXIMUM_INNER_PREFIX_SIZE = 64 * 1_024
    }
}

internal data class TransformedAudioMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
)

internal class AndroidKgmRandomAccessSource private constructor(
    private val assetFileDescriptor: AssetFileDescriptor,
    private val channel: FileChannel,
) : KgmRandomAccessSource {
    private val startOffset = assetFileDescriptor.startOffset

    override val size: Long? = when {
        assetFileDescriptor.length >= 0L -> assetFileDescriptor.length
        assetFileDescriptor.parcelFileDescriptor.statSize >= 0L ->
            (assetFileDescriptor.parcelFileDescriptor.statSize - startOffset).coerceAtLeast(0L)
        else -> null
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        require(position >= 0L) { "source read position must not be negative" }
        require(offset >= 0 && size >= 0 && offset <= buffer.size - size) {
            "source read range must be within the destination buffer"
        }
        if (size == 0) return 0
        val knownSize = this.size
        if (knownSize != null && position >= knownSize) return -1
        val requested = if (knownSize == null) size else minOf(size.toLong(), knownSize - position).toInt()
        require(position <= Long.MAX_VALUE - startOffset) { "source read position overflow" }
        return channel.read(ByteBuffer.wrap(buffer, offset, requested), startOffset + position)
    }

    override fun close() {
        runCatching { channel.close() }
        assetFileDescriptor.close()
    }

    companion object {
        fun open(contentResolver: ContentResolver, contentUri: ContentUri): AndroidKgmRandomAccessSource? {
            val descriptor = contentResolver.openAssetFileDescriptor(
                Uri.parse(contentUri.value),
                "r",
            ) ?: return null
            return try {
                AndroidKgmRandomAccessSource(
                    assetFileDescriptor = descriptor,
                    channel = descriptor.createInputStream().channel,
                )
            } catch (error: Exception) {
                descriptor.close()
                throw error
            }
        }
    }
}

internal fun androidTransformedDuration(dataSource: KgmRandomAccessMediaDataSource): Long? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(dataSource)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    } catch (error: SecurityException) {
        throw error
    } catch (_: RuntimeException) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

internal fun androidTransformedMetadata(dataSource: KgmRandomAccessMediaDataSource): TransformedAudioMetadata? {
    val retriever = MediaMetadataRetriever()
    return try {
        probeTransformedMetadata(dataSource) { guardedDataSource ->
            retriever.setDataSource(guardedDataSource)
            TransformedAudioMetadata(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
            )
        }
    } finally {
        runCatching { retriever.release() }
    }
}

internal fun probeTransformedMetadata(
    dataSource: KgmRandomAccessMediaDataSource,
    retrieverProbe: (MediaDataSource) -> TransformedAudioMetadata?,
): TransformedAudioMetadata? {
    val guardedDataSource = DelegateFailureTrackingMediaDataSource(dataSource)
    return try {
        val metadata = retrieverProbe(guardedDataSource)
        guardedDataSource.delegateRuntimeFailure?.let { throw it }
        metadata
    } catch (error: SecurityException) {
        throw error
    } catch (error: RuntimeException) {
        guardedDataSource.delegateRuntimeFailure?.let { throw it }
        null
    }
}

private class DelegateFailureTrackingMediaDataSource(
    private val delegate: KgmRandomAccessMediaDataSource,
) : MediaDataSource() {
    var delegateRuntimeFailure: RuntimeException? = null
        private set

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        trackDelegateFailure { delegate.readAt(position, buffer, offset, size) }

    override fun getSize(): Long = trackDelegateFailure { delegate.size }

    override fun close() = Unit

    private inline fun <T> trackDelegateFailure(block: () -> T): T = try {
        block()
    } catch (error: RuntimeException) {
        if (delegateRuntimeFailure == null) {
            delegateRuntimeFailure = error
        }
        throw error
    }
}
