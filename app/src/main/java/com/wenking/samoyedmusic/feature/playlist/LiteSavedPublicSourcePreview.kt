package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.search.SearchPlaylistRepository
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouLitePlaylistSearchRepository
import kotlinx.coroutines.CancellationException

/** Read-only public content. Does not alter Saved membership, its count or delete authority. */
internal data class LiteSavedSourcePreview(val detail: PlaylistDetail, val exactSourceGid: Boolean)

/**
 * The account's V4 Saved shell often has zero members. Search4 supplies the
 * *public specialid*, which is not interchangeable with the Saved listid/GID.
 * Only a unique matching source result can be opened. A name-only match is
 * clearly identified as an unverified candidate, never presented as membership.
 */
internal fun pickLiteSavedSourceSearchRow(
    membership: AccountPlaylistMembership,
    results: List<SearchPlaylistResult>,
): Pair<SearchPlaylistResult, Boolean>? {
    if (membership.relationship != AccountPlaylistRelationship.Saved ||
        membership.providerType != 1 || membership.providerSource != 1 ||
        membership.savedResourceKind != AccountSavedResourceKind.Playlist
    ) return null
    val title = membership.title.trim().takeIf(String::isNotBlank) ?: return null
    val rows = results.filter {
        it.playlist.title.trim() == title &&
            LitePlaylistSearchSnapshot.fromQualifiedClick(
                it, qualifiedRowKey = "source-search:\${it.playlist.id}",
                operationQuery = title,
            ) != null
    }
    val gid = membership.creator?.providerGid?.takeIf { it.isNotBlank() }
    if (gid != null) {
        val exactGid = rows.filter { it.sourceGlobalId == gid }
        if (exactGid.size == 1) return exactGid.single() to true
        if (exactGid.size > 1) return null
        // Some V4 Root profiles expose the saved membership GID rather than
        // the public Search4 GID. Permit only a labelled read-only candidate
        // by independently matching creator/title. Never reuse it for writes.
    }
    val originalCreator = membership.creator?.providerUserId?.takeIf { it.isNotBlank() }
    if (originalCreator != null) {
        val exactCreator = rows.filter { it.creatorId == originalCreator }
        if (exactCreator.size == 1) return exactCreator.single() to false
        if (exactCreator.size > 1) return null
    }
    val creatorName = membership.creator?.displayName?.takeIf { it.isNotBlank() }
    if (creatorName != null) {
        val matched = rows.filter { it.creator == creatorName }
        if (matched.size == 1) return matched.single() to false
        if (matched.size > 1) return null
    }
    return rows.singleOrNull()?.let { it to false }
}

internal suspend fun loadLiteSavedPublicSourcePreview(
    membership: AccountPlaylistMembership,
    search: SearchPlaylistRepository,
    detail: RemotePlaylistRepository,
): LiteSavedSourcePreview? {
    val title = membership.title.trim().takeIf(String::isNotEmpty) ?: return null
    val found = try { search.searchPlaylists(title) } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { return null }
    val rows = (found as? RemoteDataResult.Success)?.value?.playlists ?: return null
    val (selected, exactGid) = pickLiteSavedSourceSearchRow(membership, rows) ?: return null
    // Search4 supplied the result row and specialid; recover an ephemeral
    // qualified snapshot in this read-only flow without a Search UI click.
    val qualified = LitePlaylistSearchSnapshot.fromQualifiedClick(
        selected, qualifiedRowKey = "source-search:\${selected.playlist.id}",
        operationQuery = title,
    ) ?: return null
    val loaded = try {
        detail.loadSelectedPlaylist(selected.playlist.id, qualified)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { return null }
    val publicDetail = (loaded as? RemoteDataResult.Success)?.value ?: return null
    if (publicDetail.id != selected.playlist.id || publicDetail.songListUnavailable ||
        publicDetail.tracks.isEmpty()
    ) return null
    return LiteSavedSourcePreview(publicDetail, exactGid)
}

@Composable
internal fun rememberLiteSavedPublicSourcePreview(
    membership: AccountPlaylistMembership?,
    canPreviewEmptyMembership: Boolean,
    authorityKey: Any?,
): LiteSavedSourcePreview? {
    val appContext = LocalContext.current
    var result by remember(authorityKey, membership, canPreviewEmptyMembership) {
        mutableStateOf<LiteSavedSourcePreview?>(null)
    }
    LaunchedEffect(authorityKey, membership, canPreviewEmptyMembership) {
        result = null
        if (canPreviewEmptyMembership && membership != null) {
            result = loadLiteSavedPublicSourcePreview(
                membership,
                defaultKugouLitePlaylistSearchRepository(),
                defaultRemotePlaylistRepository(appContext),
            )
        }
    }
    return result
}
