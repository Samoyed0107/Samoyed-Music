package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.core.model.VideoQuality
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry as ProviderListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod as ProviderListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankSnapshot
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.entitydetail.ArtistAlbumSummary
import com.wenking.samoyedmusic.feature.entitydetail.ArtistDetail
import com.wenking.samoyedmusic.feature.entitydetail.ArtistDetailScreen
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.entitydetail.LocalAlbumSongsScreen
import com.wenking.samoyedmusic.feature.entitydetail.SharedAlbumAction
import com.wenking.samoyedmusic.feature.entitydetail.SharedAlbumPresentation
import com.wenking.samoyedmusic.feature.favorite.AccountFavoriteCategory
import com.wenking.samoyedmusic.feature.favorite.AccountFavoriteCategoryTabs
import com.wenking.samoyedmusic.feature.favorite.AlbumGridCard
import com.wenking.samoyedmusic.feature.favorite.FavoriteCollectionSegment
import com.wenking.samoyedmusic.feature.favorite.FavoritesHeader
import com.wenking.samoyedmusic.feature.favorite.PadFavoritesHeader
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.listeningrank.ListeningRankScreen
import com.wenking.samoyedmusic.feature.playlist.FakePlaylistDetailData
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetailScreen
import com.wenking.samoyedmusic.feature.recent.ProductionRecentPlaybackProjection
import com.wenking.samoyedmusic.feature.recent.ProductionRecentSongEntry
import com.wenking.samoyedmusic.feature.recent.RecentPlaybackScreen
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import java.lang.reflect.Proxy
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class VisualFifthBatchUiCRoutesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // -------------------------------------------------------------------------
    // Favorite (PadFavoritesHeader + Tabs + Content, plus FavoritesHeader)
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun favorite_phone393_f10() {
        runFavoritePhoneCase(widthDp = 393, heightDp = 852, fontScale = 1.0f, fileName = "routes_favorite_phone_393_f10.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun favorite_phone360_f15() {
        runFavoritePhoneCase(widthDp = 360, heightDp = 800, fontScale = 1.5f, fileName = "routes_favorite_phone_360_f15.png")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp")
    fun favorite_phone320_f20() {
        runFavoritePhoneCase(widthDp = 320, heightDp = 720, fontScale = 2.0f, fileName = "routes_favorite_phone_320_f20.png")
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun favorite_pad1200_preserved() {
        var selectedCollection by mutableStateOf(FavoriteCollectionSegment.Favorites)
        var selectedCategory by mutableStateOf(AccountFavoriteCategory.Songs)
        var backClicks = 0
        setRouteHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            Column(Modifier.fillMaxSize().background(Color(0xFFF8FCFF))) {
                PadFavoritesHeader(
                    selectedCollection = selectedCollection,
                    onCollectionSelected = { selectedCollection = it },
                    onBack = { backClicks++ },
                )
                AccountFavoriteCategoryTabs(
                    selected = selectedCategory,
                    onSelected = { selectedCategory = it },
                )
            }
        }
        val backBounds = compose.onNodeWithContentDescription("返回").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val expected44Px = dpToPx(44f)
        assertTrue("Pad Favorites back button should stay 44dp, got $backBounds", abs(backBounds.width - expected44Px) <= 2f)
        compose.onNodeWithText("收藏").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("已购").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(FavoriteCollectionSegment.Purchased, selectedCollection)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_favorite_pad_1200.png", widthDp = 1200, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun favoritesHeaderStandalone_phone360_f15() {
        var selectedCollection by mutableStateOf(FavoriteCollectionSegment.Favorites)
        var backClicks = 0
        setRouteHost(widthDp = 360, heightDp = 800, fontScale = 1.5f) {
            Column(Modifier.fillMaxSize().background(Color(0xFFF8FCFF))) {
                FavoritesHeader(
                    selectedCollection = selectedCollection,
                    onCollectionSelected = { selectedCollection = it },
                    onBack = { backClicks++ },
                )
            }
        }
        val backBounds = assertPhoneBackButtonContract("返回我的")
        val favTab = compose.onNodeWithText("收藏").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val purTab = compose.onNodeWithText("已购").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertNonOverlappingHorizontally(backBounds, favTab, "FavoritesHeader back vs 收藏")
        assertTrue("FavoritesHeader 已购 right=${purTab.right} overlaps right 64dp slot", purTab.right <= dpToPx(360f - 64f) + 2f)
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
    }

    // -------------------------------------------------------------------------
    // Recent (RecentPlaybackScreen / RecentHeader)
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun recent_phone360_f15() {
        runRecentPhoneCase(widthDp = 360, heightDp = 800, fontScale = 1.5f, fileName = "routes_recent_phone_360_f15.png")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp")
    fun recent_phone320_f20() {
        runRecentPhoneCase(widthDp = 320, heightDp = 720, fontScale = 2.0f, fileName = "routes_recent_phone_320_f20.png")
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun recent_pad1200_preserved() {
        var backClicks = 0
        setRouteHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            RecentPlaybackScreen(
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onPlayQueue = { _, _ -> },
                onQueueNext = {},
                onPlayPause = {},
                onSongOverflow = { _, _ -> },
                downloadLibrary = emptyDownloadLibrary(),
                projection = sampleRecentProjection(),
                onPlaylistSelected = {},
                onRemoveHistoryEntries = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onNodeWithText("最近播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回我的").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_recent_pad_1200.png", widthDp = 1200, heightDp = 800)
    }

    // -------------------------------------------------------------------------
    // Listening Rank (ListeningRankScreen / ListeningRankHeader)
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun listeningRank_phone360_f15() {
        runListeningRankPhoneCase(widthDp = 360, heightDp = 800, fontScale = 1.5f, fileName = "routes_rank_phone_360_f15.png")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp")
    fun listeningRank_phone320_f20() {
        runListeningRankPhoneCase(widthDp = 320, heightDp = 720, fontScale = 2.0f, fileName = "routes_rank_phone_320_f20.png")
    }

    // -------------------------------------------------------------------------
    // Playlist (PlaylistDetailScreen / PlaylistHeader)
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun playlist_phone360_f15() {
        val detail = FakePlaylistDetailData.allDetails.first()
        var backClicks = 0
        setRouteHost(widthDp = 360, heightDp = 800, fontScale = 1.5f) {
            PlaylistDetailScreen(
                detail = detail,
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onPlayQueue = { _, _ -> },
                onEnqueueNext = {},
                onPlayPause = {},
                onSongActionRequest = {},
                onVideoClick = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        assertPhoneBackButtonContract("返回")
        compose.onNodeWithText(detail.title).assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_playlist_phone_360_f15.png", widthDp = 360, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun playlist_pad1200_preserved() {
        val detail = FakePlaylistDetailData.allDetails.first()
        var backClicks = 0
        setRouteHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            PlaylistDetailScreen(
                detail = detail,
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onPlayQueue = { _, _ -> },
                onEnqueueNext = {},
                onPlayPause = {},
                onSongActionRequest = {},
                onVideoClick = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        val backBounds = compose.onNodeWithContentDescription("返回").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val expected36Px = dpToPx(36f)
        assertTrue("Pad PlaylistBackButton should remain 36dp, got $backBounds", abs(backBounds.width - expected36Px) <= 2f)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_playlist_pad_1200.png", widthDp = 1200, heightDp = 800)
    }

    // -------------------------------------------------------------------------
    // Album (SharedAlbumPresentation / SharedAlbumHeader)
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun album_phone360_f15() {
        var backClicks = 0
        setRouteHost(widthDp = 360, heightDp = 800, fontScale = 1.5f) {
            SharedAlbumPresentation(
                modifier = Modifier.fillMaxSize(),
                identity = "album-demo-blue-hour",
                title = "蓝色时刻 (Blue Hour)",
                artist = "北纬二十二度",
                metadata = "2025-11-18 · 12首歌曲",
                artworkUrl = null,
                onBack = { backClicks++ },
                onArtistClick = {},
                headerActions = listOf(
                    SharedAlbumAction("收藏", LibraryIconGraphic.EmptyCollection, {}),
                    SharedAlbumAction("下载", LibraryIconGraphic.Download, {}),
                    SharedAlbumAction("分享", LibraryIconGraphic.Share, {}),
                ),
                songCount = 12,
                playAllEnabled = true,
                onPlayAll = {},
                rows = {
                    items((1..6).toList()) { idx ->
                        androidx.compose.material3.Text("专辑曲目 $idx", modifier = Modifier.padding(12.dp))
                    }
                },
            )
        }
        assertPhoneBackButtonContract("返回")
        compose.onNodeWithText("蓝色时刻 (Blue Hour)").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_album_phone_360_f15.png", widthDp = 360, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun album_pad1200_preserved() {
        var backClicks = 0
        setRouteHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            SharedAlbumPresentation(
                modifier = Modifier.fillMaxSize(),
                identity = "album-demo-blue-hour",
                title = "蓝色时刻 (Blue Hour)",
                artist = "北纬二十二度",
                metadata = "2025-11-18 · 12首歌曲",
                artworkUrl = null,
                onBack = { backClicks++ },
                onArtistClick = {},
                headerActions = listOf(
                    SharedAlbumAction("收藏", LibraryIconGraphic.EmptyCollection, {}),
                    SharedAlbumAction("下载", LibraryIconGraphic.Download, {}),
                    SharedAlbumAction("分享", LibraryIconGraphic.Share, {}),
                ),
                songCount = 12,
                playAllEnabled = true,
                onPlayAll = {},
                rows = {},
            )
        }
        val backBounds = compose.onNodeWithContentDescription("返回").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val expected36Px = dpToPx(36f)
        assertTrue("Pad AlbumBackButton should remain 36dp, got $backBounds", abs(backBounds.width - expected36Px) <= 2f)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_album_pad_1200.png", widthDp = 1200, heightDp = 800)
    }

    // -------------------------------------------------------------------------
    // Artist (C3 protection: Phone top, scrolled/collapsed, horizontal swipe, Pad)
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun artist_phone360_f15_c3Protection() {
        val detail = sampleArtistDetail(songCount = 25)
        var backClicks = 0
        setRouteHost(widthDp = 360, heightDp = 800, fontScale = 1.5f) {
            ArtistDetailScreen(
                detail = detail,
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onPlayQueue = { _, _ -> },
                onPlayPause = {},
                onSongActionRequest = {},
                onAlbumClick = {},
                onVideoClick = {},
                isFavorite = true,
                onFavoriteToggle = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Top state: Back & More share center Y, symmetric 16dp outer margins, 48dp touch targets
        val backBefore = assertPhoneBackButtonContract("返回")
        val moreBefore = compose.onNodeWithContentDescription("歌手更多操作").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val expected48Px = dpToPx(48f)
        val expected16Px = dpToPx(16f)
        val viewportWidthPx = dpToPx(360f)
        assertTrue("More touch target should be 48dp, got $moreBefore", abs(moreBefore.width - expected48Px) <= 2f && abs(moreBefore.height - expected48Px) <= 2f)
        assertTrue("More right margin should be 16dp, got ${viewportWidthPx - moreBefore.right}", abs((viewportWidthPx - moreBefore.right) - expected16Px) <= 2f)
        val backCenterY = (backBefore.top + backBefore.bottom) / 2f
        val moreCenterY = (moreBefore.top + moreBefore.bottom) / 2f
        assertTrue("Back and More center Y must align (back=$backCenterY, more=$moreCenterY)", abs(backCenterY - moreCenterY) <= 1f)
        compose.onAllNodesWithContentDescription("返回").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("歌手更多操作").assertCountEquals(1)
        saveScreenshot("routes_artist_phone_360_f15_top.png", widthDp = 360, heightDp = 800)

        // Horizontal swipe: Back, More, unique hero, unique 4 tabs remain horizontally fixed while only pager content changes
        val heroBefore = compose.onNodeWithTag("artist-shared-hero").fetchSemanticsNode().boundsInRoot
        val tabsBefore = compose.onNodeWithTag("artist-shared-tabs").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("artist-content-pager").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("专辑 01").assertIsDisplayed()
        assertEquals(backBefore, compose.onNodeWithContentDescription("返回").fetchSemanticsNode().boundsInRoot)
        assertEquals(moreBefore, compose.onNodeWithContentDescription("歌手更多操作").fetchSemanticsNode().boundsInRoot)
        assertEquals(heroBefore, compose.onNodeWithTag("artist-shared-hero").fetchSemanticsNode().boundsInRoot)
        assertEquals(tabsBefore, compose.onNodeWithTag("artist-shared-tabs").fetchSemanticsNode().boundsInRoot)
        compose.onAllNodesWithText("14266435 粉丝").assertCountEquals(1)
        saveScreenshot("routes_artist_phone_360_f15_swiped.png", widthDp = 360, heightDp = 800)

        // Return to Songs tab, verify More action notice while hero is expanded, then scroll to collapse hero
        compose.onNodeWithContentDescription("标签：歌曲").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("歌手更多操作").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("暂无更多可用操作").assertIsDisplayed()

        val verticalListMatcher = hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.onAllNodes(verticalListMatcher).onFirst().performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onAllNodes(verticalListMatcher).onFirst().performScrollToIndex(25)
        compose.waitForIdle()
        compose.onNodeWithText("歌曲 25").assertIsDisplayed()
        assertEquals(backBefore, compose.onNodeWithContentDescription("返回").fetchSemanticsNode().boundsInRoot)
        assertEquals(moreBefore, compose.onNodeWithContentDescription("歌手更多操作").fetchSemanticsNode().boundsInRoot)
        saveScreenshot("routes_artist_phone_360_f15_scrolled.png", widthDp = 360, heightDp = 800)

        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun artist_pad1200_preserved() {
        val detail = sampleArtistDetail(songCount = 12)
        var backClicks = 0
        setRouteHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            ArtistDetailScreen(
                detail = detail,
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onPlayQueue = { _, _ -> },
                onPlayPause = {},
                onSongActionRequest = {},
                onAlbumClick = {},
                onVideoClick = {},
                isFavorite = false,
                onFavoriteToggle = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onAllNodesWithText("林俊杰").onFirst().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_artist_pad_1200.png", widthDp = 1200, heightDp = 800)
    }

    // -------------------------------------------------------------------------
    // LocalEntityDetail & AlbumGridCard opt-in surface check
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun localEntityDetail_phone360_f15() {
        val detail = requireNotNull(FakeEntityDetailCatalog.localAlbum(FakeEntityDetailCatalog.LOCAL_ALBUM_NOVEMBER_CHOPIN))
        var backClicks = 0
        setRouteHost(widthDp = 360, heightDp = 800, fontScale = 1.5f) {
            LocalAlbumSongsScreen(
                detail = detail,
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onPlayQueue = { _, _ -> },
                onQueueNext = {},
                onPlayPause = {},
                onSongActionRequest = {},
                onVideoClick = {},
                onRemoveExternalTracks = { 0 },
                onDeleteDownloadTracks = { error("Unused") },
                modifier = Modifier.fillMaxSize(),
            )
        }
        assertPhoneBackButtonContract("返回本地音乐")
        compose.onNodeWithText(detail.title).assertIsDisplayed()
        compose.onNodeWithContentDescription("返回本地音乐").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot("routes_local_entity_phone_360_f15.png", widthDp = 360, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun albumGridCard_settingsGroupOptIn_rendersCleanlyWithoutBreakingDefault() {
        var optInClicks = 0
        var defaultClicks = 0
        setRouteHost(widthDp = 360, heightDp = 800, fontScale = 1.0f) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AlbumGridCard(
                    title = "十一月的萧邦",
                    subtitle = "周杰伦 · 6 首歌曲",
                    artworkUrl = null,
                    onClick = { optInClicks++ },
                    modifier = Modifier.weight(1f),
                    useSettingsGroupSurface = true,
                )
                AlbumGridCard(
                    title = "默认专辑卡",
                    subtitle = "林岚 · 10 首歌曲",
                    artworkUrl = null,
                    onClick = { defaultClicks++ },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        compose.onNodeWithText("十一月的萧邦").assertIsDisplayed().performClick()
        compose.onNodeWithText("默认专辑卡").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, optInClicks)
        assertEquals(1, defaultClicks)
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun runFavoritePhoneCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        fileName: String,
    ) {
        var selectedCollection by mutableStateOf(FavoriteCollectionSegment.Favorites)
        var selectedCategory by mutableStateOf(AccountFavoriteCategory.Songs)
        var backClicks = 0
        setRouteHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale) {
            Column(Modifier.fillMaxSize().background(Color(0xFFF8FCFF))) {
                PadFavoritesHeader(
                    selectedCollection = selectedCollection,
                    onCollectionSelected = { selectedCollection = it },
                    onBack = { backClicks++ },
                )
                AccountFavoriteCategoryTabs(
                    selected = selectedCategory,
                    onSelected = { selectedCategory = it },
                )
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(FakeMusicData.songs.take(6), key = Song::id) { song ->
                        androidx.compose.material3.Text(
                            text = "${song.title} · ${song.artist}",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
        val backBounds = assertPhoneBackButtonContract("返回")
        val favBounds = compose.onNodeWithText("收藏").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val purBounds = compose.onNodeWithText("已购").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertNonOverlappingHorizontally(backBounds, favBounds, "Favorite back vs 收藏 ($widthDp f$fontScale)")
        assertTrue(
            "Favorite 已购 right=${purBounds.right} should clear right 64dp slot at $widthDp f$fontScale",
            purBounds.right <= dpToPx(widthDp - 64f) + 2f,
        )
        compose.onNodeWithText("已购").performClick()
        compose.waitForIdle()
        assertEquals(FavoriteCollectionSegment.Purchased, selectedCollection)
        compose.onNodeWithText("收藏").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot(fileName, widthDp = widthDp, heightDp = heightDp)
    }

    private fun runRecentPhoneCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        fileName: String,
    ) {
        var backClicks = 0
        setRouteHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale) {
            RecentPlaybackScreen(
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onPlayQueue = { _, _ -> },
                onQueueNext = {},
                onPlayPause = {},
                onSongOverflow = { _, _ -> },
                downloadLibrary = emptyDownloadLibrary(),
                projection = sampleRecentProjection(),
                onPlaylistSelected = {},
                onRemoveHistoryEntries = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        val backBounds = assertPhoneBackButtonContract("返回我的")
        val titleBounds = compose.onNodeWithText("最近播放").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertNonOverlappingHorizontally(backBounds, titleBounds, "Recent back vs title ($widthDp f$fontScale)")
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot(fileName, widthDp = widthDp, heightDp = heightDp)
    }

    private fun runListeningRankPhoneCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        fileName: String,
    ) {
        var backClicks = 0
        setRouteHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale) {
            ListeningRankScreen(
                sessionState = AccountSessionState.LoggedIn,
                state = ListeningRankState.Content(sampleListeningRankSnapshot()),
                onLoadPeriod = {},
                playerState = samplePlayerState(),
                onBack = { backClicks++ },
                onLoginRequested = {},
                onPlayQueue = { _, _, _ -> },
                onPlayPause = {},
                onSongActionRequest = {},
                downloadLibrary = emptyDownloadLibrary(),
                onQueueNextEntries = {},
                onProviderNativeShare = {},
                onProviderNativeSongInformation = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        val backBounds = assertPhoneBackButtonContract("返回我的")
        val titleBounds = compose.onNodeWithText("我的听歌排行").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertNonOverlappingHorizontally(backBounds, titleBounds, "ListeningRank back vs title ($widthDp f$fontScale)")
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
        saveScreenshot(fileName, widthDp = widthDp, heightDp = heightDp)
    }

    private fun assertPhoneBackButtonContract(contentDescription: String): Rect {
        val bounds = compose.onNodeWithContentDescription(contentDescription)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val expected48Px = dpToPx(48f)
        val expected16Px = dpToPx(16f)
        assertTrue(
            "Back button '$contentDescription' must have 48dp touch width & height (expected=$expected48Px, actual=$bounds)",
            abs(bounds.width - expected48Px) <= 2f && abs(bounds.height - expected48Px) <= 2f,
        )
        assertTrue(
            "Back button '$contentDescription' must start at 16dp from safe left (expected=$expected16Px, actual=${bounds.left})",
            abs(bounds.left - expected16Px) <= 2f,
        )
        return bounds
    }

    private fun assertNonOverlappingHorizontally(left: Rect, right: Rect, label: String) {
        assertTrue(
            "$label: horizontal overlap detected (left=$left, right=$right)",
            left.right <= right.left + 1f,
        )
    }

    private fun dpToPx(dpValue: Float): Float = with(compose.density) { dpValue.dp.toPx() }

    private fun setRouteHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
                this.fontScale = fontScale
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                LocalMiniPlayerClearance provides if (widthDp < 600) {
                    if (fontScale >= 1.4f) 136.dp else 112.dp
                } else {
                    96.dp
                },
            ) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .size(widthDp.dp, heightDp.dp)
                            .background(Brush.verticalGradient(listOf(Color(0xFFF6FAFF), Color(0xFFEAF4FF)))),
                    ) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun saveScreenshot(fileName: String, widthDp: Int, heightDp: Int) {
        val full = compose.runOnIdle {
            val decorView = compose.activity.window.decorView
            val width = decorView.width.coerceAtLeast(1)
            val height = decorView.height.coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                decorView.draw(Canvas(bitmap))
            }
        }
        val cropW = with(compose.density) { widthDp.dp.toPx() }.roundToInt().coerceIn(1, full.width)
        val cropH = with(compose.density) { heightDp.dp.toPx() }.roundToInt().coerceIn(1, full.height)
        val cropped = Bitmap.createBitmap(full, 0, 0, cropW, cropH)
        full.recycle()

        val dir = File(SCREENSHOT_DIR)
        dir.mkdirs()
        val outFile = File(dir, fileName)
        outFile.outputStream().use { cropped.compress(Bitmap.CompressFormat.PNG, 100, it) }
        cropped.recycle()
        assertTrue("Screenshot missing or empty: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)
    }

    private fun samplePlayerState() = FakePlayerController(
        queue = FakeMusicData.songs,
        initialQueueIndex = 0,
        initialPositionMs = 45_000L,
        initiallyPlaying = true,
    ).state

    private fun sampleRecentProjection() = ProductionRecentPlaybackProjection(
        songs = FakeMusicData.songs.take(6).mapIndexed { index, song ->
            ProductionRecentSongEntry(
                key = "recent-$index-${song.id}",
                song = song,
                localAssetKey = null,
                lastPlayedSequence = 100L - index,
            )
        },
    )

    private fun sampleListeningRankSnapshot(): ListeningRankSnapshot {
        val account = AccountIdentity(AccountProvider.KUGOU, "rank-routes-test")
        return ListeningRankSnapshot(
            accountIdentity = account,
            sessionGeneration = SessionGeneration(1),
            period = ProviderListeningRankPeriod.RecentWeek,
            entries = (1..4).map { index ->
                ProviderListeningRankEntry(
                    ordinal = index,
                    title = "排行曲目 $index",
                    artist = "林屿",
                    album = "蓝色时刻",
                    durationMs = 238_000L,
                    hash = "hash-$index",
                    quality = AudioQuality.HighQuality,
                    artworkUrl = null,
                    providerAlbumAudioId = "10$index",
                    providerAudioId = "20$index",
                    providerAlbumId = "30$index",
                    canonicalSong = null,
                )
            },
            accountPlayTotal = 128L,
            dataDate = "2026-11-25",
        )
    }

    private fun sampleArtistDetail(songCount: Int): ArtistDetail {
        val songs = (1..songCount).map { index ->
            Song(
                id = "song-$index",
                hash = "hash-$index",
                title = "歌曲 ${index.toString().padStart(2, '0')}",
                artist = "林俊杰",
                album = "第 ${((index - 1) / 5) + 1} 张专辑",
                artworkUrl = null,
                durationMs = 215_000L + index * 1000L,
                quality = AudioQuality.SuperQuality,
                playbackAccess = PlaybackAccess.Free,
                artistRef = ArtistRef("remote_kugou_artist_6539", "林俊杰"),
            )
        }
        val albums = (1..6).map { index ->
            ArtistAlbumSummary(
                id = "album-$index",
                title = "专辑 ${index.toString().padStart(2, '0')}",
                year = "${2018 + index}",
                artistName = "林俊杰",
            )
        }
        val videos = (1..3).map { index ->
            VideoEntity(
                id = "video-$index",
                title = "MV ${index.toString().padStart(2, '0')}",
                artist = "林俊杰",
                album = "专辑 0$index",
                durationMs = 240_000L,
                artworkIdentity = "mv-$index",
                availableQualities = listOf(VideoQuality.P1080, VideoQuality.P720),
            )
        }
        return ArtistDetail(
            id = "remote_kugou_artist_6539",
            name = "林俊杰",
            followerLabel = "14266435 粉丝",
            descriptor = "新加坡华语流行男歌手、词曲创作者",
            songs = songs,
            albums = albums,
            videos = videos,
            introduction = "林俊杰，新加坡华语流行乐男歌手、音乐制作人。",
            followerCount = 14_266_435L,
            sourceSongCount = 1822,
            sourceAlbumCount = 48,
            sourceMvCount = 120,
            videosDeferred = false,
        )
    }

    private fun emptyDownloadLibrary(): ProductionDownloadLibrary = Proxy.newProxyInstance(
        ProductionDownloadLibrary::class.java.classLoader,
        arrayOf(ProductionDownloadLibrary::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getDownloadedTracks", "getDownloadedVideos", "getActiveDownloads" -> emptyList<Any>()
            "isRootReady" -> true
            "planDownloads" -> {
                @Suppress("UNCHECKED_CAST")
                val selected = (args?.firstOrNull() as? Collection<Song>)?.toList().orEmpty()
                ManagedDownloadPlan(
                    selectedSongs = selected,
                    alreadyDownloadedSongs = emptyList(),
                    activeSongs = emptyList(),
                    deletingSongs = emptyList(),
                    pausedSongs = emptyList(),
                    failedSongs = emptyList(),
                    deleteFailedSongs = emptyList(),
                    missingSongs = selected,
                    unverifiedSongs = emptyList(),
                    eligibleMissingSongs = selected,
                    unavailableSongs = emptyList(),
                    isRootReady = true,
                )
            }
            "hashCode" -> 0
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "EmptyRoutesDownloadLibrary"
            else -> error("Unexpected download library access: ${method.name}")
        }
    } as ProductionDownloadLibrary

    private companion object {
        const val SCREENSHOT_DIR = "build/reports/fifth-batch-ui-c/screenshots"
    }
}
