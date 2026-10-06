package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.saveable.SaverScope
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState
import java.io.File
import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUiStateTest {
    @Test
    fun realSearchArtistTarget_requiresCanonicalKugouArtistIdentityAndRoutesWithoutNameSynthesis() {
        val canonicalArtist = ArtistRef(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "3520").canonicalId(),
            name = "周杰伦",
        )
        val canonicalResult = searchResult(artistRef = canonicalArtist)
        val wrongKind = searchResult(
            artistRef = ArtistRef(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "3520").canonicalId(),
                "周杰伦",
            ),
        )
        val displayNameOnly = searchResult(artistRef = ArtistRef("zhou-jie-lun", "周杰伦"))
        val wrongProvider = searchResult(
            artistRef = ArtistRef("remote_other_artist_MzUyMA", "周杰伦"),
        )
        val missing = searchResult(artistRef = null)

        val target = requireNotNull(remoteArtistTargetFor(canonicalResult))
        val route = AppDestination.ArtistDetail.routeFor(target.id)
        assertEquals(canonicalArtist, target)
        assertEquals(canonicalArtist.id, AppDestination.ArtistDetail.artistIdFromRoute(route))
        assertEquals(null, remoteArtistTargetFor(wrongKind))
        assertEquals(null, remoteArtistTargetFor(displayNameOnly))
        assertEquals(null, remoteArtistTargetFor(wrongProvider))
        assertEquals(null, remoteArtistTargetFor(missing))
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
        assertFalse(source.contains("PlaybackAccess"))
        assertTrue(source.contains("remoteSongActionRequest("))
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
    fun arbitraryExternalText_submitsDirectlyIntoResults() {
        val state = SearchUiState()
        val externalText = "older"

        state.submitQuery(externalText)

        assertEquals(externalText, state.query)
        assertEquals(externalText, state.submittedQuery)
        assertEquals(SearchContentState.Results, state.contentState)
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
    }

    @Test
    fun saver_roundTripsRouteLocalQuerySubmissionBackendRevisionAndCategory() {
        val state = SearchUiState(initialQuery = "arbitrary / real ? query")
        state.submitQuery(
            "  周杰伦  ",
            KugouBackendPreferenceState(KugouBackend.LITE, 17L),
        )
        state.selectResultCategory(
            category = SearchResultCategory.Playlists,
            enabledCategories = enabledSearchResultCategories,
        )

        val restored = roundTrip(state)

        assertEquals("周杰伦", restored.query)
        assertEquals("周杰伦", restored.submittedQuery)
        assertEquals(KugouBackend.LITE, restored.submittedOperation?.requestedBackend)
        assertEquals(17L, restored.submittedOperation?.preferenceRevision)
        assertEquals(SearchResultCategory.Playlists, restored.selectedResultCategory)
    }

    @Test
    fun legacySaverPayload_migratesProvenHistoricalSearchSubmissionToExplicitStandard() {
        val restored = requireNotNull(
            SearchUiState.Saver.restore(
                arrayListOf("周杰伦", "周杰伦", SearchResultCategory.Songs.name),
            ),
        )

        assertEquals(
            SearchSubmittedOperation("周杰伦", KugouBackend.STANDARD, 0L),
            restored.submittedOperation,
        )
    }

    @Test
    fun malformedNewSaverPayload_discardsSubmittedOperationRatherThanGuessingProvenance() {
        val restored = requireNotNull(
            SearchUiState.Saver.restore(
                arrayListOf(
                    "v2",
                    "周杰伦",
                    "周杰伦",
                    SearchResultCategory.Songs.name,
                    "NOT_A_BACKEND",
                    "9",
                ),
            ),
        )

        assertEquals(null, restored.submittedOperation)
        assertEquals(SearchContentState.Suggestions, restored.contentState)
    }

    @Test
    fun unknownNewSaverVersionWithNewShape_neverFallsThroughToLegacyStandardBridge() {
        val restored = requireNotNull(
            SearchUiState.Saver.restore(
                arrayListOf(
                    "v3",
                    "Q",
                    "Q",
                    SearchResultCategory.Songs.name,
                    KugouBackend.LITE.name,
                    "9",
                ),
            ),
        )

        assertEquals(null, restored.submittedOperation)
        assertEquals(SearchContentState.Suggestions, restored.contentState)
    }

    @Test
    fun legacyThreeFieldPayloadWithLiteralV2Query_restoresHistoricalStandardSubmission() {
        val restored = requireNotNull(
            SearchUiState.Saver.restore(
                arrayListOf("v2", "v2", SearchResultCategory.Songs.name),
            ),
        )

        assertEquals(
            SearchSubmittedOperation("v2", KugouBackend.STANDARD, 0L),
            restored.submittedOperation,
        )
    }

    @Test
    fun legacyThreeFieldPayloadWithLiteralV3Query_restoresHistoricalStandardSubmission() {
        val restored = requireNotNull(
            SearchUiState.Saver.restore(
                arrayListOf("v3", "v3", SearchResultCategory.Songs.name),
            ),
        )

        assertEquals(
            SearchSubmittedOperation("v3", KugouBackend.STANDARD, 0L),
            restored.submittedOperation,
        )
    }

    @Test
    fun saver_validV2RawControl_restoresQueryBackendAndRevision() {
        val restored = restoreRawSaverPayload(
            arrayListOf("v2", "Q", "Q", SearchResultCategory.Songs.name, KugouBackend.LITE.name, "9"),
        )

        assertEquals("Q", restored.query)
        assertEquals("Q", restored.submittedQuery)
        assertEquals(KugouBackend.LITE, restored.submittedOperation?.requestedBackend)
        assertEquals(9L, restored.submittedOperation?.preferenceRevision)
    }

    @Test
    fun saver_malformedV2RuntimeFieldTypes_failClosedWithoutSubmittedAuthority() {
        val malformedPayloads = listOf(
            arrayListOf<Any>(1, "Q", "Q", SearchResultCategory.Songs.name, KugouBackend.LITE.name, "9"),
            arrayListOf<Any>("v2", 1, "Q", SearchResultCategory.Songs.name, KugouBackend.LITE.name, "9"),
            arrayListOf<Any>("v2", "Q", 1, SearchResultCategory.Songs.name, KugouBackend.LITE.name, "9"),
            arrayListOf<Any>("v2", "Q", "Q", 1, KugouBackend.LITE.name, "9"),
            arrayListOf<Any>("v2", "Q", "Q", SearchResultCategory.Songs.name, 1, "9"),
            arrayListOf<Any>("v2", "Q", "Q", SearchResultCategory.Songs.name, KugouBackend.LITE.name, 9),
            arrayListOf<Any>(true, "Q", "Q", SearchResultCategory.Songs.name, KugouBackend.LITE.name, "9"),
            arrayListOf<Any>("v2", "Q", "Q", SearchResultCategory.Songs.name, KugouBackend.LITE.name, 9L),
        )

        malformedPayloads.forEach { payload ->
            val restored = restoreRawSaverPayload(payload)

            assertEquals("", restored.query)
            assertEquals(null, restored.submittedOperation)
            assertEquals(SearchContentState.Initial, restored.contentState)
            assertEquals(SearchResultCategory.Songs, restored.selectedResultCategory)
        }
    }

    @Test
    fun saver_malformedLegacyRuntimeFieldTypes_failClosedWithoutSubmittedAuthority() {
        val malformedPayloads = listOf(
            arrayListOf<Any>(1, "Q", SearchResultCategory.Songs.name),
            arrayListOf<Any>("Q", 1, SearchResultCategory.Songs.name),
            arrayListOf<Any>("Q", "Q", 1),
        )

        malformedPayloads.forEach { payload ->
            val restored = restoreRawSaverPayload(payload)

            assertEquals("", restored.query)
            assertEquals(null, restored.submittedOperation)
            assertEquals(SearchContentState.Initial, restored.contentState)
            assertEquals(SearchResultCategory.Songs, restored.selectedResultCategory)
        }
    }

    @Test
    fun rebindSameSubmittedQueryToNewPreference_createsDistinctOperationWithoutChangingHistoryText() {
        val state = SearchUiState()
        state.submitQuery("周杰伦", KugouBackendPreferenceState(KugouBackend.STANDARD, 3L))
        val before = requireNotNull(state.submittedOperation)

        assertTrue(state.rebindSubmittedQuery(KugouBackendPreferenceState(KugouBackend.LITE, 4L)))

        assertEquals("周杰伦", state.query)
        assertEquals("周杰伦", state.submittedQuery)
        assertEquals(KugouBackend.STANDARD, before.requestedBackend)
        assertEquals(KugouBackend.LITE, state.submittedOperation?.requestedBackend)
        assertEquals(4L, state.submittedOperation?.preferenceRevision)
    }

    @Test
    fun rebindSameSubmittedQueryToSamePreference_isNoOp() {
        val state = SearchUiState()
        val preference = KugouBackendPreferenceState(KugouBackend.STANDARD, 3L)
        state.submitQuery("周杰伦", preference)
        val before = state.submittedOperation

        assertFalse(state.rebindSubmittedQuery(preference))
        assertEquals(before, state.submittedOperation)
    }

    @Test
    fun restoringSubmittedQuery_preservesRouteLocalSubmission() {
        val state = SearchUiState()
        state.submitQuery("Q")

        val restored = roundTrip(state)

        assertEquals("Q", restored.submittedQuery)
        repeat(3) { assertEquals("Q", restored.submittedQuery) }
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

    private fun searchResult(artistRef: ArtistRef?): SearchSongResult = SearchSongResult(
        id = "remote_kugou_song_test",
        song = Song(
            id = "remote_kugou_song_test",
            hash = null,
            title = "测试歌曲",
            artist = "周杰伦",
            album = null,
            artworkUrl = null,
            durationMs = 1L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = artistRef,
        ),
        albumTitle = null,
        qualityLabel = null,
        artworkIdentity = "remote_kugou_song_test",
    )

    private fun roundTrip(state: SearchUiState): SearchUiState {
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = with(SearchUiState.Saver) { with(scope) { save(state) } }
        return requireNotNull(SearchUiState.Saver.restore(requireNotNull(saved)))
    }

    private fun restoreRawSaverPayload(payload: ArrayList<out Any>): SearchUiState {
        val restore = SearchUiState.Saver.javaClass.methods.single {
            it.name == "restore" && it.parameterCount == 1
        }
        return try {
            requireNotNull(restore.invoke(SearchUiState.Saver, payload) as SearchUiState?)
        } catch (error: InvocationTargetException) {
            throw error.cause ?: error
        }
    }
}
