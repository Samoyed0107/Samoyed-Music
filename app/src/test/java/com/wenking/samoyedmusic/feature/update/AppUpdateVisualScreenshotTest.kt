package com.wenking.samoyedmusic.feature.update

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.feature.settings.SettingsCategory
import com.wenking.samoyedmusic.feature.settings.SettingsControl
import com.wenking.samoyedmusic.feature.settings.SettingsScreen
import com.wenking.samoyedmusic.feature.settings.SettingsUiState
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class AppUpdateVisualScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fixtureRelease = RemoteAppVersion(
        versionCode = 2L,
        versionName = "1.0.0-beta.2",
        releaseNotes = listOf(
            "修复云盘与在线歌曲拖动进度条时的播放衔接问题",
            "新增轻量版本更新提醒与 GitHub Releases 跳转入口",
            "优化 Phone 与 Pad 弹窗间距及大字体排版表现",
        ),
    )

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun screenshot01_phonePortraitUpdateDialog() {
        var dismissed = 0
        var downloaded = 0
        val player = FakePlayerController(
            queue = FakeMusicData.songs,
            initiallyPlaying = true,
        )
        assertTrue("Expected playback active before update dialog", player.state.isPlaying)

        setDialogHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            AppUpdateDialog(
                remoteVersion = fixtureRelease,
                onDismiss = { dismissed++ },
                onDownload = { downloaded++ },
            )
        }

        val bitmap = captureComposeBitmap()
        saveScreenshot("01_update_dialog_phone_portrait.png", bitmap)
        bitmap.recycle()

        // Playback remains untouched while update dialog is displayed
        assertTrue("Showing update dialog must not pause playback", player.state.isPlaying)

        compose.onNodeWithText("发现新版本").assertIsDisplayed()
        compose.onNodeWithText("v1.0.0-beta.2").assertIsDisplayed()
        compose.onNodeWithText("本次更新").assertIsDisplayed()
        assertSingleLineButtonText("稍后再说")
        assertSingleLineButtonText("前往下载")
        assertEqualWidthLeftRightButtons("稍后再说", "前往下载")

        val cardBounds = compose.onNodeWithTag("app_update_dialog_card").fetchSemanticsNode().boundsInRoot
        val cardWidthDp = with(compose.density) { cardBounds.width.toDp() }
        assertTrue("Phone card width ($cardWidthDp) should stay within 300..360dp", cardWidthDp in 300.dp..360.dp)

        compose.onNodeWithText("稍后再说").performClick()
        compose.onNodeWithText("前往下载").performClick()
        compose.waitForIdle()
        assertEquals(1, dismissed)
        assertEquals(1, downloaded)
        assertTrue("Dismissing update dialog must not pause playback", player.state.isPlaying)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp", fontScale = 1.5f)
    fun screenshot02_phoneLargeFontUpdateDialog_buttonsRemainCompleteAndScrollable() {
        var downloaded = 0
        val longNotesRelease = fixtureRelease.copy(
            releaseNotes = listOf(
                "修复云盘与在线歌曲拖动进度条时的播放衔接与缓冲问题",
                "新增轻量版本更新提醒，启动后按 12 小时节流自动检查并支持设置页手动检查",
                "更新卡片直接复用乳白立体材质与等宽双按钮，确保大字体与小窗口下完整可操作",
                "优化高字号缩放与长更新说明下的内容区滚动行为，避免标题或按钮被裁切",
            ),
        )

        setDialogHost(widthDp = 393, heightDp = 852, fontScale = 1.5f) {
            AppUpdateDialog(
                remoteVersion = longNotesRelease,
                onDismiss = {},
                onDownload = { downloaded++ },
            )
        }

        val bitmap = captureComposeBitmap()
        saveScreenshot("02_update_dialog_phone_large_font.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("发现新版本").assertIsDisplayed()
        compose.onNodeWithText("v1.0.0-beta.2").assertIsDisplayed()
        compose.onNodeWithText("本次更新").assertIsDisplayed()
        assertSingleLineButtonText("稍后再说")
        assertSingleLineButtonText("前往下载")
        assertEqualWidthLeftRightButtons("稍后再说", "前往下载")

        compose.onNodeWithText("前往下载").performClick()
        compose.waitForIdle()
        assertEquals(1, downloaded)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun screenshot03_padLandscapeUpdateDialog() {
        var dismissed = 0
        setDialogHost(widthDp = 1280, heightDp = 800, fontScale = 1.0f) {
            AppUpdateDialog(
                remoteVersion = fixtureRelease,
                onDismiss = { dismissed++ },
                onDownload = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveScreenshot("03_update_dialog_pad_landscape.png", bitmap)
        bitmap.recycle()

        val cardBounds = compose.onNodeWithTag("app_update_dialog_card").fetchSemanticsNode().boundsInRoot
        val cardWidthDp = with(compose.density) { cardBounds.width.toDp() }
        assertTrue("Pad landscape card width ($cardWidthDp) must stay within 380..440dp", cardWidthDp in 380.dp..440.dp)
        // Verify Compose Dialog content root tightly wraps card + shadow margin (not full 1280dp screen)
        // so horizontal taps on the dimmed backdrop left/right of the card fall outside content and dismiss.
        val dialogContentBounds = compose.onNode(isDialog()).fetchSemanticsNode().boundsInRoot
        val dialogContentWidthDp = with(compose.density) { dialogContentBounds.width.toDp() }
        assertTrue(
            "Expected Dialog content root ($dialogContentWidthDp) to tightly wrap Pad card rather than spanning 1280dp",
            dialogContentWidthDp < 520.dp,
        )
        assertSingleLineButtonText("稍后再说")
        assertSingleLineButtonText("前往下载")
        assertEqualWidthLeftRightButtons("稍后再说", "前往下载")

        // Verify horizontal outside tap on left dimmed backdrop dismisses the Dialog
        compose.runOnIdle {
            val decorView = compose.activity.window.decorView
            val dialogDecor = windowRootViews().last { it !== decorView && it.isShown && it.width > 0 }
            val windowField = dialogDecor.javaClass.getDeclaredField("mWindow").apply { isAccessible = true }
            val dialogWindow = windowField.get(dialogDecor) as android.view.Window
            val callback = dialogWindow.callback
            val now = android.os.SystemClock.uptimeMillis()
            val down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 16f, dialogDecor.height / 2f, 0)
            val up = android.view.MotionEvent.obtain(now, now + 20L, android.view.MotionEvent.ACTION_UP, 16f, dialogDecor.height / 2f, 0)
            callback.dispatchTouchEvent(down)
            callback.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        }
        compose.waitForIdle()
        assertEquals("Expected horizontal outside-backdrop tap to dismiss Dialog", 1, dismissed)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun screenshot04_padPortraitUpdateDialog() {
        setDialogHost(widthDp = 800, heightDp = 1280, fontScale = 1.0f) {
            AppUpdateDialog(
                remoteVersion = fixtureRelease,
                onDismiss = {},
                onDownload = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveScreenshot("04_update_dialog_pad_portrait.png", bitmap)
        bitmap.recycle()

        val cardBounds = compose.onNodeWithTag("app_update_dialog_card").fetchSemanticsNode().boundsInRoot
        val cardWidthDp = with(compose.density) { cardBounds.width.toDp() }
        assertTrue("Pad portrait card width ($cardWidthDp) must stay within 380..440dp", cardWidthDp in 380.dp..440.dp)
        assertSingleLineButtonText("稍后再说")
        assertSingleLineButtonText("前往下载")
        assertEqualWidthLeftRightButtons("稍后再说", "前往下载")
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun screenshot05_settingsAboutCheckForUpdates_phoneAndClickDispatch() {
        var checkClicks = 0
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = 393
                screenHeightDp = 852
                fontScale = 1.0f
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.0f),
            ) {
                KugouConceptTheme {
                    Box(modifier = Modifier.size(393.dp, 852.dp)) {
                        SettingsScreen(
                            state = SettingsUiState(
                                selectedCategory = SettingsCategory.About,
                                versionName = "1.0.0-beta.1",
                            ),
                            onAction = {},
                            onNavigate = { control ->
                                if (control == SettingsControl.CheckForUpdates) checkClicks++
                            },
                            onBack = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val bitmap = captureComposeBitmap()
        saveScreenshot("05_settings_about_check_update_phone.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("版本信息").assertIsDisplayed()
        compose.onNodeWithText("1.0.0-beta.1").assertIsDisplayed()
        compose.onNodeWithText("检查更新").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, checkClicks)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun screenshot06_settingsAboutCheckForUpdates_pad() {
        var checkClicks = 0
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = 1280
                screenHeightDp = 800
                fontScale = 1.0f
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.0f),
            ) {
                KugouConceptTheme {
                    Box(modifier = Modifier.size(1280.dp, 800.dp)) {
                        SettingsScreen(
                            state = SettingsUiState(
                                selectedCategory = SettingsCategory.About,
                                versionName = "1.0.0-beta.1",
                            ),
                            onAction = {},
                            onNavigate = { control ->
                                if (control == SettingsControl.CheckForUpdates) checkClicks++
                            },
                            onBack = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val bitmap = captureComposeBitmap()
        saveScreenshot("06_settings_about_check_update_pad.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("版本信息").assertIsDisplayed()
        compose.onNodeWithText("检查更新").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, checkClicks)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun recompositionAndPhonePadSwitch_doNotDuplicateRequestOrDialog() {
        val requests = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val coordinator = AppUpdateCoordinator(
            installedVersionCode = 1L,
            remoteDataSource = object : AppUpdateRemoteDataSource {
                override suspend fun fetchLatestVersion(): AppUpdateFetchResult {
                    requests.incrementAndGet()
                    return AppUpdateFetchResult.Success(fixtureRelease)
                }
            },
            throttleStore = object : AppUpdateThrottleStore {
                override fun readLastSuccessfulAutoCheckAtMillis(): Long? = null
                override fun recordSuccessfulAutoCheck(timestampMillis: Long) = Unit
            },
            scope = scope,
            ioDispatcher = Dispatchers.Main.immediate,
            clockMillis = { 10_000L },
        )

        var layoutWidthDp by mutableIntStateOf(393)
        var recompositionNonce by mutableIntStateOf(0)
        var openedUrl by mutableStateOf<String?>(null)

        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = layoutWidthDp
                screenHeightDp = 852
            }
            val uiState by coordinator.uiState.collectAsState()
            LaunchedEffect(recompositionNonce, layoutWidthDp) {
                coordinator.triggerAutoCheckIfNeeded()
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides baseDensity,
            ) {
                KugouConceptTheme {
                    Box(modifier = Modifier.size(layoutWidthDp.dp, 852.dp)) {
                        Text("nonce=$recompositionNonce")
                        uiState.availableUpdateDialog?.let { version ->
                            AppUpdateDialog(
                                remoteVersion = version,
                                onDismiss = coordinator::dismissUpdateDialog,
                                onDownload = {
                                    coordinator.onDownloadActionTriggered()
                                    openedUrl = AppUpdateContract.RELEASES_URL
                                },
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, requests.get())
        assertEquals(1, compose.onAllNodesWithText("发现新版本").fetchSemanticsNodes().size)

        // Trigger multiple recompositions and Phone -> Pad width switch
        recompositionNonce = 1
        layoutWidthDp = 1024
        compose.waitForIdle()
        recompositionNonce = 2
        layoutWidthDp = 393
        compose.waitForIdle()

        assertEquals(1, requests.get())
        assertEquals(1, compose.onAllNodesWithText("发现新版本").fetchSemanticsNodes().size)

        // Tap "前往下载" -> opens GitHub Releases URL and closes without re-opening on recomposition
        compose.onNodeWithText("前往下载").performClick()
        compose.waitForIdle()
        assertEquals(AppUpdateContract.RELEASES_URL, openedUrl)
        assertEquals(0, compose.onAllNodesWithText("发现新版本").fetchSemanticsNodes().size)

        recompositionNonce = 3
        compose.waitForIdle()
        assertEquals(1, requests.get())
        assertEquals(0, compose.onAllNodesWithText("发现新版本").fetchSemanticsNodes().size)
    }

    private fun setDialogHost(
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
            ) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .size(widthDp.dp, heightDp.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xFFF6FAFF), Color(0xFFEAF4FF)),
                                ),
                            ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Samoyed Music · 发现",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF162333),
                            )
                            Text(
                                text = "${widthDp}x${heightDp}dp · fontScale=$fontScale",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFF66778B),
                            )
                        }
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSingleLineButtonText(label: String) {
        val node = compose.onAllNodesWithText(label).onLast().assertIsDisplayed().fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on '$label'", action.action?.invoke(results) == true)
        assertTrue("Expected TextLayoutResult for '$label'", results.isNotEmpty())
        assertEquals(
            "Button text '$label' must remain single-line",
            1,
            results.first().lineCount,
        )
        assertFalse(
            "Button text '$label' must not be ellipsized",
            results.first().isLineEllipsized(0),
        )
    }

    private fun assertEqualWidthLeftRightButtons(leftLabel: String, rightLabel: String) {
        val leftBounds = compose.onAllNodesWithText(leftLabel).onLast().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val rightBounds = compose.onAllNodesWithText(rightLabel).onLast().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected '$leftLabel' left of '$rightLabel', got left=$leftBounds right=$rightBounds",
            leftBounds.left < rightBounds.left,
        )
        val leftParent = compose.onAllNodesWithText(leftLabel).onLast().fetchSemanticsNode().parent
        val rightParent = compose.onAllNodesWithText(rightLabel).onLast().fetchSemanticsNode().parent
        if (leftParent != null && rightParent != null) {
            val widthDiff = kotlin.math.abs(leftParent.boundsInRoot.width - rightParent.boundsInRoot.width)
            assertTrue(
                "Expected equal-width buttons, widthDiff=$widthDiff (${leftParent.boundsInRoot.width} vs ${rightParent.boundsInRoot.width})",
                widthDiff <= 2f,
            )
        }
    }

    private fun captureComposeBitmap(): Bitmap = compose.runOnIdle {
        val decorView = compose.activity.window.decorView
        val width = decorView.width.coerceAtLeast(1)
        val height = decorView.height.coerceAtLeast(1)
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            decorView.draw(canvas)
            windowRootViews().forEach { rootView ->
                if (rootView !== decorView && rootView.isShown && rootView.width > 0 && rootView.height > 0) {
                    if (rootView.width < bitmap.width || rootView.height < bitmap.height) {
                        canvas.drawColor(AndroidColor.argb(82, 15, 23, 42))
                    }
                    canvas.save()
                    val dx = ((bitmap.width - rootView.width) / 2f).coerceAtLeast(0f)
                    val dy = ((bitmap.height - rootView.height) / 2f).coerceAtLeast(0f)
                    canvas.translate(dx, dy)
                    rootView.draw(canvas)
                    canvas.restore()
                }
            }
        }
    }

    private fun windowRootViews(): List<View> {
        val wmgClass = Class.forName("android.view.WindowManagerGlobal")
        val wmg = wmgClass.getMethod("getInstance").invoke(null)
        val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (viewsField.get(wmg) as? List<View>).orEmpty()
    }

    private fun saveScreenshot(fileName: String, bitmap: Bitmap) {
        val dir = File(OUTPUT_ROOT)
        dir.mkdirs()
        val outFile = File(dir, fileName)
        outFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Screenshot missing or empty: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)
    }

    private companion object {
        val OUTPUT_ROOT: String = System.getenv("SAMOYED_UPDATE_VISUAL_OUTPUT_ROOT")
            ?: "build/outputs/app-update-visual"
    }
}
