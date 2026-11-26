package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.playback.emptyPlaybackControllerState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real SearchScreen, Scaffold IME, status button, Saver and ViewModel owners; only provider/root ports record. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp")
class SearchScreenRepairBehaviorTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = ViewModelStore()
    private val storeOwner = object : ViewModelStoreOwner { override val viewModelStore = store }
    private val calls = CopyOnWriteArrayList<Pair<String, KugouBackend>>()
    private val rootEvents = CopyOnWriteArrayList<String>()
    private val categoryCalls = CopyOnWriteArrayList<String>()
    private val preference = mutableStateOf(KugouBackendPreferenceState(KugouBackend.LITE, 7L))
    private lateinit var songOwner: SearchSongStateOwner

    @After fun close() { store.clear(); scope.cancel() }

    @Test fun liteFailure_preferenceChangeLoadsNewBackend() {
        rebindAfterFailure(KugouBackend.LITE)
    }

    @Test fun standardFailure_preferenceChangeLoadsNewBackend() {
        rebindAfterFailure(KugouBackend.STANDARD)
    }

    private fun rebindAfterFailure(backend: KugouBackend) {
        preference.value = KugouBackendPreferenceState(backend, 7L)
        render { _, _ -> if (calls.size == 1) failure() else success("retry-success") }
        submit("Q")
        compose.onNodeWithText("搜索失败，请稍后重试").assertExists()
        val first = songOwner.state.requestIdentity!!
        compose.runOnIdle {
            repeat(2) { songOwner.ensureSubmittedOperation(SearchSubmittedOperation("Q", backend, 7L)) }
        }
        compose.runOnIdle {
            preference.value = KugouBackendPreferenceState(other(backend), 8L)
        }
        compose.waitForIdle()
        compose.onNodeWithText("retry-success").assertExists()
        val second = songOwner.state.requestIdentity!!
        assertEquals("Q", second.normalizedQuery)
        assertEquals(other(backend), second.requestedBackend)
        assertEquals(8L, second.preferenceRevision)
        assertTrue(second.requestEpoch > first.requestEpoch)
        assertEquals(listOf("Q" to backend, "Q" to other(backend)), calls.toList())
        compose.runOnIdle { songOwner.ensureSubmittedOperation(SearchSubmittedOperation("Q", other(backend), 8L)) }
        compose.waitForIdle()
        assertEquals(2, calls.size)
    }

    @Test fun sameKeywordImeAfterFailure_intentionallyRetriesSameOperation() {
        render { _, _ -> if (calls.size == 1) failure() else success("ime-retry") }
        submit("Q")
        val first = songOwner.state.requestIdentity!!
        input().performImeAction()
        compose.onNodeWithText("ime-retry").assertExists()
        assertEquals(listOf("Q" to KugouBackend.LITE, "Q" to KugouBackend.LITE), calls.toList())
        assertTrue(songOwner.state.requestIdentity!!.requestEpoch > first.requestEpoch)
    }

    @Test fun sameKeywordImeAfterPreferenceRebind_reusesCurrentCompletedResult() {
        render { _, backend -> if (backend == KugouBackend.LITE) failure() else success("new-standard") }
        submit("Q")
        compose.runOnIdle { preference.value = KugouBackendPreferenceState(KugouBackend.STANDARD, 8L) }
        compose.waitForIdle()
        assertEquals(2, calls.size)
        input().performImeAction()
        compose.onNodeWithText("new-standard").assertExists()
        assertEquals(listOf("Q" to KugouBackend.LITE, "Q" to KugouBackend.STANDARD), calls.toList())
        assertEquals(8L, songOwner.state.requestIdentity!!.preferenceRevision)
    }

    @Test fun pendingPreferenceSwitch_rebindsAndRejectsReverseCompletion() {
        val old = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        render { _, backend -> if (backend == KugouBackend.LITE) old.await() else success("new-standard") }
        submit("Q")
        val first = songOwner.state.requestIdentity!!
        compose.runOnIdle { preference.value = KugouBackendPreferenceState(KugouBackend.STANDARD, 8L) }
        compose.waitForIdle()
        assertEquals(2, calls.size)
        assertTrue(songOwner.state.requestIdentity!!.requestEpoch > first.requestEpoch)
        input().performImeAction()
        compose.onNodeWithText("new-standard").assertExists()
        compose.runOnIdle { old.complete(success("late-lite")) }
        compose.waitForIdle()
        compose.onNodeWithText("new-standard").assertExists()
        compose.onNodeWithText("late-lite").assertDoesNotExist()
        assertEquals(KugouBackend.STANDARD, songOwner.state.requestIdentity!!.requestedBackend)
    }

    @Test fun pendingStandardThenExplicitLite_ignoresLateStandardCompletion() {
        preference.value = KugouBackendPreferenceState(KugouBackend.STANDARD, 7L)
        val old = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        render { _, backend -> if (backend == KugouBackend.STANDARD) old.await() else success("new-lite") }
        submit("Q")
        compose.runOnIdle { preference.value = KugouBackendPreferenceState(KugouBackend.LITE, 8L) }
        compose.waitForIdle()
        assertEquals(2, calls.size)
        input().performImeAction()
        compose.onNodeWithText("new-lite").assertExists()
        compose.runOnIdle { old.complete(success("late-standard")) }
        compose.waitForIdle()
        compose.onNodeWithText("late-standard").assertDoesNotExist()
        // Lite now supports qualified audio playback; a late Standard response must not replace it.
        compose.onNodeWithText("播放全部").assertExists()
        assertEquals(KugouBackend.LITE, songOwner.state.requestIdentity!!.requestedBackend)
    }

    @Test fun pendingClearThenSameQueryIme_startsFreshEpochAndRejectsLateOldCompletion() {
        val old = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        render { _, _ -> if (calls.size == 1) old.await() else success("fresh-after-clear") }
        submit("Q")
        val firstEpoch = requireNotNull(songOwner.state.requestIdentity).requestEpoch

        compose.onNodeWithContentDescription("清空搜索内容").performClick()
        input().performTextReplacement("Q")
        input().performImeAction()
        compose.onNodeWithText("fresh-after-clear").assertExists()
        val freshEpoch = requireNotNull(songOwner.state.requestIdentity).requestEpoch
        assertTrue(freshEpoch > firstEpoch)
        assertEquals(2, calls.size)

        compose.runOnIdle { old.complete(success("stale-before-clear")) }
        compose.waitForIdle()
        compose.onNodeWithText("fresh-after-clear").assertExists()
        compose.onNodeWithText("stale-before-clear").assertDoesNotExist()
    }

    @Test fun oldErrorEditThenSameQueryIme_executesFreshRequest() {
        render { _, _ -> if (calls.size == 1) failure() else success("fresh-after-edit") }
        submit("Q")
        val firstEpoch = requireNotNull(songOwner.state.requestIdentity).requestEpoch
        compose.onNodeWithText("搜索失败，请稍后重试").assertExists()

        input().performTextReplacement("Qx")
        input().performTextReplacement("Q")
        input().performImeAction()
        compose.onNodeWithText("fresh-after-edit").assertExists()
        assertEquals(2, calls.size)
        assertTrue(requireNotNull(songOwner.state.requestIdentity).requestEpoch > firstEpoch)
    }

    @Test fun coalescedLitePendingEditSameQueryIme_startsFreshRequest() {
        coalescedEditSameQueryIme(KugouBackend.LITE, initialError = false)
    }

    @Test fun coalescedStandardPendingEditSameQueryIme_startsFreshRequest() {
        coalescedEditSameQueryIme(KugouBackend.STANDARD, initialError = false)
    }

    @Test fun coalescedLiteErrorEditSameQueryIme_startsFreshRequest() {
        coalescedEditSameQueryIme(KugouBackend.LITE, initialError = true)
    }

    @Test fun coalescedStandardErrorEditSameQueryIme_startsFreshRequest() {
        coalescedEditSameQueryIme(KugouBackend.STANDARD, initialError = true)
    }

    private fun coalescedEditSameQueryIme(backend: KugouBackend, initialError: Boolean) {
        preference.value = KugouBackendPreferenceState(backend, 7L)
        var oldContinuation: Continuation<RemoteDataResult<SearchSongResults>>? = null
        val freshTitle = "coalesced-fresh-${backend.name.lowercase()}-$initialError"
        render { _, _ ->
            if (calls.size == 1) {
                if (initialError) {
                    failure()
                } else {
                    suspendCoroutine { continuation -> oldContinuation = continuation }
                }
            } else {
                success(freshTitle)
            }
        }
        submit("Q")
        val firstEpoch = requireNotNull(songOwner.state.requestIdentity).requestEpoch

        val inputNode = input().fetchSemanticsNode()
        val setText = inputNode.config[SemanticsActions.SetText].action!!
        val ime = inputNode.config[SemanticsActions.OnImeAction].action!!
        compose.runOnIdle {
            assertTrue(setText(androidx.compose.ui.text.AnnotatedString("Qx")))
            assertTrue(setText(androidx.compose.ui.text.AnnotatedString("Q")))
            assertTrue(ime())
        }
        compose.waitForIdle()

        assertEquals(listOf("Q" to backend, "Q" to backend), calls.toList())
        compose.onNodeWithText(freshTitle).assertExists()
        assertTrue(requireNotNull(songOwner.state.requestIdentity).requestEpoch > firstEpoch)

        if (!initialError) {
            compose.runOnIdle {
                requireNotNull(oldContinuation).resume(success("stale-coalesced"))
            }
            compose.waitForIdle()
            compose.onNodeWithText(freshTitle).assertExists()
            compose.onNodeWithText("stale-coalesced").assertDoesNotExist()
        }
    }

    @Test fun restorationWithRetainedOwner_deduplicatesAndPreservesLiteBinding() {
        val restoration = StateRestorationTester(compose)
        render(restoration) { _, _ -> success("restored-lite") }
        submit("Q")
        val before = songOwner.state.requestIdentity!!
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("restored-lite").assertExists()
        assertEquals(1, calls.size)
        assertEquals(before, songOwner.state.requestIdentity)
        compose.onNodeWithText("播放全部").assertExists()
    }

    @Test fun preferenceChange_rebindsQualifiedPlaybackAndKeepsCategoryReads() {
        render { _, _ -> success("free-lite") }
        submit("Q")
        compose.runOnIdle { preference.value = KugouBackendPreferenceState(KugouBackend.STANDARD, 8L) }
        compose.waitForIdle()
        compose.onNodeWithText("播放全部").assertExists()
        compose.onNodeWithContentDescription("播放free-lite").assertIsEnabled()
        compose.onNodeWithText("free-lite").performClick()
        assertEquals(listOf("queue:STANDARD:0"), rootEvents.toList())
        compose.onAllNodes(hasContentDescription("更多操作", substring = true)).assertCountEquals(1)
        compose.onAllNodes(hasContentDescription("打开歌手", substring = true)).assertCountEquals(1)
        listOf("专辑", "歌单", "视频").forEach {
            compose.onAllNodesWithText(it)[0].performClick()
        }
        compose.onNodeWithText("free-lite").assertDoesNotExist()
        assertEquals(2, calls.size)
        assertEquals(listOf("albums:Q", "playlists:Q", "videos:Q"), categoryCalls.toList())
        assertEquals(listOf("queue:STANDARD:0"), rootEvents.toList())
    }

    @Test fun standardFourCategories_stillDispatchActualOwners() {
        preference.value = KugouBackendPreferenceState(KugouBackend.STANDARD, 7L)
        render { _, _ -> success("standard") }
        submit("Q")
        listOf("专辑", "歌单", "视频").forEach { category ->
            compose.onNode(hasText(category) and hasClickAction()).performClick()
            compose.waitForIdle()
        }
        assertEquals(listOf("albums:Q", "playlists:Q", "videos:Q"), categoryCalls.toList())
        assertEquals(listOf("Q" to KugouBackend.STANDARD), calls.toList())
    }

    @Test fun originalSongArtistEntryStillUsesExistingCallback() {
        render { _, _ -> success("artist-entry") }
        submit("Q")
        compose.onNode(hasContentDescription("打开歌手", substring = true)).performClick()
        assertEquals(listOf("artist"), rootEvents.toList())
    }

    @Test fun failureRetryButtonWithoutPreferenceChangeKeepsBackendAndQuery() {
        render { _, _ -> if (calls.size == 1) failure() else success("button-retry") }
        submit("Q")
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("button-retry").assertExists()
        assertEquals(listOf("Q" to KugouBackend.LITE, "Q" to KugouBackend.LITE), calls.toList())
    }

    @Test fun standardPlayAll_stillHandsQualifiedQueueToRoot() {
        preference.value = KugouBackendPreferenceState(KugouBackend.STANDARD, 7L)
        render { _, _ -> success("standard") }
        submit("Q")
        compose.onNodeWithText("播放全部").performClick()
        assertEquals(listOf("queue:STANDARD:0"), rootEvents.toList())
    }

    @Test fun litePlaylistDetailClickRetainsSearch4IdentityOnSourceBackend() {
        val playlistId = "lite-public-search-specialid:6409645"
        val rows = SearchPlaylistResults(1, listOf(SearchPlaylistResult(
            PlaylistSummary(playlistId, "Lite Detail Route", 1, null, PlaylistOrigin.RemoteCatalog, PlaylistWriteOwnership.ReadOnly),
            null, null,
        )))
        render(playlistResults = rows) { _, _ -> success("lite-song") }
        submit("Q")
        compose.onNode(hasText("歌单") and hasClickAction()).performClick()
        compose.onNodeWithText("Lite Detail Route").performClick()
        assertEquals(listOf("playlist:$playlistId"), rootEvents.toList())
        assertEquals(listOf("playlists:Q"), categoryCalls.toList())
        assertEquals(listOf("Q" to KugouBackend.LITE), calls.toList())
    }

    private fun render(
        restoration: StateRestorationTester? = null,
        playlistResults: SearchPlaylistResults = SearchPlaylistResults.Empty,
        response: suspend (String, KugouBackend) -> RemoteDataResult<SearchSongResults>,
    ) {
        fun repository(backend: KugouBackend) = SearchRepository { query ->
            calls += query to backend
            response(query, backend)
        }
        songOwner = SearchSongStateOwner(
            searchPort = SearchSongsPort(KugouRepositoryRegistry(
                standardSearchRepository = repository(KugouBackend.STANDARD),
                liteSearchRepository = repository(KugouBackend.LITE),
            )), requestScope = scope,
        )
        fun put(viewModel: ViewModel) {
            store.put("androidx.lifecycle.ViewModelProvider.DefaultKey:${viewModel.javaClass.canonicalName}", viewModel)
        }
        put(songOwner)
        put(SearchAlbumStateOwner(repository = SearchAlbumRepository {
            categoryCalls += "albums:$it"
            RemoteDataResult.Success(SearchAlbumResults.Empty)
        }, requestScope = scope))
        put(SearchPlaylistStateOwner(repository = SearchPlaylistRepository {
            categoryCalls += "playlists:$it"
            RemoteDataResult.Success(playlistResults)
        }, requestScope = scope))
        put(SearchVideoStateOwner(repository = SearchVideoRepository {
            categoryCalls += "videos:$it"
            RemoteDataResult.Success(SearchVideoResults.Empty)
        }, requestScope = scope))
        put(SearchSuggestionStateOwner(repository = SearchSuggestionRepository { RemoteDataResult.Success(emptyList()) }, requestScope = scope))
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            CompositionLocalProvider(LocalViewModelStoreOwner provides storeOwner) {
                SearchScreen(
                    onBack = {}, onCancel = {}, searchHistoryStateOwner = SearchHistoryStateOwner(),
                    playerState = emptyPlaybackControllerState(),
                    onPlayQueueEntries = { entries, index ->
                        rootEvents += "queue:${(entries.single().remoteBinding!!.provenance as KugouBackendProvenance.Known).backend}:$index"
                    },
                    onPlayPause = { rootEvents += "pause" },
                    onSongActionRequest = { rootEvents += "mutation" },
                    onVideoClick = { rootEvents += "video" },
                    onArtistClick = { rootEvents += "artist" },
                    onAlbumClick = { rootEvents += "album" },
                    onPlaylistClick = { rootEvents += "playlist:${it.playlist.id}" },
                    onCanonicalVideoClick = { rootEvents += "canonical-video" },
                    backendPreferenceState = preference.value,
                )
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    private fun input() = compose.onNodeWithContentDescription("搜索输入框")
    private fun submit(query: String) { input().performTextReplacement(query); input().performImeAction(); compose.waitForIdle() }
    private fun other(backend: KugouBackend) = if (backend == KugouBackend.LITE) KugouBackend.STANDARD else KugouBackend.LITE
    private fun failure(): RemoteDataResult<SearchSongResults> = RemoteDataResult.Failure(RemoteDataError.Network)
    private fun success(title: String): RemoteDataResult<SearchSongResults> {
        val id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123").canonicalId()
        val song = Song(id, "0123456789abcdef0123456789abcdef", title, "Artist", null, null, 1000L,
            AudioQuality.Standard, PlaybackAccess.Free,
            artistRef = ArtistRef(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "456").canonicalId(), "Artist"))
        return RemoteDataResult.Success(SearchSongResults(1, listOf(SearchSongResult(id, song, null, null, id))))
    }
}
