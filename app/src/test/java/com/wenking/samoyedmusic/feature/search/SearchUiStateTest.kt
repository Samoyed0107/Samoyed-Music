package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.saveable.SaverScope
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUiStateTest {
    @Test
    fun initialHistory_isTruthfullyEmpty() {
        assertTrue(SearchUiState().recentSearches.isEmpty())
    }

    @Test
    fun submittedQueries_areNewestFirstAndDeduplicatedByTrimmedText() {
        val state = SearchUiState()

        assertTrue(state.submitQuery("  A  "))
        assertEquals(listOf("A"), state.recentSearches.map(RecentSearch::text))

        assertTrue(state.submitQuery("B"))
        assertEquals(listOf("B", "A"), state.recentSearches.map(RecentSearch::text))

        assertTrue(state.submitQuery(" A "))
        assertEquals(listOf("A", "B"), state.recentSearches.map(RecentSearch::text))
        assertEquals(listOf("A", "B"), state.recentSearches.map(RecentSearch::id))
    }

    @Test
    fun stage1SongResultsDoNotExposeUnimplementedSortOrQualityFilters() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchResultsSongs.kt").readText()

        assertFalse(source.contains("默认排序"))
        assertFalse(source.contains("音质筛选"))
    }

    @Test
    fun unresolvedDownloadProjectionKeepsAcceptedSearchPlaybackControlsAndAddsNoAccessBadge() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchResultsSongs.kt").readText()

        assertTrue(source.contains("SearchPlayAllButton(onClick = onPlayAll)"))
        assertTrue(source.contains("onPlayPause = { onPlayResult(index) }"))
        assertTrue(source.contains("canDownload = result.song.playbackAccess !is PlaybackAccess.Unresolved"))
        assertFalse(source.contains("VIP"))
        assertFalse(source.contains("无版权"))
        assertFalse(source.contains("不可播放"))
    }

    @Test
    fun blankAndWhitespaceQueries_useInitialState() {
        assertEquals(SearchContentState.Initial, searchContentStateFor(""))
        assertEquals(SearchContentState.Initial, searchContentStateFor("   \t"))
    }

    @Test
    fun nonblankQuery_usesSuggestionsState() {
        assertEquals(SearchContentState.Suggestions, searchContentStateFor("你"))
        assertEquals(SearchContentState.Suggestions, searchContentStateFor("  Take Me Hand  "))
    }

    @Test
    fun submitNonblankQuery_entersResultsAndKeepsNormalizedQueryVisible() {
        val state = SearchUiState()

        state.updateQuery("  where i stand  ")
        val submitted = state.submitQuery()

        assertTrue(submitted)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)
        assertEquals(SearchContentState.Results, state.contentState)
        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
    }

    @Test
    fun editingSubmittedQuery_returnsToSuggestionsUntilResubmitted() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()
        state.selectResultCategory(
            category = SearchResultCategory.Albums,
            enabledCategories = setOf(SearchResultCategory.Songs, SearchResultCategory.Albums),
        )

        state.updateQuery("where i stand acoustic")

        assertEquals(SearchContentState.Suggestions, state.contentState)
        assertEquals(null, state.submittedQuery)
        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
    }

    @Test
    fun clearSubmittedQuery_returnsToInitial() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()
        state.selectResultCategory(
            category = SearchResultCategory.Playlists,
            enabledCategories = setOf(SearchResultCategory.Songs, SearchResultCategory.Playlists),
        )

        state.clearQuery()

        assertEquals(SearchContentState.Initial, state.contentState)
        assertEquals(null, state.submittedQuery)
        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
    }

    @Test
    fun blankSubmit_doesNotEnterResults() {
        val state = SearchUiState(initialQuery = "   ")

        val submitted = state.submitQuery()

        assertEquals(false, submitted)
        assertEquals(SearchContentState.Initial, state.contentState)
        assertEquals(null, state.submittedQuery)
        assertTrue(state.recentSearches.isEmpty())
    }

    @Test
    fun clearQuery_returnsRouteLocalStateToInitial() {
        val state = SearchUiState()

        state.updateQuery("你")
        assertEquals(SearchContentState.Suggestions, state.contentState)

        state.clearQuery()

        assertEquals("", state.query)
        assertEquals(SearchContentState.Initial, state.contentState)
    }

    @Test
    fun recentSearchText_submitsDirectlyIntoResults() {
        val state = SearchUiState()
        state.submitQuery("older")
        state.clearQuery()
        val recentText = state.recentSearches.single().text

        state.submitQuery(recentText)

        assertEquals(recentText, state.query)
        assertEquals(recentText, state.submittedQuery)
        assertEquals(SearchContentState.Results, state.contentState)
        assertEquals(listOf(recentText), state.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun suggestionText_submitsDirectlyIntoResults() {
        val state = SearchUiState(initialQuery = "where")
        val suggestionText = SearchSuggestion(
            id = "kugou-tip-0-local",
            text = "Where I Stand",
        ).text

        state.submitQuery(suggestionText)

        assertEquals(suggestionText, state.query)
        assertEquals(suggestionText, state.submittedQuery)
        assertEquals(SearchContentState.Results, state.contentState)
        assertEquals(listOf(suggestionText), state.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun saver_roundTripsArbitraryRealAndUnicodeHistoryWithoutFakeLookup() {
        val state = SearchUiState()
        state.submitQuery("arbitrary / real ? query")
        state.submitQuery("  周杰伦  ")

        val restored = roundTrip(state)

        assertEquals(listOf("周杰伦", "arbitrary / real ? query"), restored.recentSearches.map(RecentSearch::text))
        assertEquals(restored.recentSearches.map(RecentSearch::text), restored.recentSearches.map(RecentSearch::id))
        assertEquals("周杰伦", restored.query)
        assertEquals("周杰伦", restored.submittedQuery)
    }

    @Test
    fun clearHistory_survivesSaverRoundTripWithoutDemoRepopulation() {
        val state = SearchUiState()
        state.submitQuery("A")
        state.submitQuery("B")
        state.clearRecentSearches()

        val restored = roundTrip(state)

        assertTrue(restored.recentSearches.isEmpty())
        assertEquals("B", restored.submittedQuery)
    }

    @Test
    fun restoringSubmittedQuery_doesNotRecordHistoryAgain() {
        val state = SearchUiState()
        state.submitQuery("Q")

        val restored = roundTrip(state)

        assertEquals("Q", restored.submittedQuery)
        assertEquals(listOf("Q"), restored.recentSearches.map(RecentSearch::text))
        repeat(3) { assertEquals("Q", restored.submittedQuery) }
        assertEquals(listOf("Q"), restored.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun unknownSubmittedText_entersResultsAndLeavesRemoteResolutionToSeparateOwner() {
        val state = SearchUiState()

        state.submitQuery("日落前告别")

        assertEquals(SearchContentState.Results, state.contentState)
        assertEquals("日落前告别", state.submittedQuery)
    }

    @Test
    fun defaultCategory_isSongs() {
        assertEquals(SearchResultCategory.Songs, SearchUiState().selectedResultCategory)
        assertEquals(
            SearchResultCategory.Songs,
            SearchUiState(
                initialQuery = "where",
                initialSelectedResultCategory = SearchResultCategory.Albums,
            ).selectedResultCategory,
        )
    }

    @Test
    fun successfulSubmit_resetsSelectedCategoryToSongs() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()
        state.selectResultCategory(
            category = SearchResultCategory.Albums,
            enabledCategories = setOf(SearchResultCategory.Songs, SearchResultCategory.Albums),
        )

        state.submitQuery("where i stand")

        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
    }

    @Test
    fun selectingEnabledCategory_preservesSubmittedQuery() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()
        val originalQuery = state.query
        val originalSubmittedQuery = state.submittedQuery

        val selected = state.selectResultCategory(
            category = SearchResultCategory.Albums,
            enabledCategories = setOf(SearchResultCategory.Songs, SearchResultCategory.Albums),
        )

        assertTrue(selected)
        assertEquals(SearchResultCategory.Albums, state.selectedResultCategory)
        assertEquals(originalQuery, state.query)
        assertEquals(originalSubmittedQuery, state.submittedQuery)
        assertEquals(SearchContentState.Results, state.contentState)
    }

    @Test
    fun songsToPlaylistsAndBack_preservesQueryAndSubmission() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()

        assertTrue(
            state.selectResultCategory(
                category = SearchResultCategory.Playlists,
                enabledCategories = enabledSearchResultCategories,
            ),
        )
        assertEquals(SearchResultCategory.Playlists, state.selectedResultCategory)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)

        assertTrue(
            state.selectResultCategory(
                category = SearchResultCategory.Songs,
                enabledCategories = enabledSearchResultCategories,
            ),
        )
        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)
    }

    @Test
    fun songsToAlbumsToPlaylistsToSongs_preservesQueryAndSubmission() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()

        listOf(
            SearchResultCategory.Albums,
            SearchResultCategory.Playlists,
            SearchResultCategory.Songs,
        ).forEach { category ->
            assertTrue(
                state.selectResultCategory(
                    category = category,
                    enabledCategories = enabledSearchResultCategories,
                ),
            )
            assertEquals(category, state.selectedResultCategory)
            assertEquals("where i stand", state.query)
            assertEquals("where i stand", state.submittedQuery)
            assertEquals(SearchContentState.Results, state.contentState)
        }
    }

    @Test
    fun editingQueryFromPlaylists_returnsToSuggestionsAndResetsSongs() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()
        state.selectResultCategory(
            category = SearchResultCategory.Playlists,
            enabledCategories = enabledSearchResultCategories,
        )

        state.updateQuery("where i stand acoustic")

        assertEquals(SearchContentState.Suggestions, state.contentState)
        assertEquals(null, state.submittedQuery)
        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
    }

    @Test
    fun restoredResultsState_keepsPlaylistSelection() {
        val restored = SearchUiState(
            initialQuery = "where i stand",
            initialSubmittedQuery = "where i stand",
            initialSelectedResultCategory = SearchResultCategory.Playlists,
        )

        assertEquals(SearchContentState.Results, restored.contentState)
        assertEquals(SearchResultCategory.Playlists, restored.selectedResultCategory)
        assertEquals("where i stand", restored.submittedQuery)
    }

    @Test
    fun selectingDisabledCategory_isRejectedWithoutMutation() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()

        val selected = state.selectResultCategory(
            category = SearchResultCategory.Playlists,
            enabledCategories = setOf(SearchResultCategory.Songs),
        )

        assertFalse(selected)
        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)
    }

    @Test
    fun clearHistory_onlyMutatesRouteLocalHistory() {
        val state = SearchUiState()
        state.submitQuery("A")
        state.submitQuery("B")
        state.updateQuery("你")

        state.clearRecentSearches()

        assertTrue(state.recentSearches.isEmpty())
        assertEquals("你", state.query)
        assertEquals(SearchContentState.Suggestions, state.contentState)
    }

    private fun roundTrip(state: SearchUiState): SearchUiState {
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = with(SearchUiState.Saver) { with(scope) { save(state) } }
        return requireNotNull(SearchUiState.Saver.restore(requireNotNull(saved)))
    }
}
