package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import com.wenking.samoyedmusic.feature.localmusic.KUGOU_DESCRIPTOR_SIZE
import com.wenking.samoyedmusic.feature.localmusic.KGM_MAGIC
import com.wenking.samoyedmusic.feature.localmusic.KgmRandomAccessSource
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerCapability
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerFamily
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerProbeResult
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerUnreadableReason
import com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri
import java.io.IOException
import java.io.FileNotFoundException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouProtectedContainerInspectorTest {
    @Test
    fun supportedV3Slot1ReadsOnlyDescriptorAndBoundedLogicalPrefix() {
        val encryptedFlacPrefix = byteArrayOf(
            0x90.toByte(), 0xe6.toByte(), 0x59, 0xae.toByte(), 0xb0.toByte(), 0xed.toByte(),
            0x19, 0xf5.toByte(), 0xf2.toByte(), 0x59, 0xaa.toByte(), 0x80.toByte(),
            0x18, 0xf1.toByte(), 0x85.toByte(), 0xeb.toByte(), 0x2f, 0x10, 0x8a.toByte(),
            0x98.toByte(), 0xc6.toByte(), 0xe7.toByte(), 0xda.toByte(), 0xd6.toByte(),
            0x9e.toByte(), 0xfd.toByte(), 0x48, 0x15, 0x8b.toByte(), 0x0f, 0x8e.toByte(),
            0x20, 0xb5.toByte(), 0x89.toByte(), 0xd0.toByte(), 0x1a, 0xa3.toByte(),
            0xb1.toByte(), 0xf0.toByte(), 0x35, 0x9d.toByte(), 0xb1.toByte(), 0xcc.toByte(),
            0xd7.toByte(), 0x3e, 0xbc.toByte(), 0x50, 0x0b, 0x7e, 0x33, 0x69, 0x60,
            0x01, 0xf4.toByte(), 0x86.toByte(), 0x3f, 0x5e, 0x92.toByte(), 0xa0.toByte(),
            0x73, 0xdc.toByte(), 0x29, 0xc3.toByte(), 0xf5.toByte(),
        )
        val outer = syntheticHeader(audioOffset = 1_024L) +
            ByteArray(1_024 - KUGOU_DESCRIPTOR_SIZE) + encryptedFlacPrefix
        val source = ByteArraySource(outer)
        var metadataCalls = 0
        val inspector = KugouProtectedContainerInspector(
            sourceOpener = { source },
            transformedDurationProbe = {
                metadataCalls++
                60_000L
            },
        )

        val result = inspector.inspect(
            contentUri = ContentUri("content://media/external_primary/audio/media/7"),
            displayName = "real_MQ.kgm.flac",
            knownSize = outer.size.toLong(),
            needsDuration = true,
        )
        val protected = result.probeResult as ProtectedContainerProbeResult.KugouProtected

        assertEquals(ProtectedContainerCapability.SupportedV3Slot1, protected.descriptor.capability)
        assertArrayEquals("fLaC".toByteArray(), result.transformedPrefix!!.copyOfRange(0, 4))
        assertEquals(60_000L, result.transformedDurationMs)
        assertEquals(1, metadataCalls)
        assertEquals(listOf(0L to KUGOU_DESCRIPTOR_SIZE, 1_024L to 64), source.reads)
        assertTrue(source.closed)
    }

    @Test
    fun unsupportedVariantStopsAfterHeaderAndNeverRequestsMetadata() {
        val source = ByteArraySource(syntheticHeader(cryptoSlot = 2L) + ByteArray(1_024))
        var metadataCalls = 0
        val result = KugouProtectedContainerInspector(
            sourceOpener = { source },
            transformedDurationProbe = {
                metadataCalls++
                60_000L
            },
        ).inspect(ContentUri("content://one"), "unsupported.kgm", source.size, true)

        val protected = result.probeResult as ProtectedContainerProbeResult.KugouProtected
        assertEquals(ProtectedContainerCapability.UnsupportedVariant(3L, 2L), protected.descriptor.capability)
        assertEquals(listOf(0L to KUGOU_DESCRIPTOR_SIZE), source.reads)
        assertEquals(0, metadataCalls)
        assertTrue(source.closed)
    }

    @Test
    fun missingSourceAndReadFailureRemainDistinctFromMalformedDescriptor() {
        val missing = KugouProtectedContainerInspector(
            sourceOpener = { null },
            transformedDurationProbe = { null },
        ).inspect(ContentUri("content://missing"), "missing.kgm", null, false)
        val failed = KugouProtectedContainerInspector(
            sourceOpener = { ThrowingSource(IOException("read failed")) },
            transformedDurationProbe = { null },
        ).inspect(ContentUri("content://failed"), "failed.kgm", null, false)

        assertEquals(
            ProtectedContainerProbeResult.Unreadable(
                family = null,
                reason = ProtectedContainerUnreadableReason.SourceMissing,
            ),
            missing.probeResult,
        )
        assertEquals(
            ProtectedContainerProbeResult.Unreadable(
                family = null,
                reason = ProtectedContainerUnreadableReason.SourceReadFailed,
            ),
            failed.probeResult,
        )
    }

    @Test
    fun readTimeMissingSourceAndPayloadReadFailurePreserveExactTruth() {
        val missing = KugouProtectedContainerInspector(
            sourceOpener = { ThrowingSource(FileNotFoundException("gone")) },
            transformedDurationProbe = { null },
        ).inspect(ContentUri("content://gone"), "gone.kgm", null, false)
        val payloadFailure = KugouProtectedContainerInspector(
            sourceOpener = { HeaderThenThrowingSource(syntheticHeader()) },
            transformedDurationProbe = { null },
        ).inspect(ContentUri("content://payload"), "payload.kgm", 2_048L, false)

        assertEquals(
            ProtectedContainerProbeResult.Unreadable(
                family = null,
                reason = ProtectedContainerUnreadableReason.SourceMissing,
            ),
            missing.probeResult,
        )
        assertEquals(
            ProtectedContainerProbeResult.Unreadable(
                family = ProtectedContainerFamily.Kgm,
                reason = ProtectedContainerUnreadableReason.SourceReadFailed,
            ),
            payloadFailure.probeResult,
        )
    }

    @Test
    fun permissionFailureEscapesAsSecurityTruth() {
        val inspector = KugouProtectedContainerInspector(
            sourceOpener = { throw SecurityException("denied") },
            transformedDurationProbe = { null },
        )

        assertThrows(SecurityException::class.java) {
            inspector.inspect(ContentUri("content://denied"), "denied.kgm", null, false)
        }
    }

    private fun syntheticHeader(
        audioOffset: Long = 1_024L,
        cryptoVersion: Long = 3L,
        cryptoSlot: Long = 1L,
    ): ByteArray = ByteArray(KUGOU_DESCRIPTOR_SIZE).also { bytes ->
        KGM_MAGIC.copyInto(bytes)
        writeUInt32LittleEndian(bytes, 0x10, audioOffset)
        writeUInt32LittleEndian(bytes, 0x14, cryptoVersion)
        writeUInt32LittleEndian(bytes, 0x18, cryptoSlot)
        ByteArray(16) { it.toByte() }.copyInto(bytes, destinationOffset = 0x2c)
    }

    private fun writeUInt32LittleEndian(target: ByteArray, offset: Int, value: Long) {
        repeat(4) { index -> target[offset + index] = (value ushr (index * 8)).toByte() }
    }

    private class ByteArraySource(
        private val bytes: ByteArray,
    ) : KgmRandomAccessSource {
        override val size: Long = bytes.size.toLong()
        val reads = mutableListOf<Pair<Long, Int>>()
        var closed = false

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(size, bytes.size - position.toInt())
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            reads += position to count
            return count
        }

        override fun close() {
            closed = true
        }
    }

    private class ThrowingSource(
        private val failure: IOException,
    ) : KgmRandomAccessSource {
        override val size: Long? = null

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
            throw failure

        override fun close() = Unit
    }

    private class HeaderThenThrowingSource(
        private val header: ByteArray,
    ) : KgmRandomAccessSource {
        override val size: Long = 2_048L

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= 1_024L) throw IOException("payload read failed")
            val count = minOf(size, header.size - position.toInt())
            if (count <= 0) return -1
            header.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            return count
        }

        override fun close() = Unit
    }
}
