package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.wenking.samoyedmusic.feature.localmusic.KGM_MAGIC
import com.wenking.samoyedmusic.feature.localmusic.VPR_MAGIC
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerCapability
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LocalPlaybackDataSourceTest {
    private val expectedDecoded = byteArrayOf(
        0xf6.toByte(), 0xdb.toByte(), 0x8a.toByte(), 0x3e, 0xf4.toByte(), 0x68,
        0xef.toByte(), 0xd2.toByte(), 0x5a, 0x50, 0xa0.toByte(), 0x3b, 0x54, 0x3c,
        0x3b, 0xa4.toByte(), 0xcf.toByte(), 0x11, 0x18, 0x3b, 0xf2.toByte(),
        0xd2.toByte(), 0x0c, 0xd1.toByte(), 0xe6.toByte(), 0xa4.toByte(), 0x72,
        0xee.toByte(), 0xe7.toByte(), 0x32, 0x90.toByte(), 0xcf.toByte(),
    )

    @Test
    fun nonMediaStoreSourcesOpenOnceWithOriginalDataSpec() {
        val locations = listOf(
            "https://example.test/audio.mp3",
            "asset:///demo.mp3",
            "rawresource:///7",
            "content://provider.example/audio/42",
            "content://media/external/video/media/42",
        )

        locations.forEach { location ->
            val bytes = ByteArray(128) { it.toByte() }
            val delegate = RecordingDataSourceFactory(mapOf(location to bytes))
            val original = DataSpec(Uri.parse(location), 7L, 23L)
            val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

            assertEquals(23L, source.open(original))
            source.close()

            assertEquals(location, 1, delegate.openedSpecs.size)
            assertSame(location, original, delegate.openedSpecs.single())
        }
    }

    @Test
    fun ordinaryMediaStoreAudioUsesBoundedProbeThenOriginalDataSpec() {
        val location = "content://media/external_primary/audio/media/42"
        val bytes = ByteArray(256) { index -> (index + 1).toByte() }
        val delegate = RecordingDataSourceFactory(mapOf(location to bytes))
        val original = DataSpec(Uri.parse(location), 11L, 29L)
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        assertEquals(29L, source.open(original))
        source.close()

        assertEquals(2, delegate.openedSpecs.size)
        assertEquals(0L, delegate.openedSpecs[0].position)
        assertEquals(C.LENGTH_UNSET.toLong(), delegate.openedSpecs[0].length)
        assertEquals(60, delegate.instances[0].totalBytesRead)
        assertSame(original, delegate.openedSpecs[1])
    }

    @Test
    fun supportedKgmMapsLogicalOpenPositionToPayloadAndDecodesBoundedRead() {
        val location = "content://media/external_primary/audio/media/43"
        val outer = supportedKgmOuter()
        val delegate = RecordingDataSourceFactory(mapOf(location to outer))
        val original = DataSpec(Uri.parse(location), 5L, 10L)
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        assertEquals(10L, source.open(original))
        val actual = ByteArray(10)
        assertEquals(10, source.read(actual, 0, actual.size))
        source.close()

        assertEquals(2, delegate.openedSpecs.size)
        assertEquals(64L + 5L, delegate.openedSpecs[1].position)
        assertEquals(10L, delegate.openedSpecs[1].length)
        assertArrayEquals(expectedDecoded.copyOfRange(5, 15), actual)
    }

    @Test
    fun supportedKgmRejectsEncryptedPositionOverflow() {
        val location = "content://media/external_primary/audio/media/44"
        val delegate = RecordingDataSourceFactory(mapOf(location to supportedKgmOuter()))
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        assertThrows(IOException::class.java) {
            source.open(DataSpec(Uri.parse(location), Long.MAX_VALUE - 32L, 1L))
        }
    }

    @Test
    fun lengthUnsetUsesKnownOuterLengthMinusAudioOffsetAndPosition() {
        val location = "content://media/external_primary/audio/media/45"
        val delegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalOpenReturnsUnknown = true,
        )
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        val resolvedLength = source.open(DataSpec(Uri.parse(location), 5L, C.LENGTH_UNSET.toLong()))
        source.close()

        assertEquals(expectedDecoded.size.toLong() - 5L, resolvedLength)
    }

    @Test
    fun boundedLengthStaysBoundedWhenFinalSourceReportsUnknown() {
        val location = "content://media/external_primary/audio/media/450"
        val delegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalOpenReturnsUnknown = true,
            finalIgnoresRequestedLength = true,
        )
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        val resolvedLength = source.open(DataSpec(Uri.parse(location), 5L, 10L))
        val actual = ByteArray(14)

        assertEquals(6, source.read(actual, 0, 6))
        assertEquals(4, source.read(actual, 6, 6))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(actual, 10, 4))
        source.close()

        assertEquals(10L, resolvedLength)
        assertArrayEquals(expectedDecoded.copyOfRange(5, 15), actual.copyOfRange(0, 10))
        assertEquals(10, delegate.instances[1].totalBytesRead)
    }

    @Test
    fun boundedLengthCapsOversizedKnownDelegateAcrossMultipleReads() {
        val location = "content://media/external_primary/audio/media/451"
        val delegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalOpenLengthOverride = 100L,
            finalIgnoresRequestedLength = true,
        )
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        assertEquals(10L, source.open(DataSpec(Uri.parse(location), 5L, 10L)))
        val actual = ByteArray(17)

        assertEquals(7, source.read(actual, 0, 7))
        assertEquals(3, source.read(actual, 7, 7))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(actual, 10, 7))
        source.close()

        assertArrayEquals(expectedDecoded.copyOfRange(5, 15), actual.copyOfRange(0, 10))
        assertEquals(10, delegate.instances[1].totalBytesRead)
    }

    @Test
    fun boundedLengthDecrementsByActualShortPositiveReads() {
        val location = "content://media/external_primary/audio/media/452"
        val delegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalMaximumReadSize = 3,
            finalIgnoresRequestedLength = true,
        )
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        assertEquals(10L, source.open(DataSpec(Uri.parse(location), 5L, 10L)))
        val actual = ByteArray(10)

        assertEquals(3, source.read(actual, 0, 8))
        assertEquals(3, source.read(actual, 3, 7))
        assertEquals(3, source.read(actual, 6, 4))
        assertEquals(1, source.read(actual, 9, 1))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1), 0, 1))
        source.close()

        assertArrayEquals(expectedDecoded.copyOfRange(5, 15), actual)
        assertEquals(10, delegate.instances[1].totalBytesRead)
    }

    @Test
    fun openAndEofSemanticsMatchTheDecodedPayloadBoundary() {
        val location = "content://media/external_primary/audio/media/46"
        val delegate = RecordingDataSourceFactory(mapOf(location to supportedKgmOuter()))
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        assertEquals(1L, source.open(DataSpec(Uri.parse(location), 31L, C.LENGTH_UNSET.toLong())))
        source.close()
        assertEquals(0L, source.open(DataSpec(Uri.parse(location), 32L, C.LENGTH_UNSET.toLong())))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1), 0, 1))
        source.close()
        assertThrows(DataSourceException::class.java) {
            source.open(DataSpec(Uri.parse(location), 33L, C.LENGTH_UNSET.toLong()))
        }

        assertEquals(10L, source.open(DataSpec(Uri.parse(location), 30L, 10L)))
        val overlong = ByteArray(10)
        assertEquals(2, source.read(overlong, 0, overlong.size))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(overlong, 2, 8))
        assertEquals(0, source.read(overlong, 0, 0))
        source.close()
    }

    @Test
    fun knownPayloadRejectsPositionBeyondEofEvenIfDelegateIsPermissive() {
        val location = "content://media/external_primary/audio/media/460"
        val delegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalOpenReturnsUnknown = true,
            finalAllowsPositionPastEnd = true,
        )
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

        val failure = assertThrows(DataSourceException::class.java) {
            source.open(DataSpec(Uri.parse(location), 33L, C.LENGTH_UNSET.toLong()))
        }

        assertEquals(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, failure.reason)
    }

    @Test
    fun nonMonotonicRandomAccessMatchesReferenceWithoutReplayFromZero() {
        val location = "content://media/external_primary/audio/media/47"
        val delegate = RecordingDataSourceFactory(mapOf(location to supportedKgmOuter()))
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()
        val positions = listOf(0, 16, 7, 29, 32, 16, 3)

        positions.forEach { position ->
            val expected = expectedDecoded.copyOfRange(position, expectedDecoded.size)
            assertEquals(expected.size.toLong(), source.open(DataSpec(Uri.parse(location), position.toLong(), C.LENGTH_UNSET.toLong())))
            val actual = ByteArray(expected.size)
            var total = 0
            while (total < actual.size) {
                val count = source.read(actual, total, actual.size - total)
                if (count == C.RESULT_END_OF_INPUT) break
                total += count
            }
            assertEquals(expected.size, total)
            assertArrayEquals(expected, actual)
            source.close()
        }

        val streamingPositions = delegate.openedSpecs.filterIndexed { index, _ -> index % 2 == 1 }
            .map(DataSpec::position)
        assertEquals(positions.map { 64L + it }, streamingPositions)
    }

    @Test
    fun shortPositiveReadTransformsAndReturnsOnlyActualBytes() {
        val location = "content://media/external_primary/audio/media/48"
        val delegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalMaximumReadSize = 3,
        )
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()
        source.open(DataSpec(Uri.parse(location), 5L, 10L))
        val actual = ByteArray(10) { 0x7f }

        assertEquals(3, source.read(actual, 0, 10))
        source.close()

        assertArrayEquals(expectedDecoded.copyOfRange(5, 8), actual.copyOfRange(0, 3))
        assertArrayEquals(ByteArray(7) { 0x7f }, actual.copyOfRange(3, 10))
    }

    @Test
    fun uriPositionOffsetControlsTransformPositionWithoutChangingEncryptedSeek() {
        val location = "content://media/external_primary/audio/media/49"
        val delegate = RecordingDataSourceFactory(mapOf(location to supportedKgmOuter()))
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()
        val spec = DataSpec.Builder()
            .setUri(location)
            .setUriPositionOffset(1_000L)
            .setPosition(5L)
            .setLength(3L)
            .build()
        source.open(spec)
        val actual = ByteArray(3)

        assertEquals(3, source.read(actual, 0, actual.size))
        source.close()

        assertEquals(69L, delegate.openedSpecs[1].position)
        assertArrayEquals(byteArrayOf(0xfc.toByte(), 0x55, 0xa7.toByte()), actual)
    }

    @Test
    fun ordinaryMediaStoreFormatsRemainByteForByteUnchanged() {
        val fixtures = listOf(
            "mp3" to "ID3ordinary-mp3".toByteArray(),
            "m4a" to byteArrayOf(0, 0, 0, 16) + "ftypM4A ordinary".toByteArray(),
            "flac" to "fLaCordinary-flac".toByteArray(),
            "ogg" to "OggSordinary-vorbis".toByteArray(),
            "opus" to "OggSordinary-opus".toByteArray(),
            "wav" to "RIFFordinary-WAVE".toByteArray(),
        )

        fixtures.forEachIndexed { index, (format, bytes) ->
            val location = "content://media/external_primary/audio/media/${100 + index}"
            val delegate = RecordingDataSourceFactory(mapOf(location to bytes))
            val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()
            val original = DataSpec(Uri.parse(location))
            source.open(original)
            val actual = ByteArray(bytes.size)

            assertEquals(format, bytes.size, source.read(actual, 0, actual.size))
            source.close()

            assertArrayEquals(format, bytes, actual)
            assertSame(format, original, delegate.openedSpecs[1])
        }
    }

    @Test
    fun recognizedUnsupportedProtectedSourcesFailInsteadOfEmittingEncryptedBytes() {
        val variants = listOf(
            ProtectedContainerCapability.UnsupportedVariant(3L, 2L) to supportedKgmOuter(cryptoSlot = 2L),
            ProtectedContainerCapability.UnsupportedExternalKeyMaterial to supportedKgmOuter(cryptoVersion = 5L),
            ProtectedContainerCapability.RecognizedButNotEnabled to supportedKgmOuter(magic = VPR_MAGIC),
        )

        variants.forEachIndexed { index, (capability, outer) ->
            val location = "content://media/external_primary/audio/media/${200 + index}"
            val delegate = RecordingDataSourceFactory(mapOf(location to outer))
            val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()

            val failure = assertThrows(UnsupportedProtectedContainerException::class.java) {
                source.open(DataSpec(Uri.parse(location)))
            }

            assertEquals(capability, failure.capability)
            assertEquals(1, delegate.instances.size)
        }
    }

    @Test
    fun explicitKgmaNameVetoRejectsContentEquivalentV3Slot1BeforeStreamingOpen() {
        val location = "content://media/external_primary/audio/media/250"
        val delegate = RecordingDataSourceFactory(mapOf(location to supportedKgmOuter()))
        val source = LocalPlaybackDataSourceFactory(
            delegate = delegate,
            explicitlyUnsupportedProtectedVariant = { uri -> uri.toString() == location },
        ).createDataSource()

        val failure = assertThrows(UnsupportedProtectedContainerException::class.java) {
            source.open(DataSpec(Uri.parse(location)))
        }

        assertEquals(ProtectedContainerCapability.RecognizedButNotEnabled, failure.capability)
        assertEquals(1, delegate.instances.size)
        assertTrue(isExplicitlyUnsupportedKgmPlaybackName("TRACK.KGMA"))
        assertTrue(!isExplicitlyUnsupportedKgmPlaybackName("track.kgm"))
        assertTrue(!isExplicitlyUnsupportedKgmPlaybackName(null))
    }

    @Test
    fun permissionAndMissingSourceFailuresRemainSourceTruth() {
        val location = "content://media/external_primary/audio/media/300"
        val permissionDelegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            probeOpenFailure = SecurityException("permission revoked"),
        )
        val missingDelegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalOpenFailure = IOException("source missing"),
        )

        assertThrows(SecurityException::class.java) {
            LocalPlaybackDataSourceFactory(permissionDelegate).createDataSource()
                .open(DataSpec(Uri.parse(location)))
        }
        val missing = assertThrows(IOException::class.java) {
            LocalPlaybackDataSourceFactory(missingDelegate).createDataSource()
                .open(DataSpec(Uri.parse(location)))
        }
        assertEquals("source missing", missing.message)
    }

    @Test
    fun permissionAndMissingFailuresDuringReadTerminateTheActiveStream() {
        val location = "content://media/external_primary/audio/media/302"
        val missingDelegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalReadFailure = IOException("source disappeared"),
        )
        val permissionDelegate = RecordingDataSourceFactory(
            bytesByUri = mapOf(location to supportedKgmOuter()),
            finalReadFailure = SecurityException("permission revoked"),
        )

        val missingSource = LocalPlaybackDataSourceFactory(missingDelegate).createDataSource()
        missingSource.open(DataSpec(Uri.parse(location)))
        val missing = assertThrows(IOException::class.java) {
            missingSource.read(ByteArray(1), 0, 1)
        }
        missingSource.close()
        assertEquals("source disappeared", missing.message)

        val permissionSource = LocalPlaybackDataSourceFactory(permissionDelegate).createDataSource()
        permissionSource.open(DataSpec(Uri.parse(location)))
        assertThrows(SecurityException::class.java) {
            permissionSource.read(ByteArray(1), 0, 1)
        }
        permissionSource.close()
    }

    @Test
    fun transferListenerIsAttachedOnceToEachRealDelegate() {
        val location = "content://media/external_primary/audio/media/301"
        val delegate = RecordingDataSourceFactory(mapOf(location to supportedKgmOuter()))
        val source = LocalPlaybackDataSourceFactory(delegate).createDataSource()
        source.addTransferListener(NoOpTransferListener)

        source.open(DataSpec(Uri.parse(location)))
        source.close()

        assertEquals(listOf(1, 1), delegate.instances.map(RecordingDataSource::listenerCount))
    }

    private fun supportedKgmOuter(
        magic: ByteArray = KGM_MAGIC,
        cryptoVersion: Long = 3L,
        cryptoSlot: Long = 1L,
    ): ByteArray {
        val audioOffset = 64
        val header = ByteArray(audioOffset)
        magic.copyInto(header)
        writeUInt32LittleEndian(header, 0x10, audioOffset.toLong())
        writeUInt32LittleEndian(header, 0x14, cryptoVersion)
        writeUInt32LittleEndian(header, 0x18, cryptoSlot)
        ByteArray(16) { it.toByte() }.copyInto(header, destinationOffset = 0x2c)
        return header + ByteArray(expectedDecoded.size) { it.toByte() }
    }

    private fun writeUInt32LittleEndian(target: ByteArray, offset: Int, value: Long) {
        repeat(4) { index -> target[offset + index] = (value ushr (index * 8)).toByte() }
    }

    private class RecordingDataSourceFactory(
        private val bytesByUri: Map<String, ByteArray>,
        private val finalOpenReturnsUnknown: Boolean = false,
        private val finalOpenLengthOverride: Long? = null,
        private val finalIgnoresRequestedLength: Boolean = false,
        private val finalMaximumReadSize: Int = Int.MAX_VALUE,
        private val finalAllowsPositionPastEnd: Boolean = false,
        private val probeOpenFailure: Throwable? = null,
        private val finalOpenFailure: Throwable? = null,
        private val finalReadFailure: Throwable? = null,
    ) : DataSource.Factory {
        val openedSpecs = mutableListOf<DataSpec>()
        val instances = mutableListOf<RecordingDataSource>()

        override fun createDataSource(): DataSource = RecordingDataSource(
            bytesByUri = bytesByUri,
            openedSpecs = openedSpecs,
            returnUnknownLength = finalOpenReturnsUnknown && instances.isNotEmpty(),
            openLengthOverride = if (instances.isEmpty()) null else finalOpenLengthOverride,
            ignoreRequestedLength = instances.isNotEmpty() && finalIgnoresRequestedLength,
            maximumReadSize = if (instances.isEmpty()) Int.MAX_VALUE else finalMaximumReadSize,
            allowPositionPastEnd = instances.isNotEmpty() && finalAllowsPositionPastEnd,
            openFailure = if (instances.isEmpty()) probeOpenFailure else finalOpenFailure,
            readFailure = if (instances.isEmpty()) null else finalReadFailure,
        )
            .also(instances::add)
    }

    private class RecordingDataSource(
        private val bytesByUri: Map<String, ByteArray>,
        private val openedSpecs: MutableList<DataSpec>,
        private val returnUnknownLength: Boolean,
        private val openLengthOverride: Long?,
        private val ignoreRequestedLength: Boolean,
        private val maximumReadSize: Int,
        private val allowPositionPastEnd: Boolean,
        private val openFailure: Throwable?,
        private val readFailure: Throwable?,
    ) : DataSource {
        private var currentUri: Uri? = null
        private var bytes: ByteArray = ByteArray(0)
        private var readPosition: Int = 0
        private var bytesRemaining: Int = 0
        var totalBytesRead: Int = 0
            private set
        var listenerCount: Int = 0
            private set

        override fun addTransferListener(transferListener: TransferListener) {
            listenerCount += 1
        }

        override fun open(dataSpec: DataSpec): Long {
            openFailure?.let { throw it }
            openedSpecs += dataSpec
            currentUri = dataSpec.uri
            bytes = requireNotNull(bytesByUri[dataSpec.uri.toString()])
            if (!allowPositionPastEnd && dataSpec.position > bytes.size.toLong()) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            readPosition = dataSpec.position.toInt()
            val available = bytes.size - readPosition
            bytesRemaining = if (ignoreRequestedLength || dataSpec.length == C.LENGTH_UNSET.toLong()) {
                available
            } else {
                minOf(available.toLong(), dataSpec.length).toInt()
            }
            return if (openLengthOverride != null) {
                openLengthOverride
            } else if (returnUnknownLength) {
                C.LENGTH_UNSET.toLong()
            } else if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                bytesRemaining.toLong()
            } else {
                dataSpec.length
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            readFailure?.let { throw it }
            if (length == 0) return 0
            if (bytesRemaining == 0) return C.RESULT_END_OF_INPUT
            val count = minOf(length, bytesRemaining, maximumReadSize)
            bytes.copyInto(buffer, offset, readPosition, readPosition + count)
            readPosition += count
            bytesRemaining -= count
            totalBytesRead += count
            return count
        }

        override fun getUri(): Uri? = currentUri

        override fun close() {
            currentUri = null
        }
    }

    private object NoOpTransferListener : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onBytesTransferred(
            source: DataSource,
            dataSpec: DataSpec,
            isNetwork: Boolean,
            bytesTransferred: Int,
        ) = Unit
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    }
}
