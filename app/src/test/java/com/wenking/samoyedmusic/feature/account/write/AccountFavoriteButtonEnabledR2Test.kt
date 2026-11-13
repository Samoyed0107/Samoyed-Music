package com.wenking.samoyedmusic.feature.account.write

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistTrackPresentation
import com.wenking.samoyedmusic.feature.player.apple.AppleTrackInfoRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountFavoriteButtonEnabledR2Test {
    @get:Rule val compose = createComposeRule()
    private val canonical = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "32100650")
    private val song = Song(canonical.canonicalId(), "B3A52A7A958BF0AED0EBFBA2E9A818B7", "Song", "Artist",
        null, null, 210_000L, AudioQuality.Standard, PlaybackAccess.Unresolved)
    private val evidence = AccountWriteSong(canonical, song.hash!!, song.title, 210_000L, 123_456L, 320_000)
    private val authenticated = mutableStateOf(false)
    private val membership = mutableStateOf<AccountPlaylistMembershipPresentationState>(AccountPlaylistMembershipPresentationState.Loading)
    private val writeState = mutableStateOf<AccountWriteState>(AccountWriteState.Idle)
    private val intent = mutableStateOf<Pair<RemoteCatalogRef, Boolean>?>(null)
    private val selectedActions = mutableListOf<AccountFavoriteWriteAction>()

    private fun mountPlayerButton() {
        compose.setContent {
            // Immutable captures model the App's auth/library values at each composition.
            val signedIn = authenticated.value
            val currentMembership = membership.value
            val currentWrite = writeState.value
            val projected = accountSongFavoriteMembership(currentMembership, canonical, intent.value, currentWrite)
            val action: (Song) -> AccountFavoriteWriteAction = {
                accountFavoriteWriteAction(signedIn, currentWrite is AccountWriteState.Pending,
                    currentMembership, canonical, evidence, favoriteMembership = projected)
            }
            val enabled = rememberAccountFavoriteActionEnabled(action) {
                accountFavoriteSourcePreflightAllowed(it, projected, signedIn, currentWrite is AccountWriteState.Pending)
            }
            // A destination retains its first callback, as a mounted navigation graph may do.
            val retainedEnabled = remember { enabled }
            AppleTrackInfoRow(song.title, song.artist, projected, retainedEnabled(song),
                onFavorite = { selectedActions += action(song) })
        }
    }

    @Test
    fun restoredAuthenticationAndMembershipEnableActualPadButtonAndNextClickReversesDirection() {
        mountPlayerButton()
        compose.onNodeWithContentDescription("添加收藏").assertIsNotEnabled()
        compose.runOnIdle {
            authenticated.value = true
            val row = AccountPlaylistTrackMembership(canonical, "file-1", null, null, 0)
            membership.value = AccountPlaylistMembershipPresentationState.Content(AccountPlaylistTrackSnapshot(
                "favorites", 1, 1, 0, listOf(row), presentations = listOf(AccountPlaylistTrackPresentation(row, song)),
            ))
        }
        compose.onNodeWithContentDescription("取消收藏").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(AccountFavoriteWriteAction.Unfavorite(canonical), selectedActions.last())
            intent.value = canonical to false
            writeState.value = AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded()))
        }
        compose.onNodeWithContentDescription("添加收藏").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(AccountFavoriteWriteAction.Favorite(evidence), selectedActions.last())
            intent.value = canonical to true
        }
        compose.onNodeWithContentDescription("取消收藏").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(AccountFavoriteWriteAction.Unfavorite(canonical), selectedActions.last()) }
    }

    @Test
    fun actualPadButtonDisablesOnlyWhilePendingOrUnknownAndReenablesAfterCompletion() {
        authenticated.value = true
        membership.value = AccountPlaylistMembershipPresentationState.Empty
        mountPlayerButton()
        compose.onNodeWithContentDescription("添加收藏").assertIsEnabled()
        compose.runOnIdle {
            intent.value = canonical to true
            writeState.value = AccountWriteState.Pending(1)
        }
        compose.onNodeWithContentDescription("取消收藏").assertIsNotEnabled()
        compose.runOnIdle {
            writeState.value = AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.NoOpAlreadySatisfied))
        }
        compose.onNodeWithContentDescription("取消收藏").assertIsEnabled()
        compose.runOnIdle {
            assertEquals("账号状态已一致，无需重复操作", accountWriteSuccessMessage(writeState.value))
            intent.value = null
            writeState.value = AccountWriteState.Idle
            membership.value = AccountPlaylistMembershipPresentationState.Loading
        }
        compose.onNodeWithContentDescription("添加收藏").assertIsNotEnabled()
        compose.runOnIdle { membership.value = AccountPlaylistMembershipPresentationState.Empty }
        compose.onNodeWithContentDescription("添加收藏").assertIsEnabled()
    }
}
