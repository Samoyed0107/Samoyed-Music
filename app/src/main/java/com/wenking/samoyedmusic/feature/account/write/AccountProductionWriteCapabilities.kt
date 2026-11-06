package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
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
    /** Visual-only desired state, not an acknowledged or persisted relationship. */
    PendingFavorite,
    PendingUnfavorite,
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
    data class UnsaveSaved(
        val canonicalPlaylist: RemoteCatalogRef?,
        val liteSourceIdentity: LitePlaylistSourceIdentity?,
    ) : AccountRoutePlaylistWriteAction
    data object Unavailable : AccountRoutePlaylistWriteAction
}

sealed interface AccountRemotePlaylistWriteAction {
    data class Save(val canonicalPlaylist: RemoteCatalogRef) : AccountRemotePlaylistWriteAction
    data class Unsave(val canonicalPlaylist: RemoteCatalogRef) : AccountRemotePlaylistWriteAction
    data object Unavailable : AccountRemotePlaylistWriteAction
}

sealed interface AccountLiteRemotePlaylistWriteAction {
    data class Save(
        val canonicalPlaylist: RemoteCatalogRef,
        val source: LitePlaylistSourceIdentity,
    ) : AccountLiteRemotePlaylistWriteAction

    data class Unsave(
        val canonicalPlaylist: RemoteCatalogRef,
        val source: LitePlaylistSourceIdentity,
    ) : AccountLiteRemotePlaylistWriteAction

    data object Unavailable : AccountLiteRemotePlaylistWriteAction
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
                providerAlbumId = song.providerAlbumId,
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
        providerAlbumId = currentSong.providerAlbumId,
    )
}

fun accountLiteWriteSongEvidence(song: Song): AccountWriteSong? {
    val canonical = RemoteCatalogRef.parseCanonicalId(song.id)
        ?.takeIf { ref ->
            ref.provider == RemoteCatalogProvider.Kugou &&
                ref.entityKind == RemoteCatalogEntityKind.Song &&
                ref.nativeId.toLongOrNull()?.let { it > 0L } == true
        }
        ?: return null
    val hash = song.hash?.trim()
        ?.takeIf { it.matches(Regex("(?i)[0-9a-f]{32}")) }
        ?.lowercase()
        ?: return null
    val name = song.title.takeIf(String::isNotBlank) ?: return null
    return AccountWriteSong(
        canonicalSong = canonical,
        providerHash = hash,
        name = name,
        timelenMs = song.durationMs?.takeIf { it >= 0L } ?: 0L,
        sizeBytes = 0L,
        providerBitrate = 0,
        providerAlbumId = song.providerAlbumId,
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
        AccountPlaylistRelationship.Saved -> {
            val canonical = presentation.membership.canonicalPlaylist
            val liteSource = accountLiteSavedSourceIdentity(presentation.membership)
            if (canonical != null || liteSource != null) {
                AccountRoutePlaylistWriteAction.UnsaveSaved(canonical, liteSource)
            } else {
                AccountRoutePlaylistWriteAction.Unavailable
            }
        }
        AccountPlaylistRelationship.Unknown -> AccountRoutePlaylistWriteAction.Unavailable
    }
}

internal fun accountLiteSavedSourceIdentity(
    membership: AccountPlaylistMembership,
): LitePlaylistSourceIdentity? {
    if (membership.relationship != AccountPlaylistRelationship.Saved ||
        membership.providerType != 1 || membership.providerSource != 1 ||
        membership.savedResourceKind != AccountSavedResourceKind.Playlist
    ) return null
    val creator = membership.creator ?: return null
    val userId = creator.providerUserId?.toLongOrNull()?.takeIf { it > 0L }?.toString() ?: return null
    val sourceListId = creator.providerListId?.toLongOrNull()?.takeIf { it > 0L }?.toString() ?: return null
    val gid = creator.providerGid?.takeIf(String::isNotBlank)
    if (gid != null) {
        val parts = gid.split('_')
        if (parts.size != 5 || parts[0] != "collection") return null
        val gidUserId = parts[2].toLongOrNull()?.takeIf { it > 0L }?.toString() ?: return null
        val gidListId = parts[3].toLongOrNull()?.takeIf { it > 0L }?.toString() ?: return null
        if (gidUserId != userId || gidListId != sourceListId) return null
    }
    return LitePlaylistSourceIdentity(userId, sourceListId, gid)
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

fun accountLiteRemotePlaylistWriteAction(
    presentation: AccountLibraryPresentationState,
    canonicalPlaylist: RemoteCatalogRef,
    source: LitePlaylistSourceIdentity?,
    authenticated: Boolean,
    writePending: Boolean,
): AccountLiteRemotePlaylistWriteAction {
    val identity = source ?: return AccountLiteRemotePlaylistWriteAction.Unavailable
    if (!authenticated || writePending) return AccountLiteRemotePlaylistWriteAction.Unavailable
    val save = AccountLiteRemotePlaylistWriteAction.Save(canonicalPlaylist, identity)
    return when (presentation) {
        AccountLibraryPresentationState.Empty -> save
        is AccountLibraryPresentationState.Content -> {
            val exact = presentation.saved.filter { row ->
                val membership = row.membership
                membership.relationship == AccountPlaylistRelationship.Saved &&
                    membership.providerType == 1 &&
                    membership.providerSource == 1 &&
                    membership.savedResourceKind == AccountSavedResourceKind.Playlist &&
                    membership.creator?.providerUserId == identity.creatorUserId &&
                    if (identity.sourceGlobalId != null) {
                        membership.creator.providerGid == identity.sourceGlobalId
                    } else {
                        membership.creator.providerListId == identity.sourceListId
                    }
            }
            when (exact.size) {
                0 -> save
                1 -> AccountLiteRemotePlaylistWriteAction.Unsave(canonicalPlaylist, identity)
                else -> AccountLiteRemotePlaylistWriteAction.Unavailable
            }
        }
        AccountLibraryPresentationState.Idle,
        AccountLibraryPresentationState.Loading,
        is AccountLibraryPresentationState.Error,
        AccountLibraryPresentationState.InvalidSnapshot,
        -> AccountLiteRemotePlaylistWriteAction.Unavailable
    }
}

private fun AccountPlaylistTrackSnapshot.hasCompleteMembershipTruth(): Boolean =
    providerTotalCount == rawRowCount &&
        unresolvedRowCount == 0 &&
        items.size == rawRowCount &&
        presentations.size == rawRowCount
