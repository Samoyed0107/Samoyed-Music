package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect as AndroidRect
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.feature.library.MySecondaryPlaceholderScreen
import com.wenking.samoyedmusic.feature.library.SecondaryPlaceholderRole
import com.wenking.samoyedmusic.feature.player.CanonicalMiniPlayer
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlayerUiState
import java.io.File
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
class VisualDD6LoadingMiniScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun d6LoadingMini_phone360dp_fontScale1_0() {
        val playerState = samplePlayerState()
        setStageHost(widthDp = 360, heightDp = 800, fontScale = 1.0f) {
            Box(Modifier.fillMaxSize()) {
                MySecondaryPlaceholderScreen(
                    title = "歌单详情",
                    message = "正在加载歌单。",
                    onBack = {},
                    presentationRole = SecondaryPlaceholderRole.Loading,
                )
                CanonicalMiniPlayer(
                    state = playerState,
                    onOpenFullPlayer = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onQueue = {},
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D6_LOADING_MINI", "d6_loading_mini_phone_360dp_1_0.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        compose.onNodeWithText("正在加载").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d6LoadingMini_phone393dp_fontScale1_0() {
        val playerState = samplePlayerState()
        setStageHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            Box(Modifier.fillMaxSize()) {
                MySecondaryPlaceholderScreen(
                    title = "歌单详情",
                    message = "正在加载歌单。",
                    onBack = {},
                    presentationRole = SecondaryPlaceholderRole.Loading,
                )
                CanonicalMiniPlayer(
                    state = playerState,
                    onOpenFullPlayer = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onQueue = {},
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D6_LOADING_MINI", "d6_loading_mini_phone_393dp_1_0.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        compose.onNodeWithText("歌单详情").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d6LoadingMini_phone393dp_fontScale1_3() {
        val playerState = samplePlayerState()
        setStageHost(widthDp = 393, heightDp = 852, fontScale = 1.3f) {
            Box(Modifier.fillMaxSize()) {
                MySecondaryPlaceholderScreen(
                    title = "歌单详情",
                    message = "正在加载歌单。",
                    onBack = {},
                    presentationRole = SecondaryPlaceholderRole.Loading,
                )
                CanonicalMiniPlayer(
                    state = playerState,
                    onOpenFullPlayer = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onQueue = {},
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D6_LOADING_MINI", "d6_loading_mini_phone_393dp_1_3.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d6LoadingMini_phone393dp_fontScale1_6() {
        val playerState = samplePlayerState()
        setStageHost(widthDp = 393, heightDp = 852, fontScale = 1.6f) {
            Box(Modifier.fillMaxSize()) {
                MySecondaryPlaceholderScreen(
                    title = "歌单详情",
                    message = "正在加载歌单。",
                    onBack = {},
                    presentationRole = SecondaryPlaceholderRole.Loading,
                )
                CanonicalMiniPlayer(
                    state = playerState,
                    onOpenFullPlayer = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onQueue = {},
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D6_LOADING_MINI", "d6_loading_mini_phone_393dp_1_6.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        compose.onNodeWithText("正在加载歌单。").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d6LoadingMini_phone430dp_error_fontScale1_0() {
        val playerState = samplePlayerState()
        var retries = 0
        var backs = 0
        setStageHost(widthDp = 430, heightDp = 932, fontScale = 1.0f) {
            Box(Modifier.fillMaxSize()) {
                MySecondaryPlaceholderScreen(
                    title = "我喜欢",
                    message = "账号收藏暂时无法加载。",
                    onBack = { backs++ },
                    actionLabel = "重试",
                    onAction = { retries++ },
                    presentationRole = SecondaryPlaceholderRole.Error,
                )
                CanonicalMiniPlayer(
                    state = playerState,
                    onOpenFullPlayer = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onQueue = {},
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D6_LOADING_MINI", "d6_loading_mini_phone_430dp_1_0.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        compose.onNodeWithText("加载失败").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.waitForIdle()
        assertEquals(1, retries)
        assertEquals(1, backs)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun d6LoadingMini_pad1200dp_fontScale1_0() {
        val playerState = samplePlayerState()
        setStageHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            Box(Modifier.fillMaxSize()) {
                MySecondaryPlaceholderScreen(
                    title = "歌单详情",
                    message = "正在加载歌单。",
                    onBack = {},
                    presentationRole = SecondaryPlaceholderRole.Loading,
                )
                CanonicalMiniPlayer(
                    state = playerState,
                    onOpenFullPlayer = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onQueue = {},
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D6_LOADING_MINI", "d6_loading_mini_pad_1200dp_1_0.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        compose.onNodeWithText("正在加载").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1200dp-h900dp")
    fun d6LoadingMini_states_and_mini_contact_sheet() {
        var variant by mutableIntStateOf(0)
        val playerState = samplePlayerState()

        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val widthDp = if (variant == 4) 1200 else 393
            val heightDp = if (variant == 4) 110 else if (variant == 3) 150 else 640
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = widthDp
                screenHeightDp = 852
                fontScale = 1.0f
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.0f),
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
                        when (variant) {
                            0 -> MySecondaryPlaceholderScreen(
                                title = "夜航电台",
                                message = "正在加载歌单。",
                                onBack = {},
                                presentationRole = SecondaryPlaceholderRole.Loading,
                            )
                            1 -> MySecondaryPlaceholderScreen(
                                title = "我喜欢",
                                message = "账号收藏为空。",
                                onBack = {},
                                presentationRole = SecondaryPlaceholderRole.Empty,
                            )
                            2 -> MySecondaryPlaceholderScreen(
                                title = "夜航电台",
                                message = "歌单暂时无法加载。",
                                onBack = {},
                                actionLabel = "重试",
                                onAction = {},
                                presentationRole = SecondaryPlaceholderRole.Error,
                            )
                            3 -> CanonicalMiniPlayer(
                                state = playerState,
                                onOpenFullPlayer = {},
                                onPlayPause = {},
                                onPrevious = {},
                                onNext = {},
                                onRepeat = {},
                                onQueue = {},
                                modifier = Modifier.align(Alignment.Center),
                            )
                            else -> CanonicalMiniPlayer(
                                state = playerState,
                                onOpenFullPlayer = {},
                                onPlayPause = {},
                                onPrevious = {},
                                onNext = {},
                                onRepeat = {},
                                onQueue = {},
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        val loadingCrop = captureRegionCrop(393, 640)

        variant = 1
        compose.waitForIdle()
        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        compose.onNodeWithText("暂无内容").assertIsDisplayed()
        val emptyCrop = captureRegionCrop(393, 640)

        variant = 2
        compose.waitForIdle()
        compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        compose.onNodeWithText("加载失败").assertIsDisplayed()
        val errorCrop = captureRegionCrop(393, 640)

        variant = 3
        compose.waitForIdle()
        val phoneMiniCrop = captureRegionCrop(393, 150)

        variant = 4
        compose.waitForIdle()
        val padMiniCrop = captureRegionCrop(1200, 110)

        val sheet = stackLabeledCrops(
            listOf(
                "1. Placeholder · Loading State (正在加载歌单。)" to loadingCrop,
                "2. Placeholder · Empty State (账号收藏为空。)" to emptyCrop,
                "3. Placeholder · Error State (歌单暂时无法加载。 + 重试)" to errorCrop,
                "4. CanonicalMiniPlayer · Phone 393dp Stacked" to phoneMiniCrop,
                "5. CanonicalMiniPlayer · Pad 1200dp Single-Row" to padMiniCrop,
            ),
        )
        loadingCrop.recycle()
        emptyCrop.recycle()
        errorCrop.recycle()
        phoneMiniCrop.recycle()
        padMiniCrop.recycle()
        saveAndMaybeCompare("D6_LOADING_MINI", "d6_loading_mini_crop.png", sheet)
        sheet.recycle()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d6LoadingMini_placeholderRolesAndMiniControlsWorkEndToEnd() {
        var role by mutableStateOf(SecondaryPlaceholderRole.Loading)
        var actionLabel by mutableStateOf<String?>(null)
        var actionClicks = 0
        var backClicks = 0

        var openFull = 0
        var playPause = 0
        var prev = 0
        var next = 0
        var repeat = 0
        var queue = 0
        val playerState = samplePlayerState()

        setStageHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            Box(Modifier.fillMaxSize()) {
                MySecondaryPlaceholderScreen(
                    title = "歌单详情",
                    message = "状态说明文本。",
                    onBack = { backClicks++ },
                    actionLabel = actionLabel,
                    onAction = actionLabel?.let { { actionClicks++ } },
                    presentationRole = role,
                )
                CanonicalMiniPlayer(
                    state = playerState,
                    onOpenFullPlayer = { openFull++ },
                    onPlayPause = { playPause++ },
                    onPrevious = { prev++ },
                    onNext = { next++ },
                    onRepeat = { repeat++ },
                    onQueue = { queue++ },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        // Loading, Empty, Error, Unavailable never show "该页面暂未开放。"
        listOf(
            SecondaryPlaceholderRole.Loading,
            SecondaryPlaceholderRole.Empty,
            SecondaryPlaceholderRole.Error,
            SecondaryPlaceholderRole.Unavailable,
        ).forEach { targetRole ->
            role = targetRole
            actionLabel = null
            compose.waitForIdle()
            compose.onNodeWithText("该页面暂未开放。").assertDoesNotExist()
        }

        // Error with action dispatches onAction + onBack
        role = SecondaryPlaceholderRole.Error
        actionLabel = "重试"
        compose.waitForIdle()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.waitForIdle()
        assertEquals(1, actionClicks)
        assertEquals(1, backClicks)

        // Unsupported renders "该页面暂未开放。"
        role = SecondaryPlaceholderRole.Unsupported
        actionLabel = null
        compose.waitForIdle()
        compose.onNodeWithText("该页面暂未开放。").assertIsDisplayed()

        // Mini Player controls & open full player dispatch exact callbacks
        val currentSong = requireNotNull(playerState.currentPresentation)
        compose.onNodeWithContentDescription("暂停").performClick()
        compose.onNodeWithContentDescription("上一首").performClick()
        compose.onNodeWithContentDescription("下一首").performClick()
        compose.onNodeWithContentDescription("切换播放模式").performClick()
        compose.onNodeWithContentDescription("播放队列").performClick()
        compose.onNodeWithContentDescription("正在播放 ${currentSong.title}，${currentSong.artist}").performClick()
        compose.waitForIdle()

        assertEquals(1, playPause)
        assertEquals(1, prev)
        assertEquals(1, next)
        assertEquals(1, repeat)
        assertEquals(1, queue)
        assertEquals(1, openFull)
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun samplePlayerState(): PlayerUiState = FakePlayerController(
        queue = FakeMusicData.songs,
        initialQueueIndex = 1,
        initialPositionMs = 68_000L,
        initiallyPlaying = true,
    ).state

    private fun setStageHost(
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
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun captureRegionCrop(widthDp: Int, heightDp: Int): Bitmap {
        val full = captureComposeBitmap()
        val cropW = with(compose.density) { widthDp.dp.toPx() }.roundToInt().coerceIn(1, full.width)
        val cropH = with(compose.density) { heightDp.dp.toPx() }.roundToInt().coerceIn(1, full.height)
        val cropped = Bitmap.createBitmap(full, 0, 0, cropW, cropH)
        full.recycle()
        return cropped
    }

    private fun captureComposeBitmap(waitForIdle: Boolean = true): Bitmap {
        val block: () -> Bitmap = {
            val decorView = compose.activity.window.decorView
            val width = decorView.width.coerceAtLeast(1)
            val height = decorView.height.coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                val canvas = Canvas(bitmap)
                decorView.draw(canvas)
            }
        }
        return if (waitForIdle) compose.runOnIdle(block) else compose.runOnUiThread(block)
    }

    private fun saveAndMaybeCompare(phaseFolder: String, fileName: String, bitmap: Bitmap) {
        val dir = File(HANDOFF_ROOT, "$phaseFolder/$STAGE")
        dir.mkdirs()
        val outFile = File(dir, fileName)
        outFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Screenshot missing or empty: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)

        if (STAGE == "AFTER") {
            val beforeFile = File(HANDOFF_ROOT, "$phaseFolder/BEFORE/$fileName")
            if (beforeFile.exists()) {
                val beforeBmp = BitmapFactory.decodeFile(beforeFile.absolutePath)
                if (beforeBmp != null) {
                    val cmp = sideBySide(beforeBmp, bitmap)
                    beforeBmp.recycle()
                    val cmpName = if (fileName.contains("contact_sheet") || fileName.contains("crop")) {
                        "before_vs_after_comparison.png"
                    } else {
                        "cmp_${fileName}"
                    }
                    File(dir, cmpName).outputStream().use { cmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    cmp.recycle()
                }
            }
        }
    }

    private fun stackLabeledCrops(items: List<Pair<String, Bitmap>>): Bitmap {
        val margin = 24
        val headerHeight = 34
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            textSize = 22f
            isFakeBoldText = true
        }
        val maxTextWidth = items.maxOfOrNull { kotlin.math.ceil(textPaint.measureText(it.first)).toInt() } ?: 0
        val width = maxOf(items.maxOfOrNull { it.second.width } ?: 600, maxTextWidth) + margin * 2
        val height = items.sumOf { it.second.height + headerHeight + margin } + margin
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(AndroidColor.rgb(244, 248, 253))
        val borderPaint = Paint().apply {
            color = AndroidColor.rgb(203, 213, 225)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        var y = margin
        items.forEach { (label, bmp) ->
            canvas.drawText(label, margin.toFloat(), (y + 24).toFloat(), textPaint)
            y += headerHeight
            canvas.drawBitmap(bmp, margin.toFloat(), y.toFloat(), null)
            canvas.drawRect(
                AndroidRect(margin, y, margin + bmp.width, y + bmp.height),
                borderPaint,
            )
            y += bmp.height + margin
        }
        return out
    }

    private fun sideBySide(before: Bitmap, after: Bitmap): Bitmap {
        val gap = 24
        val header = 36
        val width = before.width + after.width + gap * 3
        val height = maxOf(before.height, after.height) + header + gap * 2
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(AndroidColor.rgb(241, 245, 249))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            textSize = 24f
            isFakeBoldText = true
        }
        canvas.drawText("BEFORE", gap.toFloat(), gap + 24f, paint)
        canvas.drawText("AFTER", (gap * 2 + before.width).toFloat(), gap + 24f, paint)
        canvas.drawBitmap(before, gap.toFloat(), (gap + header).toFloat(), null)
        canvas.drawBitmap(after, (gap * 2 + before.width).toFloat(), (gap + header).toFloat(), null)
        return out
    }

    private companion object {
        val HANDOFF_ROOT = System.getenv("SAMOYED_VISUAL_D_OUTPUT_ROOT")
            ?: "build/outputs/third-batch-visual-d"
        const val STAGE = "AFTER"
    }
}
