package com.wenking.samoyedmusic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.softMaterialSpec
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.navigation.TopLevelNavigation
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.favorite.FavoriteCollectionSegment
import com.wenking.samoyedmusic.feature.favorite.PadFavoritesHeader
import com.wenking.samoyedmusic.feature.favorite.PadSongListToolbar
import com.wenking.samoyedmusic.feature.library.LibraryScreen
import com.wenking.samoyedmusic.feature.library.MyMusicSummaryProjection
import com.wenking.samoyedmusic.feature.library.components.PadLibrarySegmentedControl
import com.wenking.samoyedmusic.feature.player.StandardPlayerControls
import com.wenking.samoyedmusic.feature.player.StandardPlayerProgress
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeBackground
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeBottomActions
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeFavoriteButton
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeProgressBar
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeTransportControls
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackMode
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
@Config(sdk = [35])
class NativeComposeMaterialR1Test {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun materialSpecHierarchy_enforcesStrictP1AndP4ReliefAndBorderContrast() {
        val myProminent = softMaterialSpec(SoftMaterialLevel.MyCardProminent)
        val myModerate = softMaterialSpec(SoftMaterialLevel.MyBarModerate)
        val myModerateOverlay = softMaterialSpec(SoftMaterialLevel.MyBarModerate, translucentOverlay = true)
        val mySubtle = softMaterialSpec(SoftMaterialLevel.MySectionSubtle)

        assertTrue(myProminent.shadowAlpha > myModerate.shadowAlpha)
        assertTrue(myModerate.shadowAlpha > mySubtle.shadowAlpha)
        assertTrue(myProminent.shadowAlpha > myModerateOverlay.shadowAlpha)
        assertTrue(myModerateOverlay.shadowAlpha > mySubtle.shadowAlpha)
        assertTrue(myProminent.shadowBlur > myModerate.shadowBlur)
        assertTrue(myModerate.shadowBlur > mySubtle.shadowBlur)
        assertTrue(myProminent.shadowOffsetY > myModerate.shadowOffsetY)
        assertTrue(myModerate.shadowOffsetY > mySubtle.shadowOffsetY)
        assertTrue(myProminent.contactShadowAlpha > myModerate.contactShadowAlpha)
        assertTrue(myModerate.contactShadowAlpha > mySubtle.contactShadowAlpha)
        assertTrue(myProminent.borderWidth > myModerate.borderWidth)
        assertTrue(myModerate.borderWidth > mySubtle.borderWidth)
        assertTrue(myProminent.rimBottomRight.alpha > myModerate.rimBottomRight.alpha)
        assertTrue(myModerate.rimBottomRight.alpha > mySubtle.rimBottomRight.alpha)
        assertTrue(myProminent.sheenAlpha > myModerate.sheenAlpha)
        assertTrue(myModerate.sheenAlpha > mySubtle.sheenAlpha)

        val playerPrimary = softMaterialSpec(SoftMaterialLevel.PlayerPrimaryCircle, translucentOverlay = true)
        val playerSecondary = softMaterialSpec(SoftMaterialLevel.PlayerSecondaryCircle, translucentOverlay = true)
        val controlCircleOverlay = softMaterialSpec(SoftMaterialLevel.ControlCircle, translucentOverlay = true)
        val controlCircleSolid = softMaterialSpec(SoftMaterialLevel.ControlCircle, translucentOverlay = false)

        assertTrue(playerPrimary.shadowAlpha > playerSecondary.shadowAlpha)
        assertTrue(playerSecondary.shadowAlpha > controlCircleOverlay.shadowAlpha)
        assertTrue(playerSecondary.shadowAlpha > controlCircleSolid.shadowAlpha)
        assertTrue(playerPrimary.shadowBlur > playerSecondary.shadowBlur)
        assertTrue(playerSecondary.shadowBlur > controlCircleOverlay.shadowBlur)
        assertTrue(playerPrimary.shadowOffsetY > playerSecondary.shadowOffsetY)
        assertTrue(playerSecondary.shadowOffsetY > controlCircleOverlay.shadowOffsetY)
        assertTrue(playerPrimary.contactShadowAlpha > playerSecondary.contactShadowAlpha)
        assertTrue(playerSecondary.contactShadowAlpha > controlCircleOverlay.contactShadowAlpha)
        assertTrue(playerPrimary.borderWidth > playerSecondary.borderWidth)
        assertTrue(playerSecondary.borderWidth > controlCircleOverlay.borderWidth)
        assertTrue(playerPrimary.rimBottomRight.alpha > playerSecondary.rimBottomRight.alpha)
        assertTrue(playerSecondary.rimBottomRight.alpha > controlCircleOverlay.rimBottomRight.alpha)
        assertTrue(playerSecondary.rimBottomRight.alpha > controlCircleSolid.rimBottomRight.alpha)
        assertTrue(playerPrimary.sheenAlpha > playerSecondary.sheenAlpha)
        assertTrue(playerSecondary.sheenAlpha > controlCircleOverlay.sheenAlpha)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun padFavoritesHeaderAndToolbar_rendersToNativeBitmapAndPreservesCallbacks() {
        var selectedCollection by mutableStateOf(FavoriteCollectionSegment.Favorites)
        var backClicks = 0
        var playAllClicks = 0
        var searchClicks = 0
        var sortClicks = 0
        var manageClicks = 0

        compose.setContent {
            KugouConceptTheme {
                Column(
                    modifier = Modifier
                        .size(1200.dp, 800.dp)
                        .background(Color(0xFFF8FCFF))
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PadFavoritesHeader(
                        selectedCollection = selectedCollection,
                        onCollectionSelected = { selectedCollection = it },
                        onBack = { backClicks++ },
                    )
                    PadSongListToolbar(
                        songCount = 12,
                        playAllEnabled = true,
                        manageEnabled = true,
                        onPlayAll = { playAllClicks++ },
                        onSearchClick = { searchClicks++ },
                        onSortClick = { sortClicks++ },
                        onManageClick = { manageClicks++ },
                        sortExpanded = false,
                        sortPickerContent = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        assertDrawsToNativeBitmap()

        compose.onNodeWithText(FavoriteCollectionSegment.Favorites.label).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText(FavoriteCollectionSegment.Purchased.label).assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithText("12首歌曲").assertIsDisplayed()

        compose.onNodeWithText(FavoriteCollectionSegment.Purchased.label).performClick()
        compose.waitForIdle()
        assertEquals(FavoriteCollectionSegment.Purchased, selectedCollection)
        compose.onNodeWithText(FavoriteCollectionSegment.Purchased.label).assertIsSelected()
        compose.onNodeWithText(FavoriteCollectionSegment.Favorites.label).assertIsNotSelected()
        assertDrawsToNativeBitmap()

        compose.onNodeWithText(FavoriteCollectionSegment.Favorites.label).performClick()
        compose.waitForIdle()
        assertEquals(FavoriteCollectionSegment.Favorites, selectedCollection)

        compose.onNodeWithText("播放全部").assertIsDisplayed().performClick()
        compose.onNodeWithText("搜索").assertIsDisplayed().performClick()
        compose.onNodeWithText("排序").assertIsDisplayed().performClick()
        compose.onNodeWithText("管理").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertEquals(1, playAllClicks)
        assertEquals(1, searchClicks)
        assertEquals(1, sortClicks)
        assertEquals(1, manageClicks)
        assertEquals(0, backClicks)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun padLibrarySegmentedControlRaisedMaterial_rendersToNativeBitmapAndPreservesSelection() {
        val options = listOf("全部歌曲", "无损音质")
        var selected by mutableStateOf(options.first())

        compose.setContent {
            KugouConceptTheme {
                Box(
                    modifier = Modifier
                        .size(1200.dp, 800.dp)
                        .background(Color(0xFFF8FCFF))
                        .padding(24.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    PadLibrarySegmentedControl(
                        items = options,
                        selected = selected,
                        label = { it },
                        onSelected = { selected = it },
                        raisedMaterial = true,
                    )
                }
            }
        }
        compose.waitForIdle()
        assertDrawsToNativeBitmap()

        compose.onNodeWithText("全部歌曲").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("无损音质").assertIsDisplayed().assertIsNotSelected().performClick()
        compose.waitForIdle()

        assertEquals("无损音质", selected)
        compose.onNodeWithText("无损音质").assertIsSelected()
        compose.onNodeWithText("全部歌曲").assertIsNotSelected()
        assertDrawsToNativeBitmap()
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun padNativePlayerControls_rendersToNativeBitmapAndCyclesFavoriteAndPlaybackMode() {
        val controller = FakePlayerController(
            queue = sampleQueue(),
            initialQueueIndex = 1,
            initialPositionMs = 40_000L,
            initiallyPlaying = true,
        )
        var favoriteMembership by mutableStateOf(AccountFavoriteMembership.NotFavorite)
        val seeks = mutableListOf<Long>()

        compose.setContent {
            KugouConceptTheme {
                Column(
                    modifier = Modifier
                        .size(1200.dp, 800.dp)
                        .background(Color(0xFFEEF4FB))
                        .padding(horizontal = 48.dp, vertical = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StandardPlayerProgress(
                        state = controller.state,
                        onSeek = { seeks += it },
                    )
                    StandardPlayerControls(
                        state = controller.state,
                        favoriteMembership = favoriteMembership,
                        favoriteEnabled = true,
                        onRepeat = { controller.cyclePlaybackMode() },
                        onPrevious = { controller.playPrevious() },
                        onPlayPause = { controller.togglePlayPause() },
                        onNext = { controller.playNext() },
                        onFavorite = {
                            favoriteMembership = if (favoriteMembership == AccountFavoriteMembership.Favorite) {
                                AccountFavoriteMembership.NotFavorite
                            } else {
                                AccountFavoriteMembership.Favorite
                            }
                        },
                        onQueue = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        assertDrawsToNativeBitmap()

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertIsDisplayed()
        compose.onNodeWithText("0:40").assertIsDisplayed()
        compose.onNodeWithText("3:20").assertIsDisplayed()

        // Favorite ON/OFF semantics toggling
        compose.onNodeWithContentDescription("收藏")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsNotSelected()
            .performClick()
        compose.waitForIdle()
        assertEquals(AccountFavoriteMembership.Favorite, favoriteMembership)

        compose.onNodeWithContentDescription("取消收藏")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsSelected()
            .performClick()
        compose.waitForIdle()
        assertEquals(AccountFavoriteMembership.NotFavorite, favoriteMembership)
        compose.onNodeWithContentDescription("收藏").assertIsNotSelected()

        // PlaybackMode 3-state cycling: Sequential -> Shuffle -> SingleRepeat ("1") -> Sequential
        assertPlaybackModeSemantics(PlaybackMode.Sequential, expectsSingleBadge = false)

        compose.onNodeWithContentDescription("切换播放模式").performClick()
        compose.waitForIdle()
        assertEquals(PlaybackMode.Shuffle, controller.state.playbackMode)
        assertPlaybackModeSemantics(PlaybackMode.Shuffle, expectsSingleBadge = false)

        compose.onNodeWithContentDescription("切换播放模式").performClick()
        compose.waitForIdle()
        assertEquals(PlaybackMode.SingleRepeat, controller.state.playbackMode)
        assertPlaybackModeSemantics(PlaybackMode.SingleRepeat, expectsSingleBadge = true)
        assertDrawsToNativeBitmap()

        compose.onNodeWithContentDescription("切换播放模式").performClick()
        compose.waitForIdle()
        assertEquals(PlaybackMode.Sequential, controller.state.playbackMode)
        assertPlaybackModeSemantics(PlaybackMode.Sequential, expectsSingleBadge = false)

        compose.onNodeWithContentDescription("暂停").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        assertTrue(seeks.isEmpty())
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneNativePlayerComponents_renderToNativeBitmapAndVerifyFavoriteModeAndSeekCommit() {
        val controller = FakePlayerController(
            queue = sampleQueue(),
            initialQueueIndex = 1,
            initialPositionMs = 40_000L,
            initiallyPlaying = true,
        )
        var favoriteMembership by mutableStateOf(AccountFavoriteMembership.NotFavorite)
        val seeks = mutableListOf<Long>()
        var commentsClicks = 0
        var queueClicks = 0

        compose.setContent {
            KugouConceptTheme {
                PhoneNativeBackground(
                    modifier = Modifier.size(393.dp, 852.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PhoneNativeFavoriteButton(
                            favoriteMembership = favoriteMembership,
                            enabled = true,
                            onFavorite = {
                                favoriteMembership = if (favoriteMembership == AccountFavoriteMembership.Favorite) {
                                    AccountFavoriteMembership.NotFavorite
                                } else {
                                    AccountFavoriteMembership.Favorite
                                }
                            },
                        )
                        PhoneNativeProgressBar(
                            state = controller.state,
                            onSeek = { target ->
                                seeks += target
                                controller.seekTo(target)
                            },
                        )
                        PhoneNativeTransportControls(
                            state = controller.state,
                            onPrevious = {},
                            onPlayPause = { controller.togglePlayPause() },
                            onNext = {},
                        )
                        PhoneNativeBottomActions(
                            state = controller.state,
                            commentsEnabled = true,
                            onRepeat = { controller.cyclePlaybackMode() },
                            onComments = { commentsClicks++ },
                            onQueue = { queueClicks++ },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        assertDrawsToNativeBitmap()

        // Favorite ON/OFF semantics toggling on Phone Native
        compose.onNodeWithContentDescription("收藏")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsNotSelected()
            .performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("取消收藏")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsSelected()
            .performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("收藏").assertIsNotSelected()

        // PlaybackMode 3-state cycling on PhoneNativeBottomActions
        assertPlaybackModeSemantics(PlaybackMode.Sequential, expectsSingleBadge = false)

        compose.onNodeWithContentDescription("切换播放模式").performClick()
        compose.waitForIdle()
        assertPlaybackModeSemantics(PlaybackMode.Shuffle, expectsSingleBadge = false)

        compose.onNodeWithContentDescription("切换播放模式").performClick()
        compose.waitForIdle()
        assertPlaybackModeSemantics(PlaybackMode.SingleRepeat, expectsSingleBadge = true)
        assertDrawsToNativeBitmap()

        compose.onNodeWithContentDescription("切换播放模式").performClick()
        compose.waitForIdle()
        assertPlaybackModeSemantics(PlaybackMode.Sequential, expectsSingleBadge = false)

        // Transport controls + bottom actions render & react cleanly
        compose.onNodeWithContentDescription("上一首").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一首").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()

        compose.onNodeWithContentDescription("评论").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed().performClick()
        assertEquals(1, commentsClicks)
        assertEquals(1, queueClicks)

        // PhoneNativeProgressBar ProgressBarRangeInfo semantics + drag preview single commit on up()
        val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        slider.assertIsDisplayed()
        val initialRange = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0f, initialRange.range.start, 0.001f)
        assertEquals(1f, initialRange.range.endInclusive, 0.001f)
        assertEquals(0.20f, initialRange.current, 0.02f)
        compose.onNodeWithText("0:40").assertIsDisplayed()
        compose.onNodeWithText("3:20").assertIsDisplayed()

        slider.performTouchInput {
            down(Offset(width * 0.20f, centerY))
            moveTo(Offset(width * 0.75f, centerY))
        }
        compose.waitForIdle()

        assertTrue("Drag preview must not fire onSeek before release", seeks.isEmpty())
        val previewRange = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertTrue("Drag preview should advance ProgressBarRangeInfo", previewRange.current > 0.50f)
        compose.onNodeWithText("0:40").assertDoesNotExist()

        slider.performTouchInput { up() }
        compose.waitForIdle()

        assertEquals("Release must commit exactly one seek target", 1, seeks.size)
        val committedMs = seeks.single()
        assertTrue("Committed seek ($committedMs ms) must reflect dragged position", committedMs in 100_000L..200_000L)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun myLibraryScreenLoggedInAndTopNav_rendersToNativeBitmapAndRoutesClicks() {
        var profileClicks = 0
        val routedEntries = mutableListOf<AppDestination>()
        var listeningRankClicks = 0
        var searchClicks = 0
        var settingsClicks = 0

        compose.setContent {
            KugouConceptTheme {
                Column(modifier = Modifier.size(1200.dp, 800.dp)) {
                    TopLevelNavigation(
                        currentDestination = AppDestination.Library,
                        onDestinationSelected = {},
                        onSearch = { searchClicks++ },
                        onRecognition = {},
                        onSettings = { settingsClicks++ },
                    )
                    LibraryScreen(
                        sessionState = AccountSessionState.LoggedIn,
                        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "10086"),
                        musicSummary = MyMusicSummaryProjection(
                            favoriteSongCount = 12,
                            recentSongCount = 8,
                            localTrackCount = 4,
                            cloudUploadedCount = 3,
                        ),
                        ownedPlaylists = FakePlaylistCatalog.personalPlaylists,
                        onProfileClick = { profileClicks++ },
                        onMusicEntryClick = { routedEntries += it },
                        onListeningRankClick = { listeningRankClicks++ },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            }
        }
        compose.waitForIdle()
        assertDrawsToNativeBitmap()

        compose.onNodeWithContentDescription("搜索").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("设置").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("打开个人主页").assertIsDisplayed().performClick()
        compose.onNodeWithText("收藏").assertIsDisplayed().performClick()
        compose.onNodeWithText("12").assertIsDisplayed()
        compose.onNodeWithText("最近").assertIsDisplayed()
        compose.onNodeWithText("本地").assertIsDisplayed()
        compose.onNodeWithText("云盘").assertIsDisplayed()
        compose.onNodeWithText("我的听歌排行").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertEquals(1, searchClicks)
        assertEquals(1, settingsClicks)
        assertEquals(1, profileClicks)
        assertEquals(listOf(AppDestination.Favorites), routedEntries)
        assertEquals(1, listeningRankClicks)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun myLibraryScreenLoggedOutPhone_rendersReliefGatesAndTriggersLogin() {
        val loginRequests = mutableListOf<LoginRequest>()

        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    LibraryScreen(
                        sessionState = AccountSessionState.LoggedOut,
                        accountIdentity = null,
                        musicSummary = MyMusicSummaryProjection(
                            favoriteSongCount = null,
                            recentSongCount = 2,
                            localTrackCount = 1,
                            cloudUploadedCount = null,
                        ),
                        onLoginRequested = { loginRequests += it },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        compose.waitForIdle()
        assertDrawsToNativeBitmap()

        compose.onAllNodesWithText("登录酷狗账号").onFirst().assertIsDisplayed()
        compose.onNodeWithText("我的听歌排行").assertIsDisplayed()
        compose.onNodeWithText("未登录").assertIsDisplayed()
        compose.onNodeWithContentDescription("登录酷狗账号，未登录").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertEquals(1, loginRequests.size)
    }

    private fun assertPlaybackModeSemantics(
        expectedMode: PlaybackMode,
        expectsSingleBadge: Boolean,
    ) {
        compose.onNodeWithContentDescription("切换播放模式")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedMode.displayLabel))
        if (expectsSingleBadge) {
            compose.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        } else {
            compose.onNodeWithText("1", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    private fun assertDrawsToNativeBitmap() {
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            assertTrue("Compose view width must be positive", view.width > 0)
            assertTrue("Compose view height must be positive", view.height > 0)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                assertEquals(view.width, bitmap.width)
                assertEquals(view.height, bitmap.height)
                var hasNonZeroPixel = false
                var y = 0
                while (y < bitmap.height && !hasNonZeroPixel) {
                    var x = 0
                    while (x < bitmap.width) {
                        if (bitmap.getPixel(x, y) != 0) {
                            hasNonZeroPixel = true
                            break
                        }
                        x += 32
                    }
                    y += 32
                }
                assertTrue("Rendered native bitmap should contain drawn pixels", hasNonZeroPixel)
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun findComposeView(view: View): View? {
        if (view.javaClass.simpleName == "AndroidComposeView") return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findComposeView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun sampleQueue(): List<Song> = listOf(
        Song(
            id = "r1-song-1",
            hash = "11111111111111111111111111111111",
            title = "风经过的地方",
            artist = "林屿",
            album = "蓝色时刻",
            artworkUrl = null,
            durationMs = 238_000L,
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Free,
        ),
        Song(
            id = "r1-song-2",
            hash = "22222222222222222222222222222222",
            title = "夜航",
            artist = "周末信号",
            album = "微光电台",
            artworkUrl = null,
            durationMs = 200_000L,
            quality = AudioQuality.SuperQuality,
            playbackAccess = PlaybackAccess.VipRequired,
        ),
        Song(
            id = "r1-song-3",
            hash = "33333333333333333333333333333333",
            title = "白色海岸线",
            artist = "北纬二十二度",
            album = null,
            artworkUrl = null,
            durationMs = 204_000L,
            quality = AudioQuality.HiRes,
            playbackAccess = PlaybackAccess.Free,
        ),
    )
}
