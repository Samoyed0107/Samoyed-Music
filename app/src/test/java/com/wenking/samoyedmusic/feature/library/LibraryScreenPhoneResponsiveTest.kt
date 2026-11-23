package com.wenking.samoyedmusic.feature.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.navigation.TopLevelNavigation
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import java.io.File
import kotlin.math.abs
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
class LibraryScreenPhoneResponsiveTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phoneMy_360dp_fontScale1_0_equalRowHeightsAndReadableCards() {
        verifyPhoneCase(
            widthDp = 360,
            heightDp = 800,
            fontScale = 1.0f,
            previewFileName = "my_phone_360dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneMy_393dp_fontScale1_0_equalRowHeightsAndReadableCards() {
        verifyPhoneCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.0f,
            previewFileName = "my_phone_393dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneMy_393dp_fontScale1_3_equalRowHeightsAndReadableCards() {
        verifyPhoneCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.3f,
            previewFileName = "my_phone_393dp_1_3.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneMy_393dp_fontScale1_6_equalRowHeightsAndReadableCards() {
        verifyPhoneCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.6f,
            previewFileName = "my_phone_393dp_1_6.png",
        )
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun phoneMy_430dp_fontScale1_0_equalRowHeightsAndReadableCards() {
        verifyPhoneCase(
            widthDp = 430,
            heightDp = 932,
            fontScale = 1.0f,
            previewFileName = "my_phone_430dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w960dp-h700dp")
    fun padMy_960dp_preservesFourCardSingleRow() {
        val clickedDestinations = mutableListOf<AppDestination>()
        var refreshCount = 0
        compose.setContent {
            KugouConceptTheme {
                Column(
                    modifier = Modifier
                        .size(960.dp, 700.dp)
                        .background(Color(0xFFF8FCFF)),
                ) {
                    TopLevelNavigation(
                        currentDestination = AppDestination.Library,
                        onDestinationSelected = {},
                        onSearch = {},
                        onRecognition = {},
                        onSettings = {},
                    )
                    LibraryScreen(
                        sessionState = AccountSessionState.LoggedIn,
                        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "1967952318"),
                        musicSummary = sampleMusicSummary(),
                        ownedPlaylists = FakePlaylistCatalog.personalPlaylists,
                        onMusicEntryClick = { clickedDestinations += it },
                        onRefreshPlaylists = { refreshCount++ },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            }
        }
        compose.waitForIdle()

        val favorites = compose.onNodeWithContentDescription("收藏，26").assertIsDisplayed()
        val recent = compose.onNodeWithContentDescription("最近，21").assertIsDisplayed()
        val local = compose.onNodeWithContentDescription("本地，1").assertIsDisplayed()
        val cloud = compose.onNodeWithContentDescription("云盘，44").assertIsDisplayed()

        val bounds = listOf(favorites, recent, local, cloud).map { it.fetchSemanticsNode().boundsInRoot }
        val baseTop = bounds.first().top
        val baseHeight = bounds.first().height
        bounds.forEachIndexed { index, rect ->
            assertTrue("Pad card $index top mismatch: $bounds", abs(rect.top - baseTop) <= 1f)
            assertTrue("Pad card $index height mismatch: $bounds", abs(rect.height - baseHeight) <= 1f)
            if (index > 0) {
                assertTrue("Pad card $index should sit to the right of previous: $bounds", rect.left > bounds[index - 1].right)
            }
        }

        // The refresh action is now a single icon-only click, not an overflow submenu.
        compose.onNodeWithContentDescription("刷新").assertIsDisplayed().performClick()
        assertEquals(1, refreshCount)
        captureBitmap(File("build/outputs/r1-previews/my_pad_960dp.png"))

        favorites.performClick()
        recent.performClick()
        local.performClick()
        cloud.performClick()
        assertEquals(
            listOf(
                AppDestination.Favorites,
                AppDestination.RecentPlayback,
                AppDestination.LocalDownload,
                AppDestination.PrivateMusicCloud,
            ),
            clickedDestinations,
        )
    }

    private fun verifyPhoneCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        previewFileName: String,
    ) {
        val clickedDestinations = mutableListOf<AppDestination>()
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                KugouConceptTheme {
                    Column(
                        modifier = Modifier
                            .size(widthDp.dp, heightDp.dp)
                            .background(Color(0xFFF8FCFF)),
                    ) {
                        TopLevelNavigation(
                            currentDestination = AppDestination.Library,
                            onDestinationSelected = {},
                            onSearch = {},
                            onRecognition = {},
                            onSettings = {},
                        )
                        LibraryScreen(
                            sessionState = AccountSessionState.LoggedIn,
                            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "1967952318"),
                            musicSummary = sampleMusicSummary(),
                            ownedPlaylists = FakePlaylistCatalog.personalPlaylists,
                            onMusicEntryClick = { clickedDestinations += it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val favoritesCard = compose.onNodeWithContentDescription("收藏，26").assertIsDisplayed()
        val recentCard = compose.onNodeWithContentDescription("最近，21").assertIsDisplayed()
        val localCard = compose.onNodeWithContentDescription("本地，1").assertIsDisplayed()
        val cloudCard = compose.onNodeWithContentDescription("云盘，44").assertIsDisplayed()

        val favoritesBounds = favoritesCard.fetchSemanticsNode().boundsInRoot
        val recentBounds = recentCard.fetchSemanticsNode().boundsInRoot
        val localBounds = localCard.fetchSemanticsNode().boundsInRoot
        val cloudBounds = cloudCard.fetchSemanticsNode().boundsInRoot

        // Row 1 siblings share top & equal height
        assertTrue(
            "Row 1 tops should match ($favoritesBounds vs $recentBounds)",
            abs(favoritesBounds.top - recentBounds.top) <= 1f,
        )
        assertTrue(
            "Row 1 heights should match ($favoritesBounds vs $recentBounds)",
            abs(favoritesBounds.height - recentBounds.height) <= 1f,
        )
        assertTrue("Row 1 left card before right card", recentBounds.left > favoritesBounds.right)

        // Row 2 siblings share top & equal height, and sit below Row 1
        assertTrue(
            "Row 2 tops should match ($localBounds vs $cloudBounds)",
            abs(localBounds.top - cloudBounds.top) <= 1f,
        )
        assertTrue(
            "Row 2 heights should match ($localBounds vs $cloudBounds)",
            abs(localBounds.height - cloudBounds.height) <= 1f,
        )
        assertTrue("Row 2 left card before right card", cloudBounds.left > localBounds.right)
        assertTrue("Row 2 below Row 1", localBounds.top > favoritesBounds.bottom)
        // Every Phone card uses the same height across both rows, even without artwork.
        assertTrue(
            "Four cards must share one height: $favoritesBounds / $localBounds / $cloudBounds",
            abs(favoritesBounds.height - localBounds.height) <= 1f &&
                abs(favoritesBounds.height - cloudBounds.height) <= 1f,
        )
        val cardLabels = listOf(
            Triple("收藏", "26", favoritesBounds),
            Triple("最近", "21", recentBounds),
            Triple("本地", "1", localBounds),
            Triple("云盘", "44", cloudBounds),
        )
        val titleOffsets = cardLabels.map { (title, _, card) ->
            compose.onNodeWithText(title, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot.top - card.top
        }
        val countOffsets = cardLabels.map { (_, count, card) ->
            compose.onNodeWithText(count, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot.top - card.top
        }
        assertTrue(
            "All four title positions must match regardless of covers: $titleOffsets",
            titleOffsets.maxOrNull()!! - titleOffsets.minOrNull()!! <= 1f,
        )
        assertTrue(
            "All four number positions must match regardless of covers: $countOffsets",
            countOffsets.maxOrNull()!! - countOffsets.minOrNull()!! <= 1f,
        )

        // Verify all titles and labels are displayed, non-zero, non-overlapping, and contained in card bounds
        verifyCardTexts("收藏", "26", favoritesBounds)
        verifyCardTexts("最近", "21", recentBounds)
        verifyCardTexts("本地", "1", localBounds)
        verifyCardTexts("云盘", "44", cloudBounds)

        captureBitmap(File("build/outputs/r1-previews/$previewFileName"))

        // Verify click dispatch for all 4 cards
        favoritesCard.performClick()
        recentCard.performClick()
        localCard.performClick()
        cloudCard.performClick()
        assertEquals(
            listOf(
                AppDestination.Favorites,
                AppDestination.RecentPlayback,
                AppDestination.LocalDownload,
                AppDestination.PrivateMusicCloud,
            ),
            clickedDestinations,
        )
    }

    private fun verifyCardTexts(
        title: String,
        detail: String,
        cardBounds: Rect,
    ) {
        val titleNode = compose.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed()
        val detailNode = compose.onNodeWithText(detail, useUnmergedTree = true).assertIsDisplayed()
        val titleBounds = titleNode.fetchSemanticsNode().boundsInRoot
        val detailBounds = detailNode.fetchSemanticsNode().boundsInRoot

        assertTrue("$title width should be > 0: $titleBounds", titleBounds.width > 0f)
        assertTrue("$title height should be > 0: $titleBounds", titleBounds.height > 0f)
        assertTrue("$detail width should be > 0: $detailBounds", detailBounds.width > 0f)
        assertTrue("$detail height should be > 0: $detailBounds", detailBounds.height > 0f)

        assertTrue(
            "$detail should sit below $title without overlap: $titleBounds vs $detailBounds",
            detailBounds.top >= titleBounds.bottom - 1f,
        )
        assertTrue(
            "$title should stay within card bounds $cardBounds: $titleBounds",
            titleBounds.left >= cardBounds.left - 1f &&
                titleBounds.right <= cardBounds.right + 1f &&
                titleBounds.top >= cardBounds.top - 1f &&
                titleBounds.bottom <= cardBounds.bottom + 1f,
        )
        assertTrue(
            "$detail should stay within card bounds $cardBounds: $detailBounds",
            detailBounds.left >= cardBounds.left - 1f &&
                detailBounds.right <= cardBounds.right + 1f &&
                detailBounds.top >= cardBounds.top - 1f &&
                detailBounds.bottom <= cardBounds.bottom + 1f,
        )
    }

    private fun sampleMusicSummary(): MyMusicSummaryProjection = MyMusicSummaryProjection(
        favoriteSongCount = 26,
        recentSongCount = 21,
        localTrackCount = 1,
        cloudUploadedCount = 44,
        artworkUrlsBySource = mapOf(
            MyMusicSource.AccountCollection to listOf(null, "https://example.com/fav-back.jpg"),
            MyMusicSource.DevicePlaybackHistory to listOf("https://example.com/recent-front.jpg", null),
            MyMusicSource.DeviceLocalMedia to listOf("https://example.com/local-front.jpg", null),
            MyMusicSource.AccountPrivateCloud to emptyList(),
        ),
    )

    private fun captureBitmap(targetFile: File) {
        targetFile.parentFile?.mkdirs()
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                targetFile.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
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
}
