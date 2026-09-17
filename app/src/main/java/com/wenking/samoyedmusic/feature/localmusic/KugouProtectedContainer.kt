package com.wenking.samoyedmusic.feature.localmusic

import java.util.Locale

internal const val KUGOU_DESCRIPTOR_SIZE: Int = 0x3c

private val KGM_MAGIC_BYTES = byteArrayOf(
    0x7c, 0xd5.toByte(), 0x32, 0xeb.toByte(), 0x86.toByte(), 0x02, 0x7f, 0x4b,
    0xa8.toByte(), 0xaf.toByte(), 0xa6.toByte(), 0x8e.toByte(), 0x0f, 0xff.toByte(),
    0x99.toByte(), 0x14,
)
private val VPR_MAGIC_BYTES = byteArrayOf(
    0x05, 0x28, 0xbc.toByte(), 0x96.toByte(), 0xe9.toByte(), 0xe4.toByte(), 0x5a, 0x43,
    0x91.toByte(), 0xaa.toByte(), 0xbd.toByte(), 0xd0.toByte(), 0x7a, 0xf5.toByte(),
    0x36, 0x31,
)

internal val KGM_MAGIC: ByteArray
    get() = KGM_MAGIC_BYTES.copyOf()

internal val VPR_MAGIC: ByteArray
    get() = VPR_MAGIC_BYTES.copyOf()

enum class ProtectedContainerFamily {
    Kgm,
    Vpr,
}

sealed interface ProtectedContainerCapability {
    data object SupportedV3Slot1 : ProtectedContainerCapability
    data object UnsupportedExternalKeyMaterial : ProtectedContainerCapability
    data class UnsupportedVariant(
        val version: Long,
        val slot: Long,
    ) : ProtectedContainerCapability

    data object RecognizedButNotEnabled : ProtectedContainerCapability
}

data class KugouProtectedDescriptor(
    val family: ProtectedContainerFamily,
    val audioOffset: Long,
    val cryptoVersion: Long,
    val cryptoSlot: Long,
    val cryptoKey: ByteArray,
    val capability: ProtectedContainerCapability,
)

enum class ProtectedContainerUnreadableReason {
    MalformedDescriptor,
    InvalidAudioOffset,
    SourceMissing,
    SourceReadFailed,
}

sealed interface ProtectedContainerProbeResult {
    data object NotProtected : ProtectedContainerProbeResult

    data class KugouProtected(
        val descriptor: KugouProtectedDescriptor,
    ) : ProtectedContainerProbeResult

    data class Unreadable(
        val family: ProtectedContainerFamily?,
        val reason: ProtectedContainerUnreadableReason,
    ) : ProtectedContainerProbeResult
}

internal fun isKugouProtectedContainerCandidate(displayName: String?): Boolean =
    protectedContainerCandidateKind(displayName) != null

internal fun probeKugouProtectedContainer(
    displayName: String?,
    headerPrefix: ByteArray,
    sourceLength: Long?,
): ProtectedContainerProbeResult {
    val candidateKind = protectedContainerCandidateKind(displayName)
    if (displayName != null && candidateKind == null) {
        return ProtectedContainerProbeResult.NotProtected
    }
    val family = when {
        headerPrefix.startsWith(KGM_MAGIC_BYTES) -> ProtectedContainerFamily.Kgm
        headerPrefix.startsWith(VPR_MAGIC_BYTES) -> ProtectedContainerFamily.Vpr
        else -> return ProtectedContainerProbeResult.NotProtected
    }
    if (headerPrefix.size < KUGOU_DESCRIPTOR_SIZE) {
        return ProtectedContainerProbeResult.Unreadable(
            family = family,
            reason = ProtectedContainerUnreadableReason.MalformedDescriptor,
        )
    }

    val audioOffset = headerPrefix.readUInt32LittleEndian(0x10)
    val cryptoVersion = headerPrefix.readUInt32LittleEndian(0x14)
    val cryptoSlot = headerPrefix.readUInt32LittleEndian(0x18)
    if (
        audioOffset < KUGOU_DESCRIPTOR_SIZE.toLong() ||
        sourceLength != null && (sourceLength <= KUGOU_DESCRIPTOR_SIZE || audioOffset >= sourceLength)
    ) {
        return ProtectedContainerProbeResult.Unreadable(
            family = family,
            reason = ProtectedContainerUnreadableReason.InvalidAudioOffset,
        )
    }

    val capability = when {
        family == ProtectedContainerFamily.Vpr ||
            candidateKind != null && candidateKind != ProtectedContainerCandidateKind.Kgm ->
            ProtectedContainerCapability.RecognizedButNotEnabled
        cryptoVersion == 3L && cryptoSlot == 1L ->
            ProtectedContainerCapability.SupportedV3Slot1
        cryptoVersion == 5L ->
            ProtectedContainerCapability.UnsupportedExternalKeyMaterial
        else -> ProtectedContainerCapability.UnsupportedVariant(
            version = cryptoVersion,
            slot = cryptoSlot,
        )
    }
    return ProtectedContainerProbeResult.KugouProtected(
        KugouProtectedDescriptor(
            family = family,
            audioOffset = audioOffset,
            cryptoVersion = cryptoVersion,
            cryptoSlot = cryptoSlot,
            cryptoKey = headerPrefix.copyOfRange(0x2c, KUGOU_DESCRIPTOR_SIZE),
            capability = capability,
        ),
    )
}

private enum class ProtectedContainerCandidateKind {
    Kgm,
    Kgma,
    Vpr,
}

private fun protectedContainerCandidateKind(displayName: String?): ProtectedContainerCandidateKind? {
    val normalized = displayName?.lowercase(Locale.ROOT) ?: return null
    return when {
        normalized.endsWith(".kgm.flac") || normalized.endsWith(".kgm") ->
            ProtectedContainerCandidateKind.Kgm
        normalized.endsWith(".kgma") -> ProtectedContainerCandidateKind.Kgma
        normalized.endsWith(".vpr.flac") || normalized.endsWith(".vpr") ->
            ProtectedContainerCandidateKind.Vpr
        else -> null
    }
}

private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
    size >= prefix.size && prefix.indices.all { index -> this[index] == prefix[index] }

private fun ByteArray.readUInt32LittleEndian(offset: Int): Long =
    (this[offset].toLong() and 0xffL) or
        ((this[offset + 1].toLong() and 0xffL) shl 8) or
        ((this[offset + 2].toLong() and 0xffL) shl 16) or
        ((this[offset + 3].toLong() and 0xffL) shl 24)
