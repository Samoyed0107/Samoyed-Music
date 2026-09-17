package com.wenking.samoyedmusic.feature.localmusic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouProtectedContainerTest {
    @Test
    fun playbackProbeUsesHeaderTruthWithoutDisplayName() {
        val result = probeKugouProtectedContainer(
            displayName = null,
            headerPrefix = syntheticHeader(),
            sourceLength = 4_096L,
        ) as ProtectedContainerProbeResult.KugouProtected

        assertEquals(ProtectedContainerFamily.Kgm, result.descriptor.family)
        assertEquals(ProtectedContainerCapability.SupportedV3Slot1, result.descriptor.capability)
    }

    @Test
    fun realSampleDescriptorMapsToSupportedKgmV3Slot1() {
        val header = syntheticHeader(
            magic = KGM_MAGIC,
            audioOffset = 1_024L,
            cryptoVersion = 3L,
            cryptoSlot = 1L,
            cryptoKey = ByteArray(16) { it.toByte() },
        )

        val result = probeKugouProtectedContainer(
            displayName = "real_MQ.kgm.flac",
            headerPrefix = header,
            sourceLength = 4_096L,
        ) as ProtectedContainerProbeResult.KugouProtected

        assertEquals(ProtectedContainerFamily.Kgm, result.descriptor.family)
        assertEquals(1_024L, result.descriptor.audioOffset)
        assertEquals(3L, result.descriptor.cryptoVersion)
        assertEquals(1L, result.descriptor.cryptoSlot)
        assertEquals(ProtectedContainerCapability.SupportedV3Slot1, result.descriptor.capability)
        assertArrayEquals(ByteArray(16) { it.toByte() }, result.descriptor.cryptoKey)
    }

    @Test
    fun versionThreeSlotOtherThanOneIsRecognizedButUnsupported() {
        val result = probeKugouProtectedContainer(
            displayName = "slot-two.kgm",
            headerPrefix = syntheticHeader(cryptoVersion = 3L, cryptoSlot = 2L),
            sourceLength = 4_096L,
        ) as ProtectedContainerProbeResult.KugouProtected

        assertEquals(
            ProtectedContainerCapability.UnsupportedVariant(version = 3L, slot = 2L),
            result.descriptor.capability,
        )
    }

    @Test
    fun versionFiveIsRecognizedAsRequiringExternalKeyMaterial() {
        val result = probeKugouProtectedContainer(
            displayName = "kgg-era.kgm",
            headerPrefix = syntheticHeader(cryptoVersion = 5L, cryptoSlot = 1L),
            sourceLength = 4_096L,
        ) as ProtectedContainerProbeResult.KugouProtected

        assertEquals(
            ProtectedContainerCapability.UnsupportedExternalKeyMaterial,
            result.descriptor.capability,
        )
    }

    @Test
    fun kgmaAndVprAreRecognizedButNotEnabled() {
        val kgma = probeKugouProtectedContainer(
            displayName = "disabled.kgma",
            headerPrefix = syntheticHeader(),
            sourceLength = 4_096L,
        ) as ProtectedContainerProbeResult.KugouProtected
        val vpr = probeKugouProtectedContainer(
            displayName = "disabled.vpr.flac",
            headerPrefix = syntheticHeader(magic = VPR_MAGIC),
            sourceLength = 4_096L,
        ) as ProtectedContainerProbeResult.KugouProtected

        assertEquals(ProtectedContainerCapability.RecognizedButNotEnabled, kgma.descriptor.capability)
        assertEquals(ProtectedContainerFamily.Vpr, vpr.descriptor.family)
        assertEquals(ProtectedContainerCapability.RecognizedButNotEnabled, vpr.descriptor.capability)
    }

    @Test
    fun suspiciousFilenameOnlyTriggersProbeAndNeverProvesProtection() {
        assertTrue(isKugouProtectedContainerCandidate("track.kgm"))
        assertTrue(isKugouProtectedContainerCandidate("TRACK.KGM.FLAC"))
        assertTrue(isKugouProtectedContainerCandidate("track.kgma"))
        assertTrue(isKugouProtectedContainerCandidate("track.vpr"))
        assertTrue(isKugouProtectedContainerCandidate("track.VPR.FLAC"))
        assertFalse(isKugouProtectedContainerCandidate("track.flac"))

        assertEquals(
            ProtectedContainerProbeResult.NotProtected,
            probeKugouProtectedContainer(
                displayName = "fake.kgm.flac",
                headerPrefix = "fLaC".toByteArray(),
                sourceLength = 4_096L,
            ),
        )
    }

    @Test
    fun fullMagicWithShortDescriptorIsMalformedAndCannotFallThrough() {
        val result = probeKugouProtectedContainer(
            displayName = "truncated.kgm.flac",
            headerPrefix = KGM_MAGIC.copyOf(),
            sourceLength = KGM_MAGIC.size.toLong(),
        )

        assertEquals(
            ProtectedContainerProbeResult.Unreadable(
                family = ProtectedContainerFamily.Kgm,
                reason = ProtectedContainerUnreadableReason.MalformedDescriptor,
            ),
            result,
        )
    }

    @Test
    fun audioOffsetMustLeaveARealPayloadWithinKnownSourceLength() {
        val beforeDescriptor = probeKugouProtectedContainer(
            displayName = "invalid.kgm",
            headerPrefix = syntheticHeader(audioOffset = 59L),
            sourceLength = 4_096L,
        )
        val atEnd = probeKugouProtectedContainer(
            displayName = "invalid.kgm",
            headerPrefix = syntheticHeader(audioOffset = 4_096L),
            sourceLength = 4_096L,
        )
        val uint32Maximum = probeKugouProtectedContainer(
            displayName = "invalid.kgm",
            headerPrefix = syntheticHeader(audioOffset = 0xffff_ffffL),
            sourceLength = 4_096L,
        )

        listOf(beforeDescriptor, atEnd, uint32Maximum).forEach { result ->
            assertEquals(
                ProtectedContainerProbeResult.Unreadable(
                    family = ProtectedContainerFamily.Kgm,
                    reason = ProtectedContainerUnreadableReason.InvalidAudioOffset,
                ),
                result,
            )
        }
    }

    private fun syntheticHeader(
        magic: ByteArray = KGM_MAGIC,
        audioOffset: Long = 1_024L,
        cryptoVersion: Long = 3L,
        cryptoSlot: Long = 1L,
        cryptoKey: ByteArray = ByteArray(16) { (0x40 + it).toByte() },
    ): ByteArray = ByteArray(KUGOU_DESCRIPTOR_SIZE).also { bytes ->
        magic.copyInto(bytes, destinationOffset = 0)
        writeUInt32LittleEndian(bytes, 0x10, audioOffset)
        writeUInt32LittleEndian(bytes, 0x14, cryptoVersion)
        writeUInt32LittleEndian(bytes, 0x18, cryptoSlot)
        ByteArray(16) { (0x20 + it).toByte() }.copyInto(bytes, destinationOffset = 0x1c)
        cryptoKey.copyInto(bytes, destinationOffset = 0x2c)
    }

    private fun writeUInt32LittleEndian(target: ByteArray, offset: Int, value: Long) {
        repeat(4) { index -> target[offset + index] = (value ushr (index * 8)).toByte() }
    }
}
