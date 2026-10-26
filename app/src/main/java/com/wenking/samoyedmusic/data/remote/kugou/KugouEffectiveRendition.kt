package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality

internal data class KugouEffectiveRendition(
    val quality: AudioQuality?,
    val hash: String?,
)

private val ordinaryRenditionPriority = listOf(
    AudioQuality.HiRes,
    AudioQuality.SuperQuality,
    AudioQuality.HighQuality,
    AudioQuality.Standard,
)

internal fun KugouPrivilegeEvidence.resolveEffectiveRendition(
    requestedQuality: AudioQuality?,
): KugouEffectiveRendition {
    // A null preference preserves the existing provider default. Access alone
    // (including a child with no hash) cannot establish rendition availability.
    val requestedIndex = ordinaryRenditionPriority.indexOf(requestedQuality)
    if (requestedIndex >= 0) {
        ordinaryRenditionPriority.drop(requestedIndex).forEach { quality ->
            val firstChild = qualityPlaybackAccesses.firstOrNull { it.quality == quality }
            val renditionHash = normalizedRenditionHash(firstChild?.hash)
                ?: normalizedRenditionHash(qualityHashes[quality])
            renditionHash?.let { hash ->
                return KugouEffectiveRendition(quality, hash)
            }
        }
    }
    // Without a usable rendition hash, availability is unknown; keep the
    // existing request behavior instead of manufacturing a downgrade.
    return KugouEffectiveRendition(requestedQuality, null)
}

/** An explicit selection does not borrow another tier's advertised hash. */
internal fun KugouPrivilegeEvidence.resolveExactRendition(quality: AudioQuality?): KugouEffectiveRendition {
    if (quality == null) return KugouEffectiveRendition(null, null)
    val child = qualityPlaybackAccesses.firstOrNull { it.quality == quality }
    val hash = normalizedRenditionHash(child?.hash) ?: normalizedRenditionHash(qualityHashes[quality])
    return KugouEffectiveRendition(quality, hash)
}

internal fun lowerKugouRenditionQualities(quality: AudioQuality?): List<AudioQuality> {
    val index = ordinaryRenditionPriority.indexOf(quality)
    return if (index < 0) emptyList() else ordinaryRenditionPriority.drop(index + 1)
}

internal fun KugouPrivilegeEvidence.renditionQualityForHash(hash: String): AudioQuality? {
    val normalizedHash = normalizedRenditionHash(hash) ?: return null
    qualityPlaybackAccesses.firstOrNull { it.hash == normalizedHash }?.let { return it.quality }
    topRenditionEvidence?.takeIf { it.hash == normalizedHash }?.let { return it.quality }
    return qualityHashes.entries.firstOrNull { (_, value) -> value == normalizedHash }?.key
}
