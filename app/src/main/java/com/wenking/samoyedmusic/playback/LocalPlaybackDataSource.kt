package com.wenking.samoyedmusic.playback

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.wenking.samoyedmusic.feature.localmusic.KUGOU_DESCRIPTOR_SIZE
import com.wenking.samoyedmusic.feature.localmusic.KugouProtectedDescriptor
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerCapability
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerProbeResult
import com.wenking.samoyedmusic.feature.localmusic.probeKugouProtectedContainer
import java.io.IOException
import java.util.Locale

internal class LocalPlaybackDataSourceFactory(
    private val delegate: DataSource.Factory,
    private val explicitlyUnsupportedProtectedVariant: (Uri) -> Boolean = { false },
) : DataSource.Factory {
    override fun createDataSource(): DataSource = LocalPlaybackDataSource(
        delegateFactory = delegate,
        explicitlyUnsupportedProtectedVariant = explicitlyUnsupportedProtectedVariant,
    )
}

private class LocalPlaybackDataSource(
    private val delegateFactory: DataSource.Factory,
    private val explicitlyUnsupportedProtectedVariant: (Uri) -> Boolean,
) : DataSource {
    private val transferListeners = mutableListOf<TransferListener>()
    private var activeSource: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        check(activeSource == null) { "DataSource is already open" }
        if (!dataSpec.uri.isMediaStoreAudioUri()) return openOrdinary(dataSpec)

        val probeSource = createDelegate()
        val probeSpec = DataSpec(dataSpec.uri)
        val header: ByteArray
        val outerLength: Long?
        try {
            outerLength = probeSource.open(probeSpec).takeIf { it != C.LENGTH_UNSET.toLong() }
            header = probeSource.readPrefix(KUGOU_DESCRIPTOR_SIZE)
        } finally {
            probeSource.close()
        }

        return when (
            val probe = probeKugouProtectedContainer(
                displayName = null,
                headerPrefix = header,
                sourceLength = outerLength,
            )
        ) {
            ProtectedContainerProbeResult.NotProtected -> openOrdinary(dataSpec)
            is ProtectedContainerProbeResult.KugouProtected -> when (probe.descriptor.capability) {
                ProtectedContainerCapability.SupportedV3Slot1 -> if (
                    explicitlyUnsupportedProtectedVariant(dataSpec.uri)
                ) {
                    throw UnsupportedProtectedContainerException(
                        ProtectedContainerCapability.RecognizedButNotEnabled,
                    )
                } else {
                    openProtected(dataSpec, probe.descriptor, outerLength)
                }
                else -> throw UnsupportedProtectedContainerException(probe.descriptor.capability)
            }
            is ProtectedContainerProbeResult.Unreadable ->
                throw IOException("Protected MediaStore playback source is unreadable")
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(activeSource) { "DataSource is not open" }.read(buffer, offset, length)

    override fun getUri(): Uri? = activeSource?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        activeSource?.responseHeaders.orEmpty()

    override fun close() {
        val source = activeSource
        activeSource = null
        source?.close()
    }

    private fun openOrdinary(dataSpec: DataSpec): Long {
        val source = createDelegate()
        return openActive(source, dataSpec)
    }

    private fun openProtected(
        dataSpec: DataSpec,
        descriptor: KugouProtectedDescriptor,
        outerLength: Long?,
    ): Long {
        val source = KgmTransformingDataSource(
            delegate = createDelegate(),
            descriptor = descriptor,
            outerLength = outerLength,
        )
        return openActive(source, dataSpec)
    }

    private fun openActive(source: DataSource, dataSpec: DataSpec): Long {
        return try {
            source.open(dataSpec).also { activeSource = source }
        } catch (error: Exception) {
            runCatching { source.close() }
            throw error
        }
    }

    private fun createDelegate(): DataSource = delegateFactory.createDataSource().also { source ->
        transferListeners.forEach(source::addTransferListener)
    }

    private fun DataSource.readPrefix(maximumSize: Int): ByteArray {
        val buffer = ByteArray(maximumSize)
        var total = 0
        while (total < buffer.size) {
            val count = read(buffer, total, buffer.size - total)
            if (count <= 0) break
            total += count
        }
        return buffer.copyOf(total)
    }
}

internal class UnsupportedProtectedContainerException(
    val capability: ProtectedContainerCapability,
) : IOException("Protected MediaStore playback source is not supported: $capability")

internal fun ContentResolver.isExplicitlyUnsupportedKgmPlaybackVariant(uri: Uri): Boolean {
    val displayName = query(
        uri,
        arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor ->
        val index = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
    return isExplicitlyUnsupportedKgmPlaybackName(displayName)
}

internal fun isExplicitlyUnsupportedKgmPlaybackName(displayName: String?): Boolean =
    displayName?.lowercase(Locale.ROOT)?.endsWith(".kgma") == true

private fun Uri.isMediaStoreAudioUri(): Boolean {
    if (scheme != ContentResolver.SCHEME_CONTENT || authority != MediaStore.AUTHORITY) return false
    val segments = pathSegments
    return segments.size == 4 &&
        segments[0].isNotBlank() &&
        segments[1] == "audio" &&
        segments[2] == "media" &&
        segments[3].toLongOrNull() != null
}
