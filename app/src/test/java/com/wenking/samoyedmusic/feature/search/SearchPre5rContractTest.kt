package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouEndpointFamily
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfileId
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPre5rContractTest {
    @Test
    fun routedResultUsesActualBackendMixIdentityAndQualifiedRowKey() {
        val source = results("123")
        val standard = qualifySearchSongResults(source, binding(KugouBackend.STANDARD, "standard-search-r1"))
        val lite = qualifySearchSongResults(source, binding(KugouBackend.LITE, "synthetic-lite-search-test"))
        val standardRow = standard.songs.single()
        val liteRow = lite.songs.single()
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), standardRow.remoteBinding.provenance)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), liteRow.remoteBinding.provenance)
        assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, standardRow.remoteBinding.nativeIdentity.role)
        assertEquals("123", standardRow.remoteBinding.nativeIdentity.value)
        assertNotEquals(standardRow.qualifiedRowKey, liteRow.qualifiedRowKey)
        assertEquals(source.songs.single().song.id, standardRow.result.song.id)
        assertEquals(source.songs.single().song.id, liteRow.result.song.id)
    }

    @Test
    fun liteAllowsPlaybackAndBoundedSongActionsButRejectsOtherProviderActions() {
        // Keep the oracle independent of the classifier used by production dispatch.
        val allowedActions = setOf(
            SearchProviderAction.PLAY_ALL,
            SearchProviderAction.ROW_PLAYBACK,
            SearchProviderAction.QUEUE,
            SearchProviderAction.PLAYER_HANDOFF,
            SearchProviderAction.SONG_ACTION,
            SearchProviderAction.ARTIST_DETAIL,
        )
        var liteCalls = 0
        SearchProviderAction.entries.forEach { action ->
            assertFalse(searchProviderActionsEnabled(binding(KugouBackend.LITE, "synthetic-lite-search-test")))
            val outcome = dispatchSearchProviderAction(binding(KugouBackend.LITE, "synthetic-lite-search-test"), action) { liteCalls += 1 }
            val expected = if (action in allowedActions) SearchProviderActionDispatch.Executed
            else SearchProviderActionDispatch.Rejected(action, SearchProviderActionUnavailableReason.LITE_SEARCH_READ_ONLY)
            assertEquals("Lite action $action", expected, outcome)
        }
        assertEquals(6, liteCalls)
        var standardCalls = 0
        SearchProviderAction.entries.forEach { action ->
            assertTrue(searchProviderActionsEnabled(binding(KugouBackend.STANDARD, "standard-search-r1")))
            val outcome = dispatchSearchProviderAction(binding(KugouBackend.STANDARD, "standard-search-r1"), action) { standardCalls += 1 }
            assertEquals(SearchProviderActionDispatch.Executed, outcome)
        }
        assertEquals(SearchProviderAction.entries.size, standardCalls)
    }

    @Test
    fun liteSecondarySearchCapabilitiesRejectBeforeAnyStandardOwnerCall() {
        var liteCalls = 0
        SearchStandardOnlyCapability.entries.forEach { capability ->
            val outcome = dispatchStandardOnlySearch(KugouBackend.LITE, capability) {
                liteCalls += 1
            }
            assertTrue(outcome is SearchStandardOnlyDispatch.Rejected)
        }
        assertEquals(0, liteCalls)

        var standardCalls = 0
        SearchStandardOnlyCapability.entries.forEach { capability ->
            assertEquals(
                SearchStandardOnlyDispatch.Executed,
                dispatchStandardOnlySearch(KugouBackend.STANDARD, capability) {
                    standardCalls += 1
                },
            )
        }
        assertEquals(SearchStandardOnlyCapability.entries.size, standardCalls)
    }

    @Test
    fun liteSubmittedOperationExposesAllAcceptedCentralCategories() {
        assertEquals(
            enabledSearchResultCategories,
            enabledSearchResultCategoriesFor(
                SearchSubmittedOperation("Q", KugouBackend.LITE, 1L),
            ),
        )
        assertEquals(
            enabledSearchResultCategories,
            enabledSearchResultCategoriesFor(
                SearchSubmittedOperation("Q", KugouBackend.STANDARD, 1L),
            ),
        )
    }

    @Test
    fun effectiveCategorySupportsLiteWhileExplicitStandardOnlyDispatchStillFailsClosed() {
        val lite = SearchSubmittedOperation("Q", KugouBackend.LITE, 2L)
        assertEquals(
            SearchResultCategory.Playlists,
            effectiveSearchResultCategoryFor(lite, SearchResultCategory.Playlists),
        )

        val nonSongCategories = listOf(
            SearchResultCategory.Albums,
            SearchResultCategory.Playlists,
            SearchResultCategory.Videos,
        )
        var liteCalls = 0
        nonSongCategories.forEach { category ->
            val outcome = dispatchStandardOnlySearchResultCategory(lite, category) {
                liteCalls += 1
            }
            assertTrue(outcome is SearchStandardOnlyDispatch.Rejected)
        }
        assertEquals(0, liteCalls)

        val standard = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 2L)
        var standardCalls = 0
        nonSongCategories.forEach { category ->
            assertEquals(
                SearchStandardOnlyDispatch.Executed,
                dispatchStandardOnlySearchResultCategory(standard, category) {
                    standardCalls += 1
                },
            )
        }
        assertEquals(nonSongCategories.size, standardCalls)
    }

    @Test
    fun currentSongHighlightRequiresStandardRouteBindingWhenRouted() {
        val source = results("123")
        val standardRow = qualifySearchSongResults(
            source,
            binding(KugouBackend.STANDARD, "standard-search-r1"),
        ).songs.single()
        val liteRow = qualifySearchSongResults(
            source,
            binding(KugouBackend.LITE, "synthetic-lite-search-test"),
        ).songs.single()
        val songId = source.songs.single().song.id

        assertTrue(isSearchResultCurrentSong(songId, songId, standardRow))
        assertFalse(isSearchResultCurrentSong(songId, songId, liteRow))
        assertFalse(isSearchResultCurrentSong("different", songId, standardRow))
    }

    @Test
    fun debugFavoriteIdentityMarkerRequiresExactLiteMixSongId() {
        LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        LiteHashIdentityCorrelationDiagnostics.registerFavorite(
            mixSongId = "123",
            topLevelHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            level2Hash = null,
            selectedHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        )
        val liteMatch = qualifySearchSongResults(
            results("123"),
            binding(KugouBackend.LITE, "synthetic-lite-search-test"),
        ).songs.single()
        val liteOther = qualifySearchSongResults(
            results("124"),
            binding(KugouBackend.LITE, "synthetic-lite-search-test"),
        ).songs.single()
        val standardMatch = qualifySearchSongResults(
            results("123"),
            binding(KugouBackend.STANDARD, "standard-search-r1"),
        ).songs.single()

        assertEquals("Test 〔Fav-ID〕", debugSearchFavoriteIdentityTitle("Test", liteMatch))
        assertEquals("Test", debugSearchFavoriteIdentityTitle("Test", liteOther))
        assertEquals("Test", debugSearchFavoriteIdentityTitle("Test", standardMatch))
    }

    private fun binding(backend: KugouBackend, revision: String) = KugouOperationRouteBinding(
        capability = KugouCapability.SEARCH_SONGS,
        requestedBackend = backend,
        actualBackend = backend,
        profileId = KugouRequestProfileId(backend, KugouEndpointFamily.MAIN, revision),
        routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
    )

    private fun results(nativeId: String): SearchSongResults {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        val song = Song(
            id = ref.canonicalId(), hash = null, title = "Test", artist = "Artist", album = null,
            artworkUrl = null, durationMs = null, quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        return SearchSongResults(
            totalCount = 1,
            songs = listOf(SearchSongResult(song.id, song, null, null, song.id)),
        )
    }
}
