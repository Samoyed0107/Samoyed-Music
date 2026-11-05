package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure

data class AccountWriteSong(
    val canonicalSong: RemoteCatalogRef,
    val providerHash: String,
    val name: String,
    val timelenMs: Long?,
    val sizeBytes: Long?,
    val providerBitrate: Int?,
    val provenance: AccountWriteSongProvenance? = null,
    /** Provider album identity used by Lite V4 add_song when available; "0" is the wire fallback. */
    val providerAlbumId: String? = null,
) {
    init {
        require(canonicalSong.provider == RemoteCatalogProvider.Kugou)
        require(canonicalSong.entityKind == RemoteCatalogEntityKind.Song)
        require(providerHash.isNotBlank())
        require(name.isNotBlank())
        require(timelenMs == null || timelenMs >= 0L)
        require(sizeBytes == null || sizeBytes >= 0L)
        require(providerAlbumId == null || providerAlbumId.toLongOrNull()?.let { it >= 0L } == true)
    }
}

data class AccountWriteSongProvenance(
    val globalCollectionId: String? = null,
    val source: String? = null,
) {
    init {
        require(globalCollectionId == null || globalCollectionId.isNotBlank())
        require(source == null || source.isNotBlank())
    }
}

data class LitePlaylistSourceIdentity(
    val creatorUserId: String,
    val sourceListId: String,
    val sourceGlobalId: String? = null,
) {
    init {
        require(creatorUserId.toLongOrNull()?.let { it > 0L } == true)
        require(sourceListId.toLongOrNull()?.let { it > 0L } == true)
        require(sourceGlobalId == null || sourceGlobalId.isNotBlank())
    }
}

data class CreatePlaylistCommand(
    val name: String,
    /** Raw accepted provider privacy semantic. PRE established only the bounded 0|1 domain. */
    val providerPrivateFlag: Int,
) {
    init {
        require(name.isNotBlank())
        require(providerPrivateFlag in 0..1)
    }
}

/** Explicit Album V5 attempt requiring independent source=2 Root evidence. */
data class CollectAlbumCommand(
    val canonicalAlbum: RemoteCatalogRef,
    val albumName: String,
    val artistProviderId: Long,
    val proofSourceAlbumId: String,
    val proofMembershipListId: String,
    val proofRootVersion: Long,
) {
    init {
        require(canonicalAlbum.provider == RemoteCatalogProvider.Kugou)
        require(canonicalAlbum.entityKind == RemoteCatalogEntityKind.Album)
        require(canonicalAlbum.nativeId.toLongOrNull()?.let { it > 0L } == true)
        require(albumName.isNotBlank())
        require(artistProviderId > 0)
        require(proofSourceAlbumId.toLongOrNull()?.let { it > 0L } == true)
        require(proofMembershipListId.toLongOrNull()?.let { it > 0L } == true)
        require(proofRootVersion >= 0L)
    }
}

data class RenameOwnedPlaylistCommand(
    val providerListId: String,
    val newName: String,
) {
    init {
        require(providerListId.isNotBlank())
        require(newName.isNotBlank())
    }
}

data class SavePlaylistCommand(
    val canonicalPlaylist: RemoteCatalogRef,
    val name: String,
    /** Raw accepted provider privacy semantic. PRE established only the bounded 0|1 domain. */
    val providerPrivateFlag: Int,
    /** Present only for Lite public-playlist source identity reconciliation. */
    val liteSourceIdentity: LitePlaylistSourceIdentity? = null,
) {
    init {
        require(canonicalPlaylist.provider == RemoteCatalogProvider.Kugou)
        require(canonicalPlaylist.entityKind == RemoteCatalogEntityKind.Playlist)
        require(name.isNotBlank())
        require(providerPrivateFlag in 0..1)
    }
}

sealed interface AccountWriteFailure {
    data class ReadFailure(val failure: AccountReadFailure) : AccountWriteFailure
    data object InvalidResponse : AccountWriteFailure
    data object GenericProviderFailure : AccountWriteFailure
    data object TransportNotConfirmed : AccountWriteFailure
    data object StaleSession : AccountWriteFailure
    data object FavoritesUnavailable : AccountWriteFailure
    data object TargetNotOwned : AccountWriteFailure
    data object TargetMissing : AccountWriteFailure
    data object MissingMembershipFileId : AccountWriteFailure
    data object InvalidAuthoritativeState : AccountWriteFailure
}

sealed interface AccountWriteOutcome {
    data object NoOpAlreadySatisfied : AccountWriteOutcome

    data class Succeeded(
        val providerListId: String? = null,
    ) : AccountWriteOutcome {
        init {
            require(providerListId == null || providerListId.isNotBlank())
        }
    }

    data class Partial(
        val satisfied: Set<RemoteCatalogRef>,
        val unsatisfied: Set<RemoteCatalogRef>,
    ) : AccountWriteOutcome {
        init {
            require(satisfied.isNotEmpty())
            require(unsatisfied.isNotEmpty())
            require(satisfied.intersect(unsatisfied).isEmpty())
        }
    }

    data class Failed(val failure: AccountWriteFailure) : AccountWriteOutcome
    data object Ambiguous : AccountWriteOutcome
    data object AmbiguousCreateOutcome : AccountWriteOutcome
}

data class AccountWriteTargetResult(
    val providerListId: String,
    val outcome: AccountWriteOutcome,
) {
    init {
        require(providerListId.isNotBlank())
    }
}

data class AccountWriteMultiTargetResult(
    val targets: List<AccountWriteTargetResult>,
) {
    init {
        require(targets.map { it.providerListId }.distinct().size == targets.size)
    }
}
