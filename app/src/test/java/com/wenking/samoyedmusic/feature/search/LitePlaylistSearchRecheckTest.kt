package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h900dp")
class LitePlaylistSearchRecheckTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ambiguousSearchCardOffersReadOnlyRecheckAndNeverCallsSave() {
        val row = SearchPlaylistResult(
            playlist = PlaylistSummary("lite-public-search-gid:collection_3_99_1234_0", "Playlist", 2, null,
                PlaylistOrigin.RemoteCatalog, PlaylistWriteOwnership.ReadOnly),
            creator = "Creator", creatorId = "99", playCount = 1, sourceGlobalId = "collection_3_99_1234_0",
            detailActionEnabled = false,
        )
        var saves = 0
        var rechecks = 0
        compose.setContent {
            KugouConceptTheme {
                SearchResultsPlaylists("query", listOf(row), null,
                    gidOnlySaveStates = mapOf(row.playlist.id to LiteGidOnlyPlaylistSaveUiState.Ambiguous),
                    onGidOnlySave = { saves++ }, onGidOnlyVerify = { rechecks++ },
                    modifier = Modifier.fillMaxSize())
            }
        }
        repeat(2) {
            compose.onNodeWithText("收藏结果待核对", substring = true).assertHasClickAction().performClick()
        }
        compose.runOnIdle { assertEquals(2, rechecks); assertEquals(0, saves) }
    }
}
