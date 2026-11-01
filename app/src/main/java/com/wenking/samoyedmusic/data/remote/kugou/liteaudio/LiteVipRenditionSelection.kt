package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouQualityPlaybackAccessEvidence
import com.wenking.samoyedmusic.data.remote.kugou.normalizedRenditionHash

/** Stage A contract; intentionally not connected to the accepted Free PlaybackService. */
internal enum class LiteVipQualityIntent { PREFERENCE_WITH_FALLBACK, EXACT_MANUAL }

internal data class LiteVipRendition(
    val quality: AudioQuality,
    val hash: String,
    val access: PlaybackAccess,
)

internal sealed interface LiteVipRenditionDecision {
    data class Selected(val rendition: LiteVipRendition) : LiteVipRenditionDecision
    data object NoProvenAuthorizedRendition : LiteVipRenditionDecision
}

internal data class LiteVipSelectedEvidence(
    val rendition: LiteVipRendition,
    val evidence: LitePrivilegeRenditionEvidence,
)

/**
 * Provider-specific selector used by the charged resolver. Unlike the provider-neutral projection,
 * this returns the exact row that authorized the selected rendition so duplicate quality/hash rows
 * can never be re-looked-up as a different grant or identity record.
 */
internal fun LitePrivilegeEvidence.selectLiteVipRenditionEvidence(
    requested: AudioQuality,
    intent: LiteVipQualityIntent,
    allowUnresolvedProviderAttempt: Boolean = false,
    permits: (LiteVipRendition) -> Boolean,
): LiteVipSelectedEvidence? {
    val descending = listOf(
        AudioQuality.HiRes,
        AudioQuality.SuperQuality,
        AudioQuality.HighQuality,
        AudioQuality.Standard,
    )
    val index = descending.indexOf(requested)
    if (index == -1) return null
    val qualities = if (intent == LiteVipQualityIntent.EXACT_MANUAL) listOf(requested) else descending.drop(index)
    for (quality in qualities) {
        val exactChildren = orderedRelateGoods.filter { it.quality == quality }
        val evidenceRows = if (exactChildren.isNotEmpty()) {
            exactChildren
        } else {
            listOfNotNull(top.takeIf { it.quality == quality })
        }
        for (evidence in evidenceRows) {
            val hash = normalizedRenditionHash(evidence.hash) ?: continue
            if (!hash.matches(Regex("[a-f0-9]{32}"))) continue
            val access = evidence.playbackAccess
            if (access == PlaybackAccess.Unresolved && !allowUnresolvedProviderAttempt) continue
            val rendition = LiteVipRendition(quality, hash, access)
            if (permits(rendition)) return LiteVipSelectedEvidence(rendition, evidence)
        }
    }
    return null
}

/**
 * Ordered, fail-closed selector: a child hash is paired only with that same child's access.
 * A missing exact child may fall back to independent top-resource evidence, never to a
 * synthetic hash or an unknown access classification. An entitlement is not a grant.
 */
internal fun KugouPrivilegeEvidence.selectLiteVipRendition(
    requested: AudioQuality,
    intent: LiteVipQualityIntent,
    permits: (LiteVipRendition) -> Boolean,
): LiteVipRenditionDecision {
    val descending = listOf(AudioQuality.HiRes, AudioQuality.SuperQuality, AudioQuality.HighQuality, AudioQuality.Standard)
    val index = descending.indexOf(requested)
    if (index == -1) return LiteVipRenditionDecision.NoProvenAuthorizedRendition
    val candidates = if (intent == LiteVipQualityIntent.EXACT_MANUAL) listOf(requested) else descending.drop(index)
    for (quality in candidates) {
        val exactChildren = qualityPlaybackAccesses.filter { it.quality == quality }
        val orderedEvidence: List<KugouQualityPlaybackAccessEvidence> = if (exactChildren.isNotEmpty()) {
            exactChildren
        } else {
            listOfNotNull(topRenditionEvidence?.takeIf { it.quality == quality })
        }
        for (evidence in orderedEvidence) {
            val hash = normalizedRenditionHash(evidence.hash) ?: continue
            if (!hash.matches(Regex("[a-f0-9]{32}"))) continue
            if (evidence.playbackAccess == PlaybackAccess.Unresolved) continue
            val candidate = LiteVipRendition(quality, hash, evidence.playbackAccess)
            if (permits(candidate)) return LiteVipRenditionDecision.Selected(candidate)
        }
    }
    return LiteVipRenditionDecision.NoProvenAuthorizedRendition
}
