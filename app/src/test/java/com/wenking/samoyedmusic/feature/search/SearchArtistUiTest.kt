package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.entitydetail.ArtistDetailRouteSource
import com.wenking.samoyedmusic.feature.entitydetail.resolveArtistDetailRouteSource
import com.wenking.samoyedmusic.playback.emptyPlaybackControllerState
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exercise the production Screen, pager, shared cards and callback with deterministic provider ports. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp")
class SearchArtistUiTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = ViewModelStore()
    private val storeOwner = object : ViewModelStoreOwner { override val viewModelStore = store }
    private val preference = mutableStateOf(KugouBackendPreferenceState(KugouBackend.LITE, 7))
    private val calls = mutableListOf<Pair<KugouBackend, Int>>()
    private val clicked = mutableListOf<ArtistRef>()
    private var playbackCalls = 0
    private lateinit var owner: SearchArtistStateOwner

    @After fun close() { store.clear(); scope.cancel() }

    @Test @Config(qualifiers = "w393dp-h851dp")
    fun phoneHasFiveReadableClickableTabsAndThreeArtistColumns() = checkGrid(3)

    @Test fun padHasFiveArtistColumns() = checkGrid(5)

    private fun checkGrid(columns: Int) {
        render()
        submit()
        assertTrue(calls.isEmpty())
        val bounds = listOf("歌曲", "视频", "专辑", "歌单", "歌手").map {
            compose.onNode(hasText(it) and hasClickAction()).assertIsDisplayed().assertIsEnabled().fetchSemanticsNode().boundsInRoot
        }
        bounds.zipWithNext().forEach { (left, right) -> assertTrue(left.right <= right.left) }
        listOf("视频", "专辑", "歌单", "歌曲").forEach {
            compose.onNode(hasText(it) and hasClickAction()).performClick()
        }
        assertTrue(calls.isEmpty())
        artistsTab()
        val first = compose.onNodeWithText("LITE Artist 1").fetchSemanticsNode().boundsInRoot
        for (index in 2..columns) {
            val next = compose.onNodeWithText("LITE Artist $index").fetchSemanticsNode().boundsInRoot
            assertEquals(first.top, next.top, 1f)
            assertTrue(next.left > first.left)
        }
        assertTrue(compose.onNodeWithText("LITE Artist ${columns + 1}").fetchSemanticsNode().boundsInRoot.top > first.top)
        compose.onNodeWithText("0 粉丝").assertExists()
        compose.onNodeWithText("LITE Artist 1").performClick()
        val artist = clicked.single()
        assertEquals("remote_kugou_artist_MQ", artist.id)
        val route = AppDestination.ArtistDetail.routeFor(artist.id)
        assertEquals(artist.id, AppDestination.ArtistDetail.artistIdFromRoute(route))
        assertEquals(ArtistDetailRouteSource.Remote(artist.id), resolveArtistDetailRouteSource(artist.id))
        assertEquals(listOf(KugouBackend.LITE to 1), calls)
        assertEquals(0, playbackCalls)
    }

    @Test fun retainedPagesScrollTabAndQuerySurviveSavedStateAndDestinationReturn() {
        val restoration = StateRestorationTester(compose)
        render(restoration, navigateOnClick = true)
        submit(); artistsTab()
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToIndex(30)
        compose.onNodeWithText("加载更多").performClick()
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToIndex(45)
        compose.onNodeWithText("LITE Artist 46").assertIsDisplayed()
        compose.onNodeWithText("LITE Artist 46").performClick()
        compose.onNodeWithText("返回搜索").performClick()
        compose.onNodeWithText("LITE Artist 46").assertIsDisplayed()
        // Now recreate the activity's saved Compose registry with the retained destination owners.
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("LITE Artist 46").assertIsDisplayed()
        compose.onNode(hasText("歌手") and isSelectable()).assertIsSelected()
        compose.onNodeWithContentDescription("搜索输入框").assertTextContains("周")
        assertEquals(listOf(KugouBackend.LITE to 1, KugouBackend.LITE to 2), calls)
        assertEquals(60, (owner.state as SearchArtistRemoteState.Content).results.artists.size)
        compose.onNodeWithText("歌曲").performClick()
        artistsTab()
        compose.onNodeWithText("LITE Artist 46").assertIsDisplayed()
        assertEquals(2, calls.size)
    }

    @Test fun backendChangeKeepsArtistsTabAndReplacesSourceWithoutPlaybackMutation() {
        render(); submit(); artistsTab()
        compose.onNodeWithText("LITE Artist 1").assertExists()
        compose.runOnIdle { preference.value = KugouBackendPreferenceState(KugouBackend.STANDARD, 8) }
        compose.onNodeWithText("STANDARD Artist 1").assertExists()
        compose.onNodeWithText("LITE Artist 1").assertDoesNotExist()
        compose.onNode(hasText("歌手") and isSelectable()).assertIsSelected()
        assertEquals(listOf(KugouBackend.LITE to 1, KugouBackend.STANDARD to 1), calls)
        assertEquals(0, playbackCalls)
    }

    @Test @Config(qualifiers = "w393dp-h851dp")
    fun lastRowAndFooterScrollAboveExistingBottomInset() {
        render(); submit(); artistsTab()
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToIndex(30)
        val footer = compose.onNodeWithText("加载更多").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val grid = compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNode().boundsInRoot
        assertTrue(footer.bottom < grid.bottom)
        compose.onNodeWithText("LITE Artist 30").assertIsDisplayed()
    }

    @Test fun firstPageFailureRetryButtonAndSuccessfulEmptyStayDistinct() {
        render(overrideResponse = { _, page ->
            if (calls.size == 1) RemoteDataResult.Failure(RemoteDataError.Timeout)
            else RemoteDataResult.Success(SearchArtistResults(emptyList(), 0, page, 30, 0))
        })
        submit(); artistsTab()
        compose.onNodeWithText("歌手搜索失败，请稍后重试").assertExists()
        compose.onNodeWithText("暂无相关歌手").assertDoesNotExist()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("暂无相关歌手").assertExists()
        assertEquals(listOf(KugouBackend.LITE to 1, KugouBackend.LITE to 1), calls)
    }

    private fun render(
        restoration: StateRestorationTester? = null,
        navigateOnClick: Boolean = false,
        overrideResponse: ((KugouBackend, Int) -> RemoteDataResult<SearchArtistResults>)? = null,
    ) {
        fun put(vm: ViewModel) = store.put("androidx.lifecycle.ViewModelProvider.DefaultKey:${vm.javaClass.canonicalName}", vm)
        fun repository(backend: KugouBackend) = SearchArtistRepository { _, page ->
            calls += backend to page
            overrideResponse?.invoke(backend, page) ?: RemoteDataResult.Success(SearchArtistResults((1..30).map {
                val id = ((page - 1) * 30 + it).toString()
                SearchArtistResult(ArtistRef(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, id).canonicalId(), "$backend Artist $id"), followerCount = if (id == "1") 0 else null)
            }, 60, page, 30, 30))
        }
        owner = SearchArtistStateOwner(SearchArtistsPort(KugouRepositoryRegistry(
            standardArtistSearchRepository = repository(KugouBackend.STANDARD),
            liteArtistSearchRepository = repository(KugouBackend.LITE),
        )), scope)
        put(owner)
        val songs = SearchRepository { RemoteDataResult.Success(SearchSongResults.Empty) }
        put(SearchSongStateOwner(searchPort = SearchSongsPort(KugouRepositoryRegistry(
            standardSearchRepository = songs, liteSearchRepository = songs,
        )), requestScope = scope))
        put(SearchAlbumStateOwner(repository = SearchAlbumRepository { RemoteDataResult.Success(SearchAlbumResults.Empty) }, requestScope = scope))
        put(SearchPlaylistStateOwner(repository = SearchPlaylistRepository { RemoteDataResult.Success(SearchPlaylistResults.Empty) }, requestScope = scope))
        put(SearchVideoStateOwner(repository = SearchVideoRepository { RemoteDataResult.Success(SearchVideoResults.Empty) }, requestScope = scope))
        put(SearchSuggestionStateOwner(repository = SearchSuggestionRepository { RemoteDataResult.Success(emptyList()) }, requestScope = scope))
        val content: @Composable () -> Unit = {
            val navigation = rememberNavController()
            NavHost(navigation, startDestination = AppDestination.Search.route) {
                composable(AppDestination.Search.route) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides storeOwner) {
                SearchScreen(
                    onBack = {}, onCancel = {}, searchHistoryStateOwner = SearchHistoryStateOwner(),
                    playerState = emptyPlaybackControllerState(),
                    onPlayQueueEntries = { _, _ -> playbackCalls++ }, onPlayPause = { playbackCalls++ },
                    onSongActionRequest = {}, onVideoClick = {}, onArtistClick = {
                        clicked += it
                        if (navigateOnClick) navigation.navigate(AppDestination.ArtistDetail.routeFor(it.id))
                    },
                    onAlbumClick = {}, onPlaylistClick = {}, backendPreferenceState = preference.value,
                )
                }
                }
                // Stub only the network-backed detail body; use the existing real destination route.
                composable(AppDestination.ArtistDetail.route) {
                    TextButton(onClick = { navigation.popBackStack() }) { Text("返回搜索") }
                }
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    private fun submit() {
        compose.onNodeWithContentDescription("搜索输入框").performTextReplacement("周")
        compose.onNodeWithContentDescription("搜索输入框").performImeAction()
        compose.waitForIdle()
    }
    private fun artistsTab() {
        compose.onNode(hasText("歌手") and isSelectable()).performClick()
        compose.waitForIdle()
    }
}
