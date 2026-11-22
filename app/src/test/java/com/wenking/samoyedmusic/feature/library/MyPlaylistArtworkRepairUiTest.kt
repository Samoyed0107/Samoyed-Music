package com.wenking.samoyedmusic.feature.library

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.library.*
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class MyPlaylistArtworkRepairUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun ownedAndSavedRowsKeepNavigationWithoutTailActionsAndHeaderControlsStillWork() {
        val account = AccountIdentity(AccountProvider.KUGOU, "fixture")
        fun membership(id: String, relationship: AccountPlaylistRelationship) = AccountPlaylistMembership(
            id, null, relationship, 0, 1, id, null, null, null, null, null, 1,
            null, null, null, AccountPlaylistSystemKind.Regular, null, emptyList(),
        )
        val snapshot = AccountLibrarySnapshot(account, SessionGeneration(1), 1,
            listOf(membership("Owned", AccountPlaylistRelationship.Owned), membership("Saved", AccountPlaylistRelationship.Saved)), null)
        val content = AccountLibraryPresentationState.from(AccountLibraryState.Content(snapshot)) as AccountLibraryPresentationState.Content
        val clicked = mutableListOf<String>()
        var creates = 0
        var refreshes = 0
        compose.setContent {
            KugouConceptTheme {
                LibraryScreen(
                    sessionState = AccountSessionState.LoggedIn,
                    accountIdentity = account,
                    musicSummary = MyMusicSummaryProjection(0, 0, 0, 0),
                    accountLibraryPresentation = content,
                    ownedPlaylists = content.owned.map { it.summary },
                    savedPlaylists = content.saved.map { it.summary },
                    onPlaylistClick = { clicked += it.title },
                    onCreatePlaylist = { creates++ },
                    onRefreshPlaylists = { refreshes++ },
                )
            }
        }
        compose.onNodeWithText("Owned").performScrollTo().performClick()
        compose.onNodeWithContentDescription("更多操作：Owned").assertDoesNotExist()
        compose.onNodeWithText("Saved").performScrollTo().performClick()
        compose.onNodeWithContentDescription("更多操作：Saved").assertDoesNotExist()
        assertEquals(listOf("Owned", "Saved"), clicked)
        compose.onNodeWithText("新建歌单").performScrollTo().performClick()
        assertEquals(1, creates)
        compose.onNodeWithContentDescription("更多歌单操作").performClick()
        compose.onNodeWithText("刷新歌单").performClick()
        assertEquals(1, refreshes)
        compose.onNodeWithText("管理").performClick()
        compose.onNodeWithText("管理歌单").assertIsDisplayed()
    }
}
