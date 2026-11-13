package com.wenking.samoyedmusic.feature.account.write

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState

@Composable
internal fun rememberAccountFavoriteActionEnabled(
    actionForSong: (Song) -> AccountFavoriteWriteAction,
    canStartPreflight: (Song) -> Boolean,
): (Song) -> Boolean {
    // Local function references compare equal even when their captured values change.
    val latestEnabled by rememberUpdatedState { song: Song ->
        actionForSong(song) !is AccountFavoriteWriteAction.Unavailable || canStartPreflight(song)
    }
    return remember { { song -> latestEnabled(song) } }
}

/** The existing account/session-scoped visual intent, shared with click admission. */
internal fun accountSongFavoriteMembership(
    membership: AccountPlaylistMembershipPresentationState?,
    canonicalSong: RemoteCatalogRef,
    intent: Pair<RemoteCatalogRef, Boolean>?,
    writeState: AccountWriteState,
): AccountFavoriteMembership {
    if (intent?.first == canonicalSong) {
        if (writeState is AccountWriteState.Pending) {
            return if (intent.second) AccountFavoriteMembership.PendingFavorite else AccountFavoriteMembership.PendingUnfavorite
        }
        if (writeState is AccountWriteState.Succeeded) {
            return if (intent.second) AccountFavoriteMembership.Favorite else AccountFavoriteMembership.NotFavorite
        }
    }
    return accountFavoriteMembership(membership, canonicalSong)
}

internal fun accountWriteSuccessMessage(state: AccountWriteState): String? =
    if (state is AccountWriteState.Succeeded) {
        val single = state.result as? AccountWritePublishedResult.Single
        if (single?.outcome == AccountWriteOutcome.NoOpAlreadySatisfied) {
            "账号状态已一致，无需重复操作"
        } else {
            "账号操作已完成，正在同步最新状态"
        }
    } else null
