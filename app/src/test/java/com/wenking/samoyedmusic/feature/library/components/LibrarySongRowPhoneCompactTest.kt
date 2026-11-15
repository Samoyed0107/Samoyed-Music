package com.wenking.samoyedmusic.feature.library.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class LibrarySongRowPhoneCompactTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneCompact393dp_usesTwoLineLayoutWithoutDurationIndexOrMvAndPreservesOverflowAnchor() {
        var played = 0
        var capturedAnchor: SongOverflowAnchor? = null
        var overflowClicks = 0

        compose.setContent {
            KugouConceptTheme {
                Box(
                    modifier = Modifier
                        .width(393.dp)
                        .background(Color(0xFFF8FCFF))
                        .padding(horizontal = 12.dp),
                ) {
                    LibrarySongRow(
                        rowNumber = 1,
                        title = "Sample Playing Song",
                        isCurrentSong = true,
                        isPlaying = true,
                        onRowPlayback = { played++ },
                        onOverflow = { anchor ->
                            overflowClicks++
                            capturedAnchor = anchor
                        },
                        onMv = {},
                        presentation = LibrarySongRowPresentation.PhoneCompact,
                        compactDisplay = CanonicalSongRowDisplay(
                            artist = "Sample Artist",
                            highestKnownQuality = AudioQuality.SuperQuality,
                            vipLabel = "VIP",
                            durationLabel = "03:45",
                        ),
                        artwork = { TestArtwork() },
                    )
                }
            }
        }
        compose.waitForIdle()

        // No duration, no leading index, no MV button in Phone ordinary mode.
        compose.onNodeWithText("03:45").assertDoesNotExist()
        compose.onNodeWithText("01").assertDoesNotExist()
        compose.onNodeWithText("MV").assertDoesNotExist()

        val titleNode = compose.onNodeWithText("Sample Playing Song", useUnmergedTree = true)
        val sqNode = compose.onNodeWithText("SQ", useUnmergedTree = true)
        val vipNode = compose.onNodeWithText("VIP", useUnmergedTree = true)
        val artistNode = compose.onNodeWithText("Sample Artist", useUnmergedTree = true)
        val overflowNode = compose.onNodeWithContentDescription("Sample Playing Song的更多操作")

        titleNode.assertIsDisplayed()
        sqNode.assertIsDisplayed()
        vipNode.assertIsDisplayed()
        artistNode.assertIsDisplayed()
        overflowNode.assertIsDisplayed()

        val titleBounds = titleNode.fetchSemanticsNode().boundsInRoot
        val sqBounds = sqNode.fetchSemanticsNode().boundsInRoot
        val vipBounds = vipNode.fetchSemanticsNode().boundsInRoot
        val artistBounds = artistNode.fetchSemanticsNode().boundsInRoot
        val overflowBounds = overflowNode.fetchSemanticsNode().boundsInRoot

        // Line 1 is exclusively title (+ waveform); Line 2 holds badges + artist below title.
        assertTrue("Expected SQ badge below title", sqBounds.top >= titleBounds.bottom)
        assertTrue("Expected VIP badge below title", vipBounds.top >= titleBounds.bottom)
        assertTrue("Expected Artist below title", artistBounds.top >= titleBounds.bottom)
        assertTrue("Expected VIP right of SQ", vipBounds.left > sqBounds.right)
        assertTrue("Expected Artist right of VIP", artistBounds.left > vipBounds.right)
        assertTrue("Expected overflow right of title area", overflowBounds.left > titleBounds.right)

        compose.onNodeWithContentDescription("暂停Sample Playing Song").performClick()
        assertEquals(1, played)

        overflowNode.performClick()
        assertEquals(1, overflowClicks)
        val anchor = capturedAnchor
        assertNotNull(anchor)
        assertTrue(anchor!!.right > anchor.left)
        assertTrue(anchor.bottom > anchor.top)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phoneCompact360dp_largeFont_givesLongTitleWidthAndTruncatesLongArtistBeforeBadges() {
        val longTitle = "这是一段非常非常长的中文歌曲标题用于验证360dp窄屏与大字号下标题仍然拥有足够的真实可用宽度"
        val longArtist = "Super Long Collaboration Artist Name Including Orchestra And Featured Singers"
        var activeFontScale by mutableStateOf(1.0f)

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = activeFontScale)) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .background(Color(0xFFF8FCFF))
                            .padding(horizontal = 12.dp),
                    ) {
                        LibrarySongRow(
                            rowNumber = 2,
                            title = longTitle,
                            isCurrentSong = false,
                            isPlaying = false,
                            onRowPlayback = {},
                            onOverflow = {},
                            presentation = LibrarySongRowPresentation.PhoneCompact,
                            compactDisplay = CanonicalSongRowDisplay(
                                artist = longArtist,
                                highestKnownQuality = AudioQuality.HiRes,
                                vipLabel = "VIP",
                                durationLabel = "04:50",
                            ),
                            artwork = { TestArtwork() },
                        )
                    }
                }
            }
        }

        listOf(1.0f, 1.3f, 1.6f).forEach { fontScale ->
            compose.runOnIdle { activeFontScale = fontScale }
            compose.waitForIdle()

            val maxWidthPx = with(compose.density) { 360.dp.toPx() }
            val minExpectedTitleWidthPx = with(compose.density) { 180.dp.toPx() }
            val titleBounds = compose.onNodeWithText(longTitle, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val hiResBounds = compose.onNodeWithText("Hi-Res", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val vipBounds = compose.onNodeWithText("VIP", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val artistBounds = compose.onNodeWithText(longArtist, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val overflowBounds = compose.onNodeWithContentDescription("${longTitle}的更多操作").fetchSemanticsNode().boundsInRoot

            assertTrue(
                "At fontScale=$fontScale title width (${titleBounds.width}) should be >= $minExpectedTitleWidthPx",
                titleBounds.width >= minExpectedTitleWidthPx,
            )
            assertTrue("At fontScale=$fontScale Hi-Res must sit on line 2", hiResBounds.top >= titleBounds.bottom)
            assertTrue("At fontScale=$fontScale VIP must sit on line 2", vipBounds.top >= titleBounds.bottom)
            assertTrue("At fontScale=$fontScale artist must fit before overflow", artistBounds.right <= overflowBounds.left + 1f)
            assertTrue("At fontScale=$fontScale overflow must fit within 360dp", overflowBounds.right <= maxWidthPx + 1f)
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun phoneCompact411dp_latinLongTitleAndEdgeCasesRenderTruthfully() {
        val longLatin = "Extraordinarily Long English Symphony Title With Subtitles And Movements"
        var disabledClicks = 0

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.3f)) {
                KugouConceptTheme {
                    Column(
                        modifier = Modifier
                            .width(411.dp)
                            .background(Color(0xFFF8FCFF))
                            .padding(horizontal = 12.dp),
                    ) {
                        LibrarySongRow(
                            rowNumber = 1,
                            title = longLatin,
                            isCurrentSong = false,
                            isPlaying = false,
                            onRowPlayback = {},
                            onOverflow = {},
                            presentation = LibrarySongRowPresentation.PhoneCompact,
                            compactDisplay = CanonicalSongRowDisplay(
                                artist = "Sample Latin Artist",
                                highestKnownQuality = AudioQuality.Unknown,
                                vipLabel = null,
                                durationLabel = "03:11",
                            ),
                            artwork = { TestArtwork() },
                        )
                        LibrarySongRow(
                            rowNumber = 2,
                            title = "Disabled No Overflow",
                            isCurrentSong = false,
                            isPlaying = false,
                            playbackEnabled = false,
                            onRowPlayback = { disabledClicks++ },
                            onOverflow = null,
                            presentation = LibrarySongRowPresentation.PhoneCompact,
                            compactDisplay = CanonicalSongRowDisplay(
                                artist = null,
                                highestKnownQuality = AudioQuality.Unknown,
                                vipLabel = null,
                                durationLabel = null,
                            ),
                            artwork = { TestArtwork() },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(longLatin, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Sample Latin Artist", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("标准").assertDoesNotExist()
        compose.onNodeWithText("HQ").assertDoesNotExist()
        compose.onNodeWithText("SQ").assertDoesNotExist()
        compose.onNodeWithText("Hi-Res").assertDoesNotExist()
        compose.onNodeWithText("VIP").assertDoesNotExist()
        compose.onNodeWithText("03:11").assertDoesNotExist()

        compose.onNodeWithContentDescription("Disabled No Overflow 不可播放").performClick()
        assertEquals(0, disabledClicks)
        compose.onNodeWithContentDescription("Disabled No Overflow的更多操作").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneCompactSelectionMode_togglesSelectionWithoutTriggeringPlaybackOrOverflow() {
        var selected by mutableStateOf(false)
        var played = 0
        var overflow = 0

        compose.setContent {
            KugouConceptTheme {
                Box(
                    modifier = Modifier
                        .width(393.dp)
                        .background(Color(0xFFF8FCFF))
                        .padding(horizontal = 12.dp),
                ) {
                    LibrarySongRow(
                        rowNumber = 1,
                        title = "Selectable Song",
                        isCurrentSong = false,
                        isPlaying = false,
                        onRowPlayback = { played++ },
                        onOverflow = { overflow++ },
                        presentation = LibrarySongRowPresentation.PhoneCompact,
                        selection = LibrarySongRowSelection(
                            selected = selected,
                            onToggle = { selected = !selected },
                        ),
                        compactDisplay = CanonicalSongRowDisplay(
                            artist = "Artist",
                            highestKnownQuality = AudioQuality.HighQuality,
                            vipLabel = "VIP",
                            durationLabel = "03:00",
                        ),
                        artwork = { TestArtwork() },
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Selectable Song的更多操作").assertDoesNotExist()
        val row = compose.onNodeWithContentDescription("选择Selectable Song")
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
        row.performClick()
        compose.waitForIdle()

        assertEquals(true, selected)
        assertEquals(0, played)
        assertEquals(0, overflow)
        compose.onNodeWithContentDescription("取消选择Selectable Song")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    @Config(qualifiers = "w900dp-h800dp")
    fun padTableMode_preservesOrdinalDurationMvAndOverflow() {
        var mvClicks = 0
        var overflowClicks = 0
        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.width(800.dp).background(Color(0xFFF8FCFF))) {
                    LibrarySongRow(
                        rowNumber = 1,
                        title = "Pad Table Song",
                        isCurrentSong = false,
                        isPlaying = false,
                        onRowPlayback = {},
                        onOverflow = { overflowClicks++ },
                        onMv = { mvClicks++ },
                        presentation = LibrarySongRowPresentation.PadTable,
                        compactDisplay = CanonicalSongRowDisplay(
                            artist = "Pad Artist",
                            highestKnownQuality = AudioQuality.SuperQuality,
                            vipLabel = "VIP",
                            durationLabel = "03:45",
                        ),
                        artwork = { TestArtwork(42.dp) },
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("01", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("03:45", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("播放Pad Table Song的MV").performClick()
        compose.onNodeWithContentDescription("Pad Table Song的更多操作").performClick()
        assertEquals(1, mvClicks)
        assertEquals(1, overflowClicks)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun renderPhoneAndPadPreviewSnapshotsToBuildDir() {
        val outputDir = File("build/outputs/songrow-previews").apply { mkdirs() }
        var widthDp by mutableStateOf(393.dp)
        var fontScale by mutableStateOf(1.0f)
        var selectionMode by mutableStateOf(false)

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = fontScale)) {
                KugouConceptTheme {
                    Box(modifier = Modifier.width(widthDp).fillMaxWidth()) {
                        PreviewPhoneSongRowShowcase(selectionMode = selectionMode)
                    }
                }
            }
        }

        val scenarios = listOf(
            Triple("phone_393dp_1.0x.png", 393.dp, 1.0f to false),
            Triple("phone_360dp_1.0x.png", 360.dp, 1.0f to false),
            Triple("phone_360dp_1.6x.png", 360.dp, 1.6f to false),
            Triple("phone_411dp_1.3x.png", 411.dp, 1.3f to false),
            Triple("phone_393dp_selection.png", 393.dp, 1.0f to true),
        )
        scenarios.forEach { (filename, w, config) ->
            compose.runOnIdle {
                widthDp = w
                fontScale = config.first
                selectionMode = config.second
            }
            compose.waitForIdle()
            compose.runOnIdle {
                val view = requireNotNull(findComposeView(compose.activity.window.decorView))
                if (view.width > 0 && view.height > 0) {
                    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                    try {
                        view.draw(Canvas(bitmap))
                        File(outputDir, filename).outputStream().use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
        assertTrue(File(outputDir, "phone_393dp_1.0x.png").length() > 0L)
        assertTrue(File(outputDir, "phone_360dp_1.6x.png").length() > 0L)
        assertTrue(File(outputDir, "phone_393dp_selection.png").length() > 0L)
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

    @androidx.compose.runtime.Composable
    private fun TestArtwork(size: Dp = 48.dp) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0AA4EC)),
            contentAlignment = Alignment.Center,
        ) {
            Text("A", color = Color.White)
        }
    }
}
