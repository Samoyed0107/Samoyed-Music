package com.wenking.samoyedmusic.feature.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.cloud.CloudUploadAdmissionResult
import com.wenking.samoyedmusic.feature.cloud.CloudUploadPickerScreen
import com.wenking.samoyedmusic.feature.cloud.Stage1CloudLibraryState
import com.wenking.samoyedmusic.feature.discover.DiscoverPlaylistRecommendation
import com.wenking.samoyedmusic.feature.discover.DiscoverPlaylistRecommendationState
import com.wenking.samoyedmusic.feature.discover.PlaylistRecommendationScreen
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.localmusic.LocalAudioAssetCapability
import com.wenking.samoyedmusic.feature.localmusic.LocalBackingFileAvailability
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.search.SearchRemoteVideoStatus
import com.wenking.samoyedmusic.feature.search.SearchScaffold
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.shouldShowMiniPlayer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class FloatingMiniPlayerLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val player = FakePlayerController(queue = FakeMusicData.songs)
    private lateinit var view: View

    @Test
    @Config(qualifiers = "w360dp-h740dp-mdpi")
    fun recommendationRowsScrollBehindMiniOn360dpPhone() = recommendation(1f, "phone_360_f10")

    @Test
    @Config(qualifiers = "w393dp-h820dp-mdpi")
    fun recommendationRowsScrollBehindMiniAtMediumFontScale() = recommendation(1.3f, "phone_393_f13")

    @Test
    @Config(qualifiers = "w430dp-h840dp-mdpi")
    fun recommendationRowsScrollBehindMiniAtLargeFontScale() = recommendation(1.6f, "phone_430_f16")

    @Test
    @Config(qualifiers = "w768dp-h680dp-mdpi")
    fun recommendationRowsScrollBehindStackedMiniOnPad() = recommendation(1f, "pad_768_f10")

    @Test
    @Config(qualifiers = "w1200dp-h790dp-mdpi")
    fun recommendationRowsScrollBehindSingleRowMiniOnPad() = recommendation(1f, "pad_1200_f10")

    @Test
    @Config(qualifiers = "w700dp-h320dp-land-mdpi")
    fun recommendationLastRowClearsMiniInShortLandscape() = recommendation(1.3f, "short_landscape_700_f13")

    @Test
    @Config(qualifiers = "w393dp-h360dp-mdpi")
    fun recommendationLastRowClearsMiniInShortSplitWindow() = recommendation(1.6f, "short_split_393_f16")

    @Test
    @Config(qualifiers = "w360dp-h670dp-mdpi")
    fun cloudFooterReceivesATouchAndLastCandidateClearsBothOverlays() =
        cloudUpload("cloud_upload_last_row_360_f16")

    @Test
    @Config(qualifiers = "w700dp-h320dp-land-mdpi")
    fun shortLandscapeCloudFooterAndWholeLastRowRemainReachable() =
        cloudUpload("cloud_upload_last_row_700_short_f16", navigationInset = 24)

    private fun cloudUpload(screenshot: String, navigationInset: Int = 0) {
        val library = Stage1CloudLibraryState(emptyList())
        library.openProductionUploadPicker((0 until ITEM_COUNT).map { index ->
            LocalExternalTrack(
                id = "fixture-$index",
                title = "本地音频 $index",
                artist = "上传测试",
                album = "专辑",
                durationMs = 180_000L,
                quality = AudioQuality.HighQuality,
                artworkStyle = LocalArtworkStyle.Missing,
                format = "MP3",
                fileSizeLabel = if (index % 2 == 0) "10 MB" else "",
                addedTimeLabel = "今天",
                localLocation = "Music/fixture-$index.mp3",
                audioAssetCapability = LocalAudioAssetCapability(
                    LocalBackingFileAvailability.Available,
                    sizeBytes = if (index % 2 == 0) 10_000_000L else null,
                ),
            )
        }, preselectAllEligible = true)
        var submittedCount = 0
        setHost(1.6f) {
            FloatingMiniPlayerLayout(true, false, false, false, true, mini = { Mini() }) { _, _ ->
                CloudUploadPickerScreen(
                    sessionState = AccountSessionState.LoggedIn,
                    pickerStateOwner = library,
                    onLogin = {},
                    onCancel = {},
                    onSubmit = { candidates ->
                        submittedCount = candidates.size
                        CloudUploadAdmissionResult.Admitted(listOf("local-test"))
                    },
                    onAdmitted = {},
                )
            }
        }
        if (navigationInset > 0) dispatchNavigationInset(navigationInset)
        val confirm = compose.onNode(hasClickAction() and hasText("上传到云盘 ($ITEM_COUNT)"))
        val miniTop = mini().bounds().top
        val viewport = compose.onNode(hasScrollAction())
        assertTrue("Cloud viewport runs behind both overlays", viewport.bounds().bottom > miniTop)
        viewport.performScrollToIndex(ITEM_COUNT + 4)
        val last = compose.onNode(hasContentDescription("本地音频 29，可选择"))
        last.assertIsDisplayed()
        val button = confirm.bounds()
        val lastRow = last.bounds()
        assertTrue("whole last candidate is visible: " + lastRow, lastRow.height >= 55f)
        assertTrue("last candidate clears footer", lastRow.bottom < button.top)
        assertTrue("footer clears Mini", button.bottom < miniTop)
        assertTrue("footer stays near Mini: button=$button, Mini top=$miniTop", miniTop - button.bottom < 100f)
        assertTrue("Footer-to-row gap is small: button=$button, row=$lastRow, Mini top=$miniTop",
            button.top - lastRow.bottom < 76f)
        capture(screenshot)
        confirm.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(ITEM_COUNT, submittedCount) }
    }

    @Test
    @Config(qualifiers = "w430dp-h740dp-mdpi")
    fun safeInsetMeasuredOnceAcrossImeHideAndSplitResize() {
        val narrow = mutableStateOf(false)
        val route = AppDestination.Search
        setHost(1f) {
            Box(Modifier.width(if (narrow.value) 360.dp else 430.dp)) {
                FloatingMiniPlayerLayout(
                    visible = shouldShowMiniPlayer(route.route, route, WindowInsets.ime.getBottom(LocalDensity.current) > 0),
                    videoMotion = false,
                    edgeToEdge = false,
                    commentsAboveMini = false,
                    scrollBehind = false,
                    mini = { Mini() },
                ) { _, viewportClearance ->
                    Box(Modifier.fillMaxSize().testTag("safe-viewport")) {
                        Box(Modifier.fillMaxSize().padding(bottom = viewportClearance).testTag("reserved"))
                    }
                }
            }
        }
        dispatchNavigationInset(24)
        val rootBottom = compose.onNodeWithTag("frame").bounds().bottom
        val safe = compose.onNodeWithTag("safe-viewport")
        val reserved = compose.onNodeWithTag("reserved")
        assertEquals(24f, rootBottom - safe.bounds().bottom, 1f)
        assertEquals(6f, mini().bounds().top - reserved.bounds().bottom, 1f)
        val originalWidth = mini().bounds().width

        compose.runOnIdle { narrow.value = true }
        dispatchNavigationInset(48, imeBottom = 240)
        mini().assertDoesNotExist()
        assertEquals(240f, rootBottom - safe.bounds().bottom, 1f)
        assertEquals(safe.bounds().bottom, reserved.bounds().bottom, 1f)

        dispatchNavigationInset(48)
        assertEquals(48f, rootBottom - safe.bounds().bottom, 1f)
        assertTrue(mini().bounds().width < originalWidth)
        assertEquals(6f, mini().bounds().top - reserved.bounds().bottom, 1f)
        assertEquals(14f, safe.bounds().bottom - mini().bounds().bottom, 1f)
    }

    @Test
    @Config(qualifiers = "w393dp-h740dp-mdpi")
    fun overlayOrderRoutesTouchesAndBackWithoutAFullScreenMiniHitLayer() {
        val comments = mutableStateOf(false)
        val queue = mutableStateOf(false)
        var pageTouches = 0
        var miniTouches = 0
        var commentsTouches = 0
        var queueTouches = 0
        setHost(1f) {
            Box(Modifier.fillMaxSize()) {
                FloatingMiniPlayerLayout(true, false, false, comments.value, true, mini = {
                    Mini(onOpen = { miniTouches++ })
                }) { _, _ ->
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.align(Alignment.BottomStart).size(12.dp, 160.dp)
                            .clickable { pageTouches++ }.testTag("edge"))
                        if (comments.value) {
                            BackHandler { comments.value = false }
                            Box(Modifier.fillMaxSize().clickable { commentsTouches++ })
                        }
                    }
                }
                if (queue.value) {
                    BackHandler { queue.value = false }
                    Box(Modifier.fillMaxSize().clickable { queueTouches++ })
                }
            }
        }
        compose.onNodeWithTag("edge").performTouchInput { click(center) }
        val miniPoint = mini().bounds().let { Offset(it.left + 76f, it.top + 26f) }
        val frame = compose.onNodeWithTag("frame")
        frame.performTouchInput { click(miniPoint) }
        compose.runOnIdle {
            assertEquals(1, pageTouches)
            assertEquals(1, miniTouches)
            comments.value = true
        }
        frame.performTouchInput { click(miniPoint) }
        compose.runOnIdle {
            assertEquals(1, commentsTouches)
            queue.value = true
        }
        frame.performTouchInput { click(miniPoint) }
        compose.runOnIdle {
            assertEquals(1, queueTouches)
            compose.activity.onBackPressedDispatcher.onBackPressed()
            assertTrue(comments.value && !queue.value)
        }
        compose.runOnIdle {
            compose.activity.onBackPressedDispatcher.onBackPressed()
            assertTrue(!comments.value)
        }
        frame.performTouchInput { click(miniPoint) }
        compose.runOnIdle { assertEquals(2, miniTouches) }
    }

    @Test
    fun registeredUploadManagerRouteUsesScrollBehind() {
        val destination = AppDestination.PrivateMusicCloudUploads
        val resolved = AppDestination.fromRoute(destination.route)
        assertEquals(destination, resolved)
        assertTrue(usesMiniPlayerScrollBehind(resolved))
        assertTrue(shouldShowMiniPlayer(destination.route, resolved, false))
    }

    @Test
    @Config(qualifiers = "w393dp-h320dp-mdpi")
    fun searchErrorRetryStaysTouchableInShortLargeFontWindow() {
        var retries = 0
        setHost(1.6f) {
            FloatingMiniPlayerLayout(true, false, false, false, true, mini = { Mini() }) { _, _ ->
                SearchScaffold(
                    query = "MV",
                    onQueryChange = {},
                    onClearQuery = {},
                    onBack = {},
                    onCancel = {},
                ) {
                    SearchRemoteVideoStatus("搜索失败，请稍后重试", Modifier.weight(1f)) { retries++ }
                }
            }
        }
        val retry = compose.onNode(hasText("重试") and hasClickAction())
        assertTrue(retry.bounds().bottom <= mini().bounds().top)
        retry.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, retries) }
    }

    private fun recommendation(fontScale: Float, file: String) {
        val route = AppDestination.DiscoverPlaylistRecommendations
        val items = (0 until ITEM_COUNT).map { index ->
            DiscoverPlaylistRecommendation(
                playlist = PlaylistSummary(
                    "playlist-$index", "推荐歌单 $index", 3, null, PlaylistOrigin.DiscoverRecommendation,
                ),
                artworkUrl = null,
                creatorName = "Samoyed Music",
                creatorId = null,
                playCount = null,
            )
        }
        setHost(fontScale) {
            FloatingMiniPlayerLayout(
                visible = shouldShowMiniPlayer(route.route, route, false),
                videoMotion = false,
                edgeToEdge = false,
                commentsAboveMini = false,
                scrollBehind = usesMiniPlayerScrollBehind(route),
                mini = { Mini() },
            ) { _, clearance ->
                PlaylistRecommendationScreen(
                    onBack = {},
                    onPlaylistClick = {},
                    recommendationState = DiscoverPlaylistRecommendationState.Content(items),
                    modifier = Modifier.padding(bottom = clearance),
                )
            }
        }

        val viewport = compose.onNode(hasScrollAction())
        val miniCard = mini().bounds()
        assertTrue("list viewport extends below card", viewport.bounds().bottom > miniCard.bottom)
        if (file == "phone_393_f13") {
            val first = compose.onNode(hasText("推荐歌单 0"))
            val beforeSwipe = first.bounds()
            viewport.performTouchInput {
                swipe(Offset(width / 2f, height - 6f), Offset(width / 2f, height * .65f), 650L)
            }
            assertTrue("swipe from the gap below Mini moves the page",
                compose.onAllNodes(hasText("推荐歌单 0")).fetchSemanticsNodes()
                    .singleOrNull()?.boundsInRoot != beforeSwipe)
        }
        viewport.performScrollToIndex(3)
        val visibleRows = compose.onAllNodes(hasClickAction() and hasAnyDescendant(hasText("推荐歌单 ", substring = true)),
            useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("while scrolling a real row intersects the card's vertical span", visibleRows.any {
            it.boundsInRoot.bottom > miniCard.top && it.boundsInRoot.top < miniCard.bottom
        })
        capture(file + "_scrolling")

        viewport.performScrollToIndex(ITEM_COUNT)
        val last = compose.onNode(hasClickAction() and hasAnyDescendant(hasText("推荐歌单 29")), useUnmergedTree = true)
        last.assertIsDisplayed()
        assertEquals("entire recommendation row is visible", 80f, last.bounds().height, 1f)
        assertEquals("only the six-dp card-top margin remains above Mini", 6f, miniCard.top - last.bounds().bottom, 2f)
        capture(file + "_end")
    }

    @Composable
    private fun Mini(onOpen: () -> Unit = {}) {
        CanonicalMiniPlayer(player.state, onOpen, {}, {}, {}, {}, {})
    }

    private fun mini() = compose.onNode(hasContentDescription("正在播放", substring = true) and hasClickAction())

    private fun setHost(fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                KugouConceptTheme {
                    Box(Modifier.fillMaxSize().background(KcpTheme.colors.background).testTag("frame")) {
                        content()
                    }
                }
            }
        }
    }

    private fun dispatchNavigationInset(bottom: Int, imeBottom: Int = 0) {
        compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bottom))
                    .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
                    .setVisible(WindowInsetsCompat.Type.ime(), imeBottom > 0)
                    .build(),
            )
        }
        compose.waitForIdle()
    }

    private fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().boundsInRoot

    private fun capture(name: String) {
        val output = System.getenv("SAMOYED_CODE_C_SCREENSHOTS") ?: return
        val dir = File(output).apply { mkdirs() }
        val bitmap = compose.runOnIdle {
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it))
            }
        }
        try {
            File(dir, name + ".png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val ITEM_COUNT = 30
    }
}
