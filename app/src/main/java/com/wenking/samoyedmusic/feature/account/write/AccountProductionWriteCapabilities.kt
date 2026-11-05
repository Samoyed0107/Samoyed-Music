package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistRouteRef

sealed interface AccountFavoriteWriteAction {
    data class Favorite(val song: AccountWriteSong) : AccountFavoriteWriteAction
    data class Unfavorite(val canonicalSong: RemoteCatalogRef) : AccountFavoriteWriteAction
    data object Unavailable : AccountFavoriteWriteAction
}

enum class AccountFavoriteMembership {
    Favorite,
    NotFavorite,
    Unknown,
}

fun accountFavoriteMembership(
    favoritesMembership: AccountPlaylistMembershipPresentationState?,
    canonicalSong: RemoteCatalogRef,
): AccountFavoriteMembership = when (favoritesMembership) {
    AccountPlaylistMembershipPresentationState.Empty -> AccountFavoriteMembership.NotFavorite
    is AccountPlaylistMembershipPresentationState.Content -> {
        val snapshot = favoritesMembership.snapshot
        if (!snapshot.hasCompleteMembershipTruth()) {
            AccountFavoriteMembership.Unknown
        } else {
            when (snapshot.items.count { it.canonicalSong == canonicalSong }) {
                0 -> AccountFavoriteMembership.NotFavorite
                1 -> AccountFavoriteMembership.Favorite
                else -> AccountFavoriteMembership.Unknown
            }
        }
    }
    AccountPlaylistMembershipPresentationState.Loading,
    AccountPlaylistMembershipPresentationState.NotLoaded,
    is AccountPlaylistMembershipPresentationState.Error,
    null,
    -> AccountFavoriteMembership.Unknown
}

/**
 * A not-yet-favorited verified Standard song may initiate READ-ONLY source
 * resolution even though its ADD tuple is not in the account library yet.
 * The actual favorite write still requires an exact complete tuple and a
 * fresh authoritative membership read.
 */
fun accountFavoriteSourcePreflightAllowed(
    song: Song,
    membership: AccountFavoriteMembership,
    authenticated: Boolean,
    writePending: Boolean,
): Boolean = authenticated && !writePending &&
    membership == AccountFavoriteMembership.NotFavorite &&
    accountPlaylistSourceEvidenceEligible(song)

sealed interface AccountRoutePlaylistWriteAction {
    data class DeleteOwned(val routeRef: AccountPlaylistRouteRef) : AccountRoutePlaylistWriteAction
    data class UnsaveSaved(val canonicalPlaylist: RemoteCatalogRef) : AccountRoutePlaylistWriteAction
    data object Unavailable : AccountRoutePlaylistWriteAction
}

sealed interface AccountRemotePlaylistWriteAction {
    data class Save(val canonicalPlaylist: RemoteCatalogRef) : AccountRemotePlaylistWriteAction
    data class Unsave(val canonicalPlaylist: RemoteCatalogRef) : AccountRemotePlaylistWriteAction
    data object Unavailable : AccountRemotePlaylistWriteAction
}

fun accountWriteSongEvidence(
    content: AccountLibraryPresentationState.Content,
    songId: String,
): AccountWriteSong? {
    val providerListIds = buildList {
        addAll(content.snapshot.playlists.map { it.providerListId })
        content.snapshot.favorites?.providerListId?.let(::add)
    }.distinct()
    val evidence = providerListIds.flatMap { providerListId ->
        val membership = content.membership(providerListId)
            as? AccountPlaylistMembershipPresentationState.Content
            ?: return@flatMap emptyList()
        membership.snapshot.presentations.mapNotNull { occurrence ->
            if (occurrence.membership.canonicalSong.canonicalId() != songId) return@mapNotNull null
            val song = occurrence.song ?: return@mapNotNull null
            val metadata = occurrence.providerWriteMetadata ?: return@mapNotNull null
            AccountWriteSong(
                canonicalSong = occurrence.membership.canonicalSong,
                providerHash = metadata.providerHash,
                name = song.title,
                timelenMs = metadata.timelenMs,
                sizeBytes = metadata.sizeBytes,
                providerBitrate = metadata.providerBitrate,
            )
        }
    }.distinct()
    return evidence.singleOrNull()
}

fun accountResolvedPlaybackWriteSongEvidence(
    song: Song?,
    metadata: RemoteFavoriteWriteMetadata?,
): AccountWriteSong? {
    val currentSong = song ?: return null
    val canonicalSong = RemoteCatalogRef.parseCanonicalId(currentSong.id)
        ?.takeIf { ref ->
            ref.provider == RemoteCatalogProvider.Kugou &&
                ref.entityKind == RemoteCatalogEntityKind.Song
        }
        ?: return null
    val resolved = metadata ?: return null
    val name = currentSong.title.takeIf(String::isNotBlank) ?: return null
    return AccountWriteSong(
        canonicalSong = canonicalSong,
        providerHash = resolved.providerHash,
        name = name,
        timelenMs = resolved.timelenMs,
        sizeBytes = resolved.sizeBytes,
        providerBitrate = resolved.providerBitrate,
    )
}

/**
 * Prefer the current resolved playback source's exact write tuple over older
 * membership metadata. If current playback applies but its tuple is missing,
 * fail closed instead of silently choosing a stale or guessed hash.
 */
fun accountPlaylistAddWriteSongEvidence(
    content: AccountLibraryPresentationState.Content,
    requestedSong: Song,
    currentPlaybackSong: Song?,
    currentPlaybackHasAuthority: Boolean,
    currentPlaybackMetadata: RemoteFavoriteWriteMetadata?,
): AccountWriteSong? {
    val currentlyApplicable = currentPlaybackHasAuthority &&
        currentPlaybackSong?.id == requestedSong.id
    return if (currentlyApplicable) {
        accountResolvedPlaybackWriteSongEvidence(currentPlaybackSong, currentPlaybackMetadata)
    } else {
        accountWriteSongEvidence(content, requestedSong.id)
    }
}

private sealed interface AccountFavoriteAddPlaybackAuthority {
    data object NoApplicableCurrentPlaybackAuthority : AccountFavoriteAddPlaybackAuthority
    data object CurrentPlaybackWriteTupleUnavailable : AccountFavoriteAddPlaybackAuthority
    data class CurrentPlaybackWriteTupleAvailable(
        val song: AccountWriteSong,
    ) : AccountFavoriteAddPlaybackAuthority
}

fun accountFavoriteWriteAction(
    authenticated: Boolean,
    writePending: Boolean,
    favoritesMembership: AccountPlaylistMembershipPresentationState?,
    canonicalSong: RemoteCatalogRef,
    writeSongEvidence: AccountWriteSong?,
): AccountFavoriteWriteAction = accountFavoriteWriteAction(
    authenticated = authenticated,
    writePending = writePending,
    favoritesMembership = favoritesMembership,
    canonicalSong = canonicalSong,
    writeSongEvidence = writeSongEvidence,
    currentPlaybackAuthority = AccountFavoriteAddPlaybackAuthority.NoApplicableCurrentPlaybackAuthority,
)

/**
 * Six-argument form is intentionally reserved for an applicable current playback source.
 *
 * A null [currentPlaybackWriteSongEvidence] means that the current source authority exists for
 * [canonicalSong], but its Favorite ADD tuple is unavailable. It must therefore fence stale
 * membership/queue ADD fallback. Call the five-argument overload when no applicable current
 * playback authority exists.
 */
fun accountFavoriteWriteAction(
    authenticated: Boolean,
    writePending: Boolean,
    favoritesMembership: AccountPlaylistMembershipPresentationState?,
    canonicalSong: RemoteCatalogRef,
    writeSongEvidence: AccountWriteSong?,
    currentPlaybackWriteSongEvidence: AccountWriteSong?,
): AccountFavoriteWriteAction = accountFavoriteWriteAction(
    authenticated = authenticated,
    writePending = writePending,
    favoritesMembership = favoritesMembership,
    canonicalSong = canonicalSong,
    writeSongEvidence = writeSongEvidence,
    currentPlaybackAuthority = currentPlaybackWriteSongEvidence
        ?.takeIf { it.canonicalSong == canonicalSong }
        ?.let(AccountFavoriteAddPlaybackAuthority::CurrentPlaybackWriteTupleAvailable)
        ?: if (currentPlaybackWriteSongEvidence == null) {
            AccountFavoriteAddPlaybackAuthority.CurrentPlaybackWriteTupleUnavailable
        } else {
            AccountFavoriteAddPlaybackAuthority.NoApplicableCurrentPlaybackAuthority
        },
)

private fun accountFavoriteWriteAction(
    authenticated: Boolean,
    writePending: Boolean,
    favoritesMembership: AccountPlaylistMembershipPresentationState?,
    canonicalSong: RemoteCatalogRef,
    writeSongEvidence: AccountWriteSong?,
    currentPlaybackAuthority: AccountFavoriteAddPlaybackAuthority,
): AccountFavoriteWriteAction {
    if (!authenticated || writePending) return AccountFavoriteWriteAction.Unavailable
    return when (favoritesMembership) {
        AccountPlaylistMembershipPresentationState.Empty ->
            favoriteAddAction(canonicalSong, writeSongEvidence, currentPlaybackAuthority)
        is AccountPlaylistMembershipPresentationState.Content -> {
            val snapshot = favoritesMembership.snapshot
            if (!snapshot.hasCompleteMembershipTruth()) return AccountFavoriteWriteAction.Unavailable
            val matches = snapshot.items.filter { it.canonicalSong == canonicalSong }
            when (matches.size) {
                0 -> favoriteAddAction(canonicalSong, writeSongEvidence, currentPlaybackAuthority)
                1 -> AccountFavoriteWriteAction.Unfavorite(canonicalSong)
                else -> AccountFavoriteWriteAction.Unavailable
            }
        }
        AccountPlaylistMembershipPresentationState.Loading,
        AccountPlaylistMembershipPresentationState.NotLoaded,
        is AccountPlaylistMembershipPresentationState.Error,
        null,
        -> AccountFavoriteWriteAction.Unavailable
    }
}

private fun favoriteAddAction(
    canonicalSong: RemoteCatalogRef,
    writeSongEvidence: AccountWriteSong?,
    currentPlaybackAuthority: AccountFavoriteAddPlaybackAuthority,
): AccountFavoriteWriteAction {
    val addEvidence = when (currentPlaybackAuthority) {
        AccountFavoriteAddPlaybackAuthority.NoApplicableCurrentPlaybackAuthority ->
            writeSongEvidence?.takeIf { it.canonicalSong == canonicalSong }
        AccountFavoriteAddPlaybackAuthority.CurrentPlaybackWriteTupleUnavailable ->
            null
        is AccountFavoriteAddPlaybackAuthority.CurrentPlaybackWriteTupleAvailable ->
            currentPlaybackAuthority.song.takeIf { it.canonicalSong == canonicalSong }
    }
    return addEvidence?.let(AccountFavoriteWriteAction::Favorite)
        ?: AccountFavoriteWriteAction.Unavailable
}

fun accountOwnedAddTargets(
    content: AccountLibraryPresentationState.Content,
    authenticated: Boolean,
    writePending: Boolean,
): List<AccountPlaylistPresentation> =
    if (authenticated && !writePending) content.owned else emptyList()

fun accountRoutePlaylistWriteAction(
    presentation: AccountPlaylistPresentation,
    authenticated: Boolean,
    writePending: Boolean,
): AccountRoutePlaylistWriteAction {
    if (!authenticated || writePending) return AccountRoutePlaylistWriteAction.Unavailable
    return when (presentation.membership.relationship) {
        AccountPlaylistRelationship.Owned ->
            AccountRoutePlaylistWriteAction.DeleteOwned(presentation.routeRef)
        AccountPlaylistRelationship.Saved -> presentation.membership.canonicalPlaylist
            ?.let(AccountRoutePlaylistWriteAction::UnsaveSaved)
            ?: AccountRoutePlaylistWriteAction.Unavailable
        AccountPlaylistRelationship.Unknown -> AccountRoutePlaylistWriteAction.Unavailable
    }
}

fun accountRemotePlaylistWriteAction(
    presentation: AccountLibraryPresentationState,
    canonicalPlaylist: RemoteCatalogRef,
    authenticated: Boolean,
    writePending: Boolean,
): AccountRemotePlaylistWriteAction {
    if (!authenticated || writePending) return AccountRemotePlaylistWriteAction.Unavailable
    return when (presentation) {
        AccountLibraryPresentationState.Empty -> AccountRemotePlaylistWriteAction.Save(canonicalPlaylist)
        is AccountLibraryPresentationState.Content -> {
            val matchingSaved = presentation.saved.filter { it.membership.matchesSavedPlaylistSource(canonicalPlaylist) }
            val matchingUnknown = presentation.unknown.filter { it.membership.canonicalPlaylist == canonicalPlaylist }
            if (matchingUnknown.isNotEmpty()) return AccountRemotePlaylistWriteAction.Unavailable
            when (matchingSaved.size) {
                0 -> AccountRemotePlaylistWriteAction.Save(canonicalPlaylist)
                1 -> AccountRemotePlaylistWriteAction.Unsave(canonicalPlaylist)
                else -> AccountRemotePlaylistWriteAction.Unavailable
            }
        }
        AccountLibraryPresentationState.Idle,
        AccountLibraryPresentationState.Loading,
        is AccountLibraryPresentationState.Error,
        AccountLibraryPresentationState.InvalidSnapshot,
        -> AccountRemotePlaylistWriteAction.Unavailable
    }
}

private fun AccountPlaylistTrackSnapshot.hasCompleteMembershipTruth(): Boolean =
    providerTotalCount == rawRowCount &&
        unresolvedRowCount == 0 &&
        items.size == rawRowCount &&
        presentations.size == rawRowCount
