package com.wenking.samoyedmusic.feature.account.purchased

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

private val PURCHASED_FILE_HASH = Regex("[0-9a-fA-F]{32}")

data class PurchasedAuthority(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val sessionNamespace: KugouSessionNamespace,
) {
    init {
        require(sessionGeneration.namespace == sessionNamespace) {
            "Purchased authority generation/namespace mismatch."
        }
    }

    fun matches(context: AuthenticatedRequestContext): Boolean =
        accountIdentity == context.accountIdentity &&
            sessionGeneration == context.sessionGeneration &&
            sessionNamespace == context.sessionNamespace

    companion object {
        fun from(context: AuthenticatedRequestContext): PurchasedAuthority =
            PurchasedAuthority(context.accountIdentity, context.sessionGeneration, context.sessionNamespace)
    }
}

sealed interface PurchasedPurchaseScope {
    data object Single : PurchasedPurchaseScope

    data class AlbumChild(val purchasedAlbum: RemoteCatalogRef) : PurchasedPurchaseScope {
        init {
            require(purchasedAlbum.provider == RemoteCatalogProvider.Kugou)
            require(purchasedAlbum.entityKind == RemoteCatalogEntityKind.Album)
        }
    }
}

data class PurchasedTrackIdentity(
    val providerCatalogRef: RemoteCatalogRef,
    val baseHash: String,
    val renditionHashes: Map<AudioQuality, String>,
    val albumAudioId: Long,
    val albumId: Long?,
) {
    init {
        require(providerCatalogRef.provider == RemoteCatalogProvider.Kugou)
        require(providerCatalogRef.entityKind == RemoteCatalogEntityKind.Song)
        require(providerCatalogRef.nativeId == albumAudioId.toString())
        require(albumAudioId > 0L)
        require(albumId == null || albumId > 0L)
        require(PURCHASED_FILE_HASH.matches(baseHash))
        require(renditionHashes.isNotEmpty())
        renditionHashes.forEach { (quality, hash) ->
            require(quality != AudioQuality.Unknown)
            require(PURCHASED_FILE_HASH.matches(hash))
        }
    }

    fun normalized(): PurchasedTrackIdentity = copy(
        baseHash = baseHash.lowercase(),
        renditionHashes = renditionHashes.mapValues { (_, hash) -> hash.lowercase() },
    )

    fun hasKnownIdentityConflict(other: PurchasedTrackIdentity): Boolean {
        if (providerCatalogRef != other.providerCatalogRef) return false
        if (albumAudioId != other.albumAudioId) return true
        if (albumId != null && other.albumId != null && albumId != other.albumId) return true
        if (baseHash.lowercase() != other.baseHash.lowercase()) return true
        renditionHashes.keys.intersect(other.renditionHashes.keys).forEach { quality ->
            if (renditionHashes.getValue(quality).lowercase() != other.renditionHashes.getValue(quality).lowercase()) {
                return true
            }
        }
        return false
    }
}

data class PurchasedAlbumIdentity(
    val providerCatalogRef: RemoteCatalogRef,
    val albumId: Long,
) {
    init {
        require(providerCatalogRef.provider == RemoteCatalogProvider.Kugou)
        require(providerCatalogRef.entityKind == RemoteCatalogEntityKind.Album)
        require(providerCatalogRef.nativeId == albumId.toString())
        require(albumId > 0L)
    }
}

data class PurchasedContentEvidence(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val backendNamespace: KugouSessionNamespace,
    val trackIdentity: PurchasedTrackIdentity,
    val purchaseScope: PurchasedPurchaseScope,
) {
    init {
        require(sessionGeneration.namespace == backendNamespace)
        if (purchaseScope is PurchasedPurchaseScope.AlbumChild) {
            val scopedAlbumId = purchaseScope.purchasedAlbum.nativeId.toLongOrNull()
            require(scopedAlbumId != null && scopedAlbumId > 0L)
            require(trackIdentity.albumId == scopedAlbumId)
        }
    }

    fun authority(): PurchasedAuthority = PurchasedAuthority(accountIdentity, sessionGeneration, backendNamespace)

    fun samePurchaseAuthorityAs(other: PurchasedContentEvidence): Boolean =
        authority() == other.authority() &&
            trackIdentity.normalized() == other.trackIdentity.normalized() &&
            purchaseScope == other.purchaseScope
}

data class PurchasedSongRecord(
    val providerGoodsId: String,
    val evidence: PurchasedContentEvidence,
    val title: String?,
    val artist: String?,
    val albumName: String?,
    val artworkUri: String?,
    /** Explicit Provider quality tiers only; identity fallbacks are not presentation evidence. */
    val reportedQualities: Set<AudioQuality> = emptySet(),
) {
    init {
        require(providerGoodsId.isNotBlank())
        require(AudioQuality.Unknown !in reportedQualities)
        require(reportedQualities.all(evidence.trackIdentity.renditionHashes::containsKey))
    }
}

data class PurchasedAlbumRecord(
    val providerGoodsId: String,
    val identity: PurchasedAlbumIdentity,
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val backendNamespace: KugouSessionNamespace,
    val title: String?,
    val artist: String?,
    val artworkUri: String?,
) {
    init {
        require(providerGoodsId.isNotBlank())
        require(sessionGeneration.namespace == backendNamespace)
    }

    fun authority(): PurchasedAuthority = PurchasedAuthority(accountIdentity, sessionGeneration, backendNamespace)
}

data class PurchasedCatalogSnapshot(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val backendNamespace: KugouSessionNamespace,
    val songs: List<PurchasedSongRecord>,
    val albums: List<PurchasedAlbumRecord>,
) {
    init {
        val authority = PurchasedAuthority(accountIdentity, sessionGeneration, backendNamespace)
        require(songs.all { it.evidence.authority() == authority })
        require(albums.all { it.authority() == authority })
    }

    fun evidenceFor(candidate: PurchasedTrackIdentity): PurchasedEvidenceState {
        val normalized = candidate.normalized()
        val sameCatalog = songs.filter { it.evidence.trackIdentity.providerCatalogRef == normalized.providerCatalogRef }
        if (sameCatalog.any { it.evidence.trackIdentity.hasKnownIdentityConflict(normalized) }) {
            return PurchasedEvidenceState.InvalidIdentity
        }
        val exact = sameCatalog.firstOrNull {
            val stored = it.evidence.trackIdentity.normalized()
            stored.albumAudioId == normalized.albumAudioId &&
                (stored.albumId == null || normalized.albumId == null || stored.albumId == normalized.albumId) &&
                stored.baseHash == normalized.baseHash
        }
        return if (exact != null) PurchasedEvidenceState.CurrentPurchased(exact.evidence)
        else PurchasedEvidenceState.NotPurchased
    }
}

sealed interface PurchasedEvidenceState {
    data object Unknown : PurchasedEvidenceState
    data class CurrentPurchased(val evidence: PurchasedContentEvidence) : PurchasedEvidenceState
    data object NotPurchased : PurchasedEvidenceState
    data object Stale : PurchasedEvidenceState
    data class Unavailable(val reason: PurchasedReadFailure? = null) : PurchasedEvidenceState
    data object InvalidIdentity : PurchasedEvidenceState
}

sealed interface PurchasedReadFailure {
    data object Transport : PurchasedReadFailure
    data object RateLimited : PurchasedReadFailure
    data object InvalidResponse : PurchasedReadFailure
    data object InvalidIdentity : PurchasedReadFailure
    data object AuthRequired : PurchasedReadFailure
    data object StaleSession : PurchasedReadFailure
    data class ProviderFailure(val code: Int?, val message: String?) : PurchasedReadFailure
}

sealed interface PurchasedReadResult<out T> {
    data class Success<T>(val value: T) : PurchasedReadResult<T>
    data class Failure(val failure: PurchasedReadFailure) : PurchasedReadResult<Nothing>
}

sealed interface PurchasedReadState {
    data object Unknown : PurchasedReadState
    data class Loading(val authority: PurchasedAuthority) : PurchasedReadState
    data class Current(val snapshot: PurchasedCatalogSnapshot) : PurchasedReadState
    data object Stale : PurchasedReadState
    data class Unavailable(val failure: PurchasedReadFailure) : PurchasedReadState
    data object InvalidIdentity : PurchasedReadState
}
