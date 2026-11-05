package com.wenking.samoyedmusic.feature.account.library

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistTrackPresentation

enum class AccountPlaylistRelationship {
    Owned,
    Saved,
    Unknown,
}

enum class AccountPlaylistSystemKind {
    Regular,
    DefaultCollection,
    Favorites,
}

enum class AccountSavedResourceKind {
    Playlist,
    Album,
    Unknown,
}

data class AccountPlaylistCreatorIdentity(
    val providerUserId: String?,
    val displayName: String?,
    val providerListId: String?,
    val providerGid: String?,
)

data class AccountPlaylistMembership(
    val providerListId: String,
    val canonicalPlaylist: RemoteCatalogRef?,
    val relationship: AccountPlaylistRelationship,
    val providerType: Int?,
    val providerListVersion: Int?,
    val title: String,
    val description: String?,
    val artworkUrl: String?,
    val creator: AccountPlaylistCreatorIdentity?,
    val providerPrivateFlag: Int?,
    val providerPublishFlag: Int?,
    val trackCount: Int?,
    val providerSort: Long?,
    val createdAt: Long?,
    val updatedAt: Long?,
    val systemKind: AccountPlaylistSystemKind,
    val providerDefaultFlag: Int?,
    val tags: List<String>,
    val providerSource: Int? = null,
    val savedResourceKind: AccountSavedResourceKind = AccountSavedResourceKind.Unknown,
) {
    init {
        require(providerListId.isNotBlank())
        require(title.isNotBlank())
        require(trackCount == null || trackCount >= 0)
    }
}

data class AccountLibrarySnapshot(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val totalVersion: Long,
    val playlists: List<AccountPlaylistMembership>,
    val favorites: AccountPlaylistMembership?,
) {
    init {
        require(totalVersion >= 0L)
        require(favorites == null || favorites.systemKind == AccountPlaylistSystemKind.Favorites)
    }
}

data class AccountPlaylistTrackMembership(
    val canonicalSong: RemoteCatalogRef,
    val providerFileId: String?,
    val providerFsort: Double?,
    val collectTime: Long?,
    val providerPosition: Int,
) {
    init {
        require(providerPosition >= 0)
        require(providerFsort == null || providerFsort.isFinite())
    }
}

data class AccountPlaylistTrackProviderWriteMetadata(
    val providerHash: String,
    val timelenMs: Long,
    val sizeBytes: Long,
    val providerBitrate: Int,
) {
    init {
        require(providerHash.isNotBlank())
        require(timelenMs >= 0L)
        require(sizeBytes >= 0L)
        require(providerBitrate >= 0)
    }
}

data class AccountPlaylistTrackSnapshot(
    val providerListId: String,
    val providerTotalCount: Int,
    val rawRowCount: Int,
    val unresolvedRowCount: Int,
    val items: List<AccountPlaylistTrackMembership>,
    val listName: String? = null,
    val presentations: List<AccountPlaylistTrackPresentation> = items.map { membership ->
        AccountPlaylistTrackPresentation(membership, null)
    },
    /** Exact version returned by the membership read; required by Lite V4 song mutation. */
    val providerListVersion: Int? = null,
) {
    init {
        require(providerListId.isNotBlank())
        require(providerListVersion == null || providerListVersion >= 0)
        require(providerTotalCount >= 0)
        require(rawRowCount >= 0)
        require(unresolvedRowCount >= 0)
        require(unresolvedRowCount <= rawRowCount)
        require(presentations.size == items.size)
        require(presentations.map { it.membership } == items)
    }
}

sealed interface AccountReadFailure {
    data object Transport : AccountReadFailure
    data object RateLimited : AccountReadFailure
    data object InvalidResponse : AccountReadFailure
    data class ProviderFailure(val code: Int?, val message: String?) : AccountReadFailure
    data object SessionExpired : AccountReadFailure
    data class RiskVerificationRequired(val eventId: String) : AccountReadFailure
    data object StaleSession : AccountReadFailure
}

sealed interface AccountReadResult<out T> {
    data class Success<T>(val value: T) : AccountReadResult<T>
    data class Failure(val failure: AccountReadFailure) : AccountReadResult<Nothing>
}
