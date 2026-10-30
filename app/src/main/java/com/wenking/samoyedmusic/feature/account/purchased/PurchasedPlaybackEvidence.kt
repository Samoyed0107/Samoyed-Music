package com.wenking.samoyedmusic.feature.account.purchased

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime

/**
 * Exact, provider-backed item/rendition facts established by the playback owner before Purchased
 * authority is consulted. This is capability evidence, not VIP entitlement and not a source URL.
 */
internal data class PurchasedPlaybackProbe(
    val albumAudioId: Long,
    val albumId: Long?,
    val baseHash: String,
    val renditionQuality: AudioQuality,
    val renditionHash: String,
) {
    init {
        require(albumAudioId > 0L)
        require(albumId == null || albumId > 0L)
        require(renditionQuality.isProviderRequestable)
        require(PLAYBACK_HASH.matches(baseHash))
        require(PLAYBACK_HASH.matches(renditionHash))
    }

    fun trackIdentity(): PurchasedTrackIdentity = PurchasedTrackIdentity(
        providerCatalogRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            albumAudioId.toString(),
        ),
        baseHash = baseHash.lowercase(),
        renditionHashes = mapOf(renditionQuality to renditionHash.lowercase()),
        albumAudioId = albumAudioId,
        albumId = albumId,
    )
}

internal sealed interface PurchasedPlaybackEvidenceResult {
    data class Current(val evidence: PurchasedContentEvidence) : PurchasedPlaybackEvidenceResult
    data object NotPurchased : PurchasedPlaybackEvidenceResult
    data object Stale : PurchasedPlaybackEvidenceResult
    data class Unavailable(val failure: PurchasedReadFailure) : PurchasedPlaybackEvidenceResult
    data object InvalidIdentity : PurchasedPlaybackEvidenceResult
}

internal fun interface PurchasedPlaybackEvidenceSource {
    suspend fun lookup(
        context: AuthenticatedRequestContext,
        probe: PurchasedPlaybackProbe,
    ): PurchasedPlaybackEvidenceResult
}

/**
 * Session-scoped production adapter over the existing Purchased provider read.
 *
 * Only complete, valid catalog snapshots are cached. The cache is authority-partitioned by
 * account + session generation + backend namespace through [PurchasedAuthority].
 */
internal class KugouPurchasedPlaybackEvidenceSource(
    private val runtime: ProductionAuthRuntime,
    private val repository: KugouPurchasedReadRepository = KugouPurchasedReadRepository(),
) : PurchasedPlaybackEvidenceSource {
    @Volatile
    private var cachedSnapshot: PurchasedCatalogSnapshot? = null

    override suspend fun lookup(
        context: AuthenticatedRequestContext,
        probe: PurchasedPlaybackProbe,
    ): PurchasedPlaybackEvidenceResult {
        if (context.sessionNamespace != runtime.sessionNamespace || !runtime.isCurrent(context)) {
            discardCache()
            return PurchasedPlaybackEvidenceResult.Stale
        }

        val authority = PurchasedAuthority.from(context)
        cachedSnapshot?.takeUnless { it.matches(authority) }?.let { discardCache() }
        val snapshot = cachedSnapshot
            ?.takeIf { it.matches(authority) }
            ?: when (val result = repository.readCatalog(context)) {
                is PurchasedReadResult.Failure -> {
                    if (!runtime.isCurrent(context)) return PurchasedPlaybackEvidenceResult.Stale
                    return when (result.failure) {
                        PurchasedReadFailure.StaleSession -> PurchasedPlaybackEvidenceResult.Stale
                        PurchasedReadFailure.InvalidIdentity -> PurchasedPlaybackEvidenceResult.InvalidIdentity
                        else -> PurchasedPlaybackEvidenceResult.Unavailable(result.failure)
                    }
                }
                is PurchasedReadResult.Success -> {
                    if (!runtime.isCurrent(context) || !result.value.matches(authority)) {
                        return PurchasedPlaybackEvidenceResult.Stale
                    }
                    synchronized(this) {
                        if (runtime.isCurrent(context)) cachedSnapshot = result.value
                    }
                    result.value
                }
            }

        if (!runtime.isCurrent(context) || !snapshot.matches(authority)) {
            return PurchasedPlaybackEvidenceResult.Stale
        }

        return when (val evidence = snapshot.evidenceFor(probe.trackIdentity())) {
            is PurchasedEvidenceState.CurrentPurchased -> {
                if (evidence.evidence.authority() == authority) {
                    PurchasedPlaybackEvidenceResult.Current(evidence.evidence)
                } else {
                    PurchasedPlaybackEvidenceResult.Stale
                }
            }
            PurchasedEvidenceState.NotPurchased -> PurchasedPlaybackEvidenceResult.NotPurchased
            PurchasedEvidenceState.InvalidIdentity -> PurchasedPlaybackEvidenceResult.InvalidIdentity
            PurchasedEvidenceState.Stale -> PurchasedPlaybackEvidenceResult.Stale
            PurchasedEvidenceState.Unknown ->
                PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.InvalidResponse)
            is PurchasedEvidenceState.Unavailable ->
                PurchasedPlaybackEvidenceResult.Unavailable(evidence.reason ?: PurchasedReadFailure.InvalidResponse)
        }
    }

    private fun discardCache() {
        synchronized(this) { cachedSnapshot = null }
    }

    private fun PurchasedCatalogSnapshot.matches(authority: PurchasedAuthority): Boolean =
        accountIdentity == authority.accountIdentity &&
            sessionGeneration == authority.sessionGeneration &&
            backendNamespace == authority.sessionNamespace

}

private val PLAYBACK_HASH = Regex("[0-9a-fA-F]{32}")
