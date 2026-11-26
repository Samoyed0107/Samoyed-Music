package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.cloud.CloudSearchScreen
import com.wenking.samoyedmusic.feature.cloud.PrivateMusicCloudScreen
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacitySnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteSubmitResult
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.favorite.AlbumGridCard
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.LocalAlbumCollection
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadScreen
import com.wenking.samoyedmusic.feature.localmusic.Stage1ExternalLocalLibraryState
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryState
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import java.lang.reflect.Proxy
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
class VisualFifthBatchUiCCloudLocalTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun c1_cloud_phone393_f10_singleRowToolbar_andInteractions() {
        var uploadClicks = 0
        var backClicks = 0
        setHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            CloudMainHost(onUpload = { uploadClicks++ }, onBack = { backClicks++ })
        }

        assertPhoneBackAlignedAt16Dp("返回我的", 393)
        assertCloudToolbarSingleRowAndIconOnly(widthDp = 393)
        saveScreenshot("cloud_local_c1_phone_393_f10.png", 393, 852)

        // Upload callback
        compose.onNodeWithContentDescription("上传").performClick()
        compose.waitForIdle()
        assertEquals(1, uploadClicks)

        // Search -> opens inline search, Back exits inline search first
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("搜索云盘歌曲、歌手或文件名").assertIsDisplayed()
        saveScreenshot("cloud_local_c1_inline_search_393_f10.png", 393, 852)
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.waitForIdle()
        assertEquals(0, backClicks)
        compose.onNodeWithText("播放全部").assertIsDisplayed()

        // Multi-select -> opens selection mode, Back exits selection first
        compose.onNodeWithContentDescription("多选").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("全选").assertIsDisplayed()
        saveScreenshot("cloud_local_c1_selection_393_f10.png", 393, 852)
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.waitForIdle()
        assertEquals(0, backClicks)
        compose.onNodeWithText("播放全部").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun c1_cloud_phone360_f15_singleRowToolbar() {
        setHost(widthDp = 360, heightDp = 800, fontScale = 1.5f) {
            CloudMainHost()
        }

        assertPhoneBackAlignedAt16Dp("返回我的", 360)
        assertCloudToolbarSingleRowAndIconOnly(widthDp = 360)
        saveScreenshot("cloud_local_c1_phone_360_f15.png", 360, 800)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun c1_cloud_phone393_f15_singleRowToolbar() {
        setHost(widthDp = 393, heightDp = 852, fontScale = 1.5f) {
            CloudMainHost()
        }

        assertPhoneBackAlignedAt16Dp("返回我的", 393)
        assertCloudToolbarSingleRowAndIconOnly(widthDp = 393)
        saveScreenshot("cloud_local_c1_phone_393_f15.png", 393, 852)
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp")
    fun c1_cloud_phone320_f20_readableAndNonOverlapping() {
        setHost(widthDp = 320, heightDp = 720, fontScale = 2.0f) {
            CloudMainHost()
        }

        assertPhoneBackAlignedAt16Dp("返回我的", 320)
        val widthPx = with(compose.density) { 320.dp.toPx() }
        val playAll = compose.onNodeWithText("播放全部").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val count = compose.onNodeWithText("45首歌曲").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val search = compose.onNodeWithContentDescription("搜索").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val upload = compose.onNodeWithContentDescription("上传").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val manage = compose.onNodeWithContentDescription("多选").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        val rects = listOf(playAll, count, search, upload, manage)
        rects.forEach { r ->
            assertTrue("Element left < 0: $r", r.left >= -0.5f)
            assertTrue("Element right > widthPx ($widthPx): $r", r.right <= widthPx + 0.5f)
        }
        for (i in rects.indices) {
            for (j in i + 1 until rects.size) {
                assertFalseOrNoOverlap(rects[i], rects[j])
            }
        }
        saveScreenshot("cloud_local_c1_phone_320_f20.png", 320, 720)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun c1_cloud_pad1200_keepsTextActionLabels() {
        setHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            CloudMainHost()
        }

        compose.onNodeWithText("播放全部").assertIsDisplayed()
        compose.onNodeWithText("45首歌曲").assertIsDisplayed()
        compose.onNodeWithText("搜索").assertIsDisplayed()
        compose.onNodeWithText("上传").assertIsDisplayed()
        compose.onNodeWithText("多选").assertIsDisplayed()
        saveScreenshot("cloud_local_c1_pad_1200_f10.png", 1200, 800)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun c1_cloudSearchSubroute_phone393_backAt16dp() {
        val account = AccountIdentity(AccountProvider.KUGOU, "cloud-visual-c1")
        val generation = SessionGeneration(1L)
        setHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            CloudSearchScreen(
                sessionState = AccountSessionState.LoggedIn,
                state = sampleCloudContent(account, generation),
                writeState = CloudWriteState.Idle,
                downloadBackend = KugouBackend.STANDARD,
                downloadLibrary = emptyDownloadLibrary(),
                localTracks = emptyList(),
                playerState = samplePlayerState(),
                onLogin = {},
                onBack = {},
                onRetry = {},
                onDelete = { CloudWriteSubmitResult.Accepted },
                onPlayQueue = { _, _ -> },
                onPlayPause = {},
                onSongActionRequest = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        assertPhoneBackAlignedAt16Dp("返回云盘", 393)
        saveScreenshot("cloud_local_c1_search_subroute_393_f10.png", 393, 852)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun c1_uploadIcon_rendersUpwardArrowDistinctFromDownload() {
        var uploadBounds = androidx.compose.ui.geometry.Rect.Zero
        var downloadBounds = androidx.compose.ui.geometry.Rect.Zero
        setHost(widthDp = 240, heightDp = 120, fontScale = 1.0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.Upload,
                        tint = Color(0xFF0F172A),
                        modifier = Modifier
                            .size(48.dp)
                            .onGloballyPositioned { uploadBounds = it.boundsInRoot() },
                    )
                    LibraryIcon(
                        graphic = LibraryIconGraphic.Download,
                        tint = Color(0xFF0F172A),
                        modifier = Modifier
                            .size(48.dp)
                            .onGloballyPositioned { downloadBounds = it.boundsInRoot() },
                    )
                }
            }
        }

        val full = captureBitmap(240, 120)
        val upCrop = Bitmap.createBitmap(
            full,
            uploadBounds.left.roundToInt(),
            uploadBounds.top.roundToInt(),
            uploadBounds.width.roundToInt(),
            uploadBounds.height.roundToInt(),
        )
        val downCrop = Bitmap.createBitmap(
            full,
            downloadBounds.left.roundToInt(),
            downloadBounds.top.roundToInt(),
            downloadBounds.width.roundToInt(),
            downloadBounds.height.roundToInt(),
        )

        val upPixels = IntArray(upCrop.width * upCrop.height)
        val downPixels = IntArray(downCrop.width * downCrop.height)
        upCrop.getPixels(upPixels, 0, upCrop.width, 0, 0, upCrop.width, upCrop.height)
        downCrop.getPixels(downPixels, 0, downCrop.width, 0, 0, downCrop.width, downCrop.height)
        assertNotEquals("Upload and Download icons must not have identical pixels", upPixels.contentHashCode(), downPixels.contentHashCode())

        fun darkBandCount(bmp: Bitmap, yStartRatio: Float, yEndRatio: Float): Int {
            var count = 0
            val yStart = (bmp.height * yStartRatio).toInt().coerceIn(0, bmp.height - 1)
            val yEnd = (bmp.height * yEndRatio).toInt().coerceIn(yStart + 1, bmp.height)
            val xLeft = (bmp.width * 0.25f).toInt()
            val xRight = (bmp.width * 0.75f).toInt()
            val xMidLow = (bmp.width * 0.44f).toInt()
            val xMidHigh = (bmp.width * 0.56f).toInt()
            for (y in yStart until yEnd) {
                for (x in xLeft until xRight) {
                    if (x in xMidLow..xMidHigh) continue // exclude vertical shaft
                    val c = bmp.getPixel(x, y)
                    val luma = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
                    if (luma < 128) count++
                }
            }
            return count
        }

        val upUpperChevronMass = darkBandCount(upCrop, 0.14f, 0.40f)
        val upLowerChevronMass = darkBandCount(upCrop, 0.46f, 0.72f)
        val downUpperChevronMass = darkBandCount(downCrop, 0.14f, 0.40f)
        val downLowerChevronMass = darkBandCount(downCrop, 0.46f, 0.72f)

        assertTrue(
            "Upload icon should have upward chevron mass in upper band ($upUpperChevronMass > $upLowerChevronMass)",
            upUpperChevronMass > upLowerChevronMass,
        )
        assertTrue(
            "Download icon should keep downward chevron mass in lower band ($downLowerChevronMass > $downUpperChevronMass)",
            downLowerChevronMass > downUpperChevronMass,
        )

        saveBitmap("cloud_local_c1_upload_vs_download_icon.png", full)
        upCrop.recycle()
        downCrop.recycle()
        full.recycle()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun c2_local_phone393_f10_headerMoreAlignment_downloadsHidesMore_albumsAndClick() {
        val clickedAlbums = mutableListOf<LocalAlbumCollection>()
        setHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            LocalHost(onLocalAlbumSongs = { clickedAlbums += it })
        }

        // 1. Local Songs: Back at 16dp, More aligned same center Y as Back
        assertPhoneBackAlignedAt16Dp("返回我的", 393)
        val backBounds = compose.onNodeWithContentDescription("返回我的").fetchSemanticsNode().boundsInRoot
        val moreBounds = compose.onNodeWithContentDescription("本地音乐更多操作").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val backCenterY = (backBounds.top + backBounds.bottom) / 2f
        val moreCenterY = (moreBounds.top + moreBounds.bottom) / 2f
        assertTrue(
            "Local Back ($backCenterY) and More ($moreCenterY) must align vertically within 2px",
            abs(backCenterY - moreCenterY) <= 2f,
        )
        saveScreenshot("cloud_local_c2_local_songs_393_f10.png", 393, 852)

        // 2. Downloads Songs: More hidden
        compose.onNodeWithText("下载").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("本地音乐更多操作").assertDoesNotExist()
        saveScreenshot("cloud_local_c2_downloads_songs_393_f10.png", 393, 852)

        // 3. Local Albums tab: SettingsGroup card + album click fires once
        compose.onNodeWithText("本地").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("专辑").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("十一月的萧邦").assertIsDisplayed()
        compose.onNodeWithText("周杰伦 · 1 首歌曲").assertIsDisplayed()
        saveScreenshot("cloud_local_c2_local_albums_393_f10.png", 393, 852)

        compose.onNodeWithText("十一月的萧邦").performClick()
        compose.waitForIdle()
        assertEquals(1, clickedAlbums.size)
        assertEquals("十一月的萧邦", clickedAlbums.single().album)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun c2_local_phone360_f15_headerAndAlbums() {
        setHost(widthDp = 360, heightDp = 800, fontScale = 1.5f) {
            LocalHost()
        }

        assertPhoneBackAlignedAt16Dp("返回我的", 360)
        val backBounds = compose.onNodeWithContentDescription("返回我的").fetchSemanticsNode().boundsInRoot
        val moreBounds = compose.onNodeWithContentDescription("本地音乐更多操作").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val localTabBounds = compose.onNodeWithText("本地").fetchSemanticsNode().boundsInRoot
        val downloadTabBounds = compose.onNodeWithText("下载").fetchSemanticsNode().boundsInRoot
        assertTrue(abs((backBounds.top + backBounds.bottom) / 2f - (moreBounds.top + moreBounds.bottom) / 2f) <= 2f)
        assertFalseOrNoOverlap(backBounds, localTabBounds)
        assertFalseOrNoOverlap(downloadTabBounds, moreBounds)

        compose.onNodeWithText("专辑").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("十一月的萧邦").assertIsDisplayed()
        saveScreenshot("cloud_local_c2_local_albums_360_f15.png", 360, 800)
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp")
    fun c2_local_phone320_f20_headerZeroOverlap() {
        setHost(widthDp = 320, heightDp = 720, fontScale = 2.0f) {
            LocalHost()
        }

        assertPhoneBackAlignedAt16Dp("返回我的", 320)
        val backBounds = compose.onNodeWithContentDescription("返回我的").fetchSemanticsNode().boundsInRoot
        val moreBounds = compose.onNodeWithContentDescription("本地音乐更多操作").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val localTabBounds = compose.onNodeWithText("本地").fetchSemanticsNode().boundsInRoot
        val downloadTabBounds = compose.onNodeWithText("下载").fetchSemanticsNode().boundsInRoot
        assertTrue(abs((backBounds.top + backBounds.bottom) / 2f - (moreBounds.top + moreBounds.bottom) / 2f) <= 2f)
        assertFalseOrNoOverlap(backBounds, localTabBounds)
        assertFalseOrNoOverlap(downloadTabBounds, moreBounds)
        saveScreenshot("cloud_local_c2_local_header_320_f20.png", 320, 720)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun c2_local_pad1200_albumsAndHeaderUnchanged() {
        setHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            LocalHost()
        }

        compose.onNodeWithContentDescription("返回我的").assertIsDisplayed()
        compose.onNodeWithContentDescription("本地音乐更多操作").assertIsDisplayed()
        compose.onNodeWithText("专辑").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("十一月的萧邦").assertIsDisplayed()
        saveScreenshot("cloud_local_c2_local_albums_pad_1200.png", 1200, 800)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun c2_localAlbumCard_settingsGroupSurfaceDiffersFromDefault_andSquareCover() {
        var settingsBounds = androidx.compose.ui.geometry.Rect.Zero
        var defaultBounds = androidx.compose.ui.geometry.Rect.Zero
        var settingsClicks = 0
        setHost(widthDp = 393, heightDp = 300, fontScale = 1.0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFF3F8FE))
                    .padding(16.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    AlbumGridCard(
                        title = "十一月的萧邦",
                        subtitle = "周杰伦 · 1 首歌曲",
                        artworkUrl = null,
                        onClick = { settingsClicks++ },
                        modifier = Modifier
                            .width(170.dp)
                            .onGloballyPositioned { settingsBounds = it.boundsInRoot() },
                        useSettingsGroupSurface = true,
                    )
                    AlbumGridCard(
                        title = "十一月的萧邦",
                        subtitle = "周杰伦 · 1 首歌曲",
                        artworkUrl = null,
                        onClick = {},
                        modifier = Modifier
                            .width(170.dp)
                            .onGloballyPositioned { defaultBounds = it.boundsInRoot() },
                    )
                }
            }
        }

        // Verify card proportions (square 150dp cover + ~40dp text + 20dp padding -> ~220dp height for 170dp width)
        assertTrue(
            "Expected portrait card containing square cover, got ${settingsBounds.width}x${settingsBounds.height}",
            settingsBounds.height > settingsBounds.width && settingsBounds.height < settingsBounds.width * 1.6f,
        )
        assertEquals(settingsBounds.width, defaultBounds.width, 1f)

        val full = captureBitmap(393, 300)
        val settingsCrop = Bitmap.createBitmap(
            full,
            settingsBounds.left.roundToInt(),
            settingsBounds.top.roundToInt(),
            settingsBounds.width.roundToInt(),
            settingsBounds.height.roundToInt(),
        )
        val defaultCrop = Bitmap.createBitmap(
            full,
            defaultBounds.left.roundToInt(),
            defaultBounds.top.roundToInt(),
            defaultBounds.width.roundToInt(),
            defaultBounds.height.roundToInt(),
        )
        val settingsPixels = IntArray(settingsCrop.width * settingsCrop.height)
        val defaultPixels = IntArray(defaultCrop.width * defaultCrop.height)
        settingsCrop.getPixels(settingsPixels, 0, settingsCrop.width, 0, 0, settingsCrop.width, settingsCrop.height)
        defaultCrop.getPixels(defaultPixels, 0, defaultCrop.width, 0, 0, defaultCrop.width, defaultCrop.height)

        val diffCount = settingsPixels.indices.count { settingsPixels[it] != defaultPixels[it] }
        assertTrue(
            "SettingsGroup AlbumGridCard must visually differ from default M3 Card (diff pixels = $diffCount)",
            diffCount > 100,
        )

        saveBitmap("cloud_local_c2_album_card_material_compare.png", full)
        settingsCrop.recycle()
        defaultCrop.recycle()
        full.recycle()

        // Verify click on first card fires once
        compose.onAllNodesWithText("十一月的萧邦")[0].performClick()
        compose.waitForIdle()
        assertEquals(1, settingsClicks)
    }

    @Composable
    private fun CloudMainHost(
        onUpload: () -> Unit = {},
        onBack: () -> Unit = {},
    ) {
        val account = AccountIdentity(AccountProvider.KUGOU, "cloud-visual-c1")
        val generation = SessionGeneration(1L)
        val capacity = CloudCapacityState.Available(
            snapshot = CloudCapacitySnapshot(
                accountIdentity = account,
                sessionNamespace = generation.namespace,
                sessionGeneration = generation,
                usedBytes = 262_400_000L,
                totalBytes = 107_400_000_000L,
            ),
            fetchedAtMillis = 1000L,
        )
        PrivateMusicCloudScreen(
            sessionState = AccountSessionState.LoggedIn,
            state = sampleCloudContent(account, generation),
            capacityState = capacity,
            writeState = CloudWriteState.Idle,
            downloadBackend = KugouBackend.STANDARD,
            downloadLibrary = emptyDownloadLibrary(),
            playerState = samplePlayerState(),
            onLogin = {},
            onBack = onBack,
            onUpload = onUpload,
            onRetry = {},
            onDelete = { CloudWriteSubmitResult.Accepted },
            onPlayQueue = { _, _ -> },
            onQueueNext = {},
            onPlayPause = {},
            onSongActionRequest = {},
            onAddToPlaylist = {},
            modifier = Modifier.fillMaxSize(),
        )
    }

    @Composable
    private fun LocalHost(
        onLocalAlbumSongs: ((LocalAlbumCollection) -> Unit)? = null,
    ) {
        val externalLibrary = Stage1ExternalLocalLibraryState(initialTracks = FakeLocalDownloadData.localTracks)
        LocalDownloadScreen(
            playerState = samplePlayerState(),
            onBack = {},
            onPlayQueue = { _, _ -> },
            onQueueNext = {},
            onPlayPause = {},
            onSongActionRequest = {},
            externalLibrary = externalLibrary,
            downloadLibrary = emptyDownloadLibrary(),
            downloadedVideoLibraryState = VideoDownloadLibraryState.Empty,
            mediaPermissionGranted = true,
            onLocalAlbumSongs = onLocalAlbumSongs,
            modifier = Modifier.fillMaxSize(),
        )
    }

    private fun assertPhoneBackAlignedAt16Dp(contentDescription: String, screenWidthDp: Int) {
        val backBounds = compose.onNodeWithContentDescription(contentDescription)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val expectedTouchPx = with(compose.density) { 48.dp.toPx() }
        val expectedLeftPx = with(compose.density) { 16.dp.toPx() }
        assertEquals("Back touch width should be 48dp", expectedTouchPx, backBounds.width, 1.5f)
        assertEquals("Back touch left should be 16dp on $screenWidthDp", expectedLeftPx, backBounds.left, 2f)
    }

    private fun assertCloudToolbarSingleRowAndIconOnly(widthDp: Int) {
        assertTrue(compose.onAllNodesWithText("搜索").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("上传").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("多选").fetchSemanticsNodes().isEmpty())

        val playAll = compose.onNodeWithText("播放全部").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val count = compose.onNodeWithText("45首歌曲").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val search = compose.onNodeWithContentDescription("搜索").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val upload = compose.onNodeWithContentDescription("上传").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val manage = compose.onNodeWithContentDescription("多选").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        val items = listOf(playAll, count, search, upload, manage)
        val centers = items.map { (it.top + it.bottom) / 2f }
        val centerSpread = centers.max() - centers.min()
        assertTrue(
            "Cloud toolbar items on ${widthDp}dp must sit on ONE single row (centerY spread = $centerSpread, rects = $items)",
            centerSpread <= 3f,
        )
        for (i in 0 until items.lastIndex) {
            assertTrue(
                "Toolbar items must not overlap horizontally: ${items[i]} vs ${items[i + 1]}",
                items[i].right <= items[i + 1].left + 0.5f,
            )
        }
        val widthPx = with(compose.density) { widthDp.dp.toPx() }
        assertTrue("Rightmost action clipped: ${manage.right} > $widthPx", manage.right <= widthPx + 0.5f)
    }

    private fun assertFalseOrNoOverlap(
        a: androidx.compose.ui.geometry.Rect,
        b: androidx.compose.ui.geometry.Rect,
    ) {
        val horizontalOverlap = minOf(a.right, b.right) - maxOf(a.left, b.left) > 0.5f
        val verticalOverlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) > 0.5f
        assertTrue("Expected zero overlap between $a and $b", !(horizontalOverlap && verticalOverlap))
    }

    private fun sampleCloudContent(
        account: AccountIdentity,
        generation: SessionGeneration,
    ): CloudReadState.Content = CloudReadState.Content(
        CloudReadSnapshot(
            accountIdentity = account,
            sessionGeneration = generation,
            providerTotal = 45,
            orderedItems = (1..8).map { index ->
                val song = Song(
                    id = "cloud-song-$index",
                    hash = "hash-$index",
                    title = "Sample Cloud Track $index",
                    artist = "Cloud Artist $index",
                    album = "Cloud Album",
                    artworkUrl = null,
                    durationMs = 210_000L,
                    quality = AudioQuality.HighQuality,
                    playbackAccess = PlaybackAccess.Free,
                )
                CloudProviderItem(
                    membershipId = CloudMembershipId(account, "kv-$index"),
                    canonicalSong = song,
                    providerHash = "hash-$index",
                    providerStandardHash = null,
                    audioId = "audio-$index",
                    albumAudioId = "album-audio-$index",
                    rawFlag = "flag",
                    sizeBytes = 4_200_000L * index,
                    fileName = "Sample Cloud Track $index - Cloud Artist $index.flac",
                )
            },
        ),
    )

    private fun samplePlayerState() = FakePlayerController(
        queue = FakeMusicData.songs,
        initialQueueIndex = 0,
        initialPositionMs = 45_000L,
        initiallyPlaying = false,
    ).state

    private fun emptyDownloadLibrary(): ProductionDownloadLibrary = Proxy.newProxyInstance(
        ProductionDownloadLibrary::class.java.classLoader,
        arrayOf(ProductionDownloadLibrary::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getDownloadedTracks", "getDownloadedVideos", "getActiveDownloads" -> emptyList<Any>()
            "isRootReady" -> true
            "hashCode" -> 0
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "EmptyCloudLocalDownloadLibrary"
            else -> error("Unexpected download library access: ${method.name}")
        }
    } as ProductionDownloadLibrary

    private fun setHost(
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
                LocalMiniPlayerClearance provides 0.dp,
            ) {
                KugouConceptTheme {
                    Box(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun captureBitmap(widthDp: Int, heightDp: Int): Bitmap {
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
        return Bitmap.createBitmap(full, 0, 0, cropW, cropH).also { full.recycle() }
    }

    private fun saveScreenshot(fileName: String, widthDp: Int, heightDp: Int) {
        val bitmap = captureBitmap(widthDp, heightDp)
        saveBitmap(fileName, bitmap)
        bitmap.recycle()
    }

    private fun saveBitmap(fileName: String, bitmap: Bitmap) {
        val dir = File("build/reports/fifth-batch-ui-c/screenshots").apply { mkdirs() }
        val outFile = File(dir, fileName)
        outFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Screenshot missing or empty: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)
    }
}
