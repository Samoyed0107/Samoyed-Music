package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect as AndroidRect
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
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadScreen
import com.wenking.samoyedmusic.feature.localmusic.LocalImportScanSnapshot
import com.wenking.samoyedmusic.feature.localmusic.LocalImportSurface
import com.wenking.samoyedmusic.feature.localmusic.LocalImportUiState
import com.wenking.samoyedmusic.feature.localmusic.LocalImportUiStateOwner
import com.wenking.samoyedmusic.feature.localmusic.Stage1ExternalLocalLibraryState
import com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScope
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMembership
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.reconcileLocalAssets
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryState
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import java.lang.reflect.Proxy
import kotlin.math.roundToInt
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
class VisualDD2LocalScanImportScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun d2Local_phone360dp_step3_fontScale1_0() {
        val owner = sampleResultsOwner()
        setHost(widthDp = 360, heightDp = 800, fontScale = 1.0f) {
            LocalImportSurface(
                owner = owner,
                onRequestPermission = {},
                onOpenSettings = {},
                onScanRequested = {},
                onConfirmImport = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D2_LOCAL_SCAN_IMPORT", "d2_local_phone_360dp_1_0.png", bitmap)
        bitmap.recycle()

        assertSummaryNotSqueezed("扫描到 24 个音频 · 4 首可导入 · 已选择 3 首", maxLines = 2)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d2Local_phone393dp_step3_fontScale1_0() {
        val owner = sampleResultsOwner()
        setHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            LocalImportSurface(
                owner = owner,
                onRequestPermission = {},
                onOpenSettings = {},
                onScanRequested = {},
                onConfirmImport = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D2_LOCAL_SCAN_IMPORT", "d2_local_phone_393dp_1_0.png", bitmap)
        bitmap.recycle()

        assertSummaryNotSqueezed("扫描到 24 个音频 · 4 首可导入 · 已选择 3 首", maxLines = 2)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d2Local_phone393dp_step3_fontScale1_3() {
        val owner = sampleResultsOwner()
        setHost(widthDp = 393, heightDp = 852, fontScale = 1.3f) {
            LocalImportSurface(
                owner = owner,
                onRequestPermission = {},
                onOpenSettings = {},
                onScanRequested = {},
                onConfirmImport = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D2_LOCAL_SCAN_IMPORT", "d2_local_phone_393dp_1_3.png", bitmap)
        bitmap.recycle()

        assertSummaryNotSqueezed("扫描到 24 个音频 · 4 首可导入 · 已选择 3 首", maxLines = 2)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d2Local_phone393dp_step3_fontScale1_6() {
        val owner = sampleResultsOwner()
        setHost(widthDp = 393, heightDp = 852, fontScale = 1.6f) {
            LocalImportSurface(
                owner = owner,
                onRequestPermission = {},
                onOpenSettings = {},
                onScanRequested = {},
                onConfirmImport = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D2_LOCAL_SCAN_IMPORT", "d2_local_phone_393dp_1_6.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithText("导入所选歌曲").assertIsDisplayed()
        compose.onNodeWithText("调整范围").assertIsDisplayed()
        compose.onNodeWithText("全选当前可导入结果").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d2Local_phone430dp_step2_fontScale1_0() {
        val owner = LocalImportUiStateOwner(LocalImportUiState.FolderScope(FolderPolicy.Default)).apply {
            open()
        }
        var scannedPolicy: FolderPolicy? = null
        setHost(widthDp = 430, heightDp = 932, fontScale = 1.0f) {
            LocalImportSurface(
                owner = owner,
                onRequestPermission = {},
                onOpenSettings = {},
                onScanRequested = { scannedPolicy = it },
                onConfirmImport = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D2_LOCAL_SCAN_IMPORT", "d2_local_phone_430dp_1_0.png", bitmap)
        bitmap.recycle()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("播客"))
        compose.waitForIdle()
        compose.onNodeWithText("播客").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("开始扫描").performClick()
        compose.waitForIdle()
        assertEquals(
            setOf(FolderCategory.Music, FolderCategory.Download, FolderCategory.Podcasts),
            scannedPolicy?.enabledCategories,
        )
        assertTrue(owner.state is LocalImportUiState.Scanning)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun d2Local_pad1200dp_step3_fontScale1_0() {
        val owner = sampleResultsOwner()
        setHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            LocalImportSurface(
                owner = owner,
                onRequestPermission = {},
                onOpenSettings = {},
                onScanRequested = {},
                onConfirmImport = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D2_LOCAL_SCAN_IMPORT", "d2_local_pad_1200dp_1_0.png", bitmap)
        bitmap.recycle()

        assertSummaryNotSqueezed("扫描到 24 个音频 · 4 首可导入 · 已选择 3 首", maxLines = 1)
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d2Local_threeSteps_and_localList_contact_sheet() {
        var step by mutableIntStateOf(0)
        val permissionOwner = LocalImportUiStateOwner(LocalImportUiState.PermissionNotRequested()).apply { open() }
        val scopeOwner = LocalImportUiStateOwner(LocalImportUiState.FolderScope(FolderPolicy.Default)).apply { open() }
        val resultsOwner = sampleResultsOwner()
        val screenImportOwner = LocalImportUiStateOwner(LocalImportUiState.FolderScope(FolderPolicy.Default))
        val externalLibrary = Stage1ExternalLocalLibraryState(initialTracks = FakeLocalDownloadData.localTracks)
        val playerState = FakePlayerController(emptyList()).state
        val downloadLibrary = emptyDownloadLibrary()

        setHost(widthDp = 430, heightDp = 932, fontScale = 1.0f, showBackdrop = false) {
            when (step) {
                0 -> LocalDownloadScreen(
                    playerState = playerState,
                    onBack = {},
                    onPlayQueue = { _, _ -> },
                    onQueueNext = {},
                    onPlayPause = {},
                    onSongActionRequest = {},
                    externalLibrary = externalLibrary,
                    downloadLibrary = downloadLibrary,
                    downloadedVideoLibraryState = VideoDownloadLibraryState.Empty,
                    mediaPermissionGranted = true,
                    localImportStateOwner = screenImportOwner,
                )
                1 -> LocalImportSurface(
                    owner = permissionOwner,
                    onRequestPermission = {},
                    onOpenSettings = {},
                    onScanRequested = {},
                    onConfirmImport = {},
                )
                2 -> LocalImportSurface(
                    owner = scopeOwner,
                    onRequestPermission = {},
                    onOpenSettings = {},
                    onScanRequested = {},
                    onConfirmImport = {},
                )
                else -> LocalImportSurface(
                    owner = resultsOwner,
                    onRequestPermission = {},
                    onOpenSettings = {},
                    onScanRequested = {},
                    onConfirmImport = {},
                )
            }
        }

        compose.onNodeWithText("扫描设备中的歌曲").assertDoesNotExist()
        val localListFull = captureComposeBitmap()

        step = 1
        compose.waitForIdle()
        val step1Crop = captureTopModalCrop()

        step = 2
        compose.waitForIdle()
        val step2Crop = captureTopModalCrop()

        step = 3
        compose.waitForIdle()
        val step3Crop = captureTopModalCrop()

        val sheet = stackLabeledCrops(
            listOf(
                "0. Local Songs Screen (Top-Right More Entry & Song List)" to localListFull,
                "1. Step 1 · Audio Permission Request" to step1Crop,
                "2. Step 2 · Folder Scope Selection" to step2Crop,
                "3. Step 3 · Scan Results & Selection" to step3Crop,
            ),
        )
        localListFull.recycle()
        step1Crop.recycle()
        step2Crop.recycle()
        step3Crop.recycle()
        saveAndMaybeCompare("D2_LOCAL_SCAN_IMPORT", "d2_local_three_steps_crop.png", sheet)
        sheet.recycle()
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d2Local_allThreeLocalTabs_andEmptyList_openImportViaMoreButton_andNoFooter() {
        var useEmptyLibrary by mutableStateOf(false)
        val populatedLibrary = Stage1ExternalLocalLibraryState(initialTracks = FakeLocalDownloadData.localTracks)
        val emptyLibrary = Stage1ExternalLocalLibraryState(initialTracks = emptyList())
        val playerState = FakePlayerController(emptyList()).state
        val downloadLibrary = emptyDownloadLibrary()
        val importOwner = LocalImportUiStateOwner(LocalImportUiState.PermissionNotRequested())

        setHost(widthDp = 430, heightDp = 932, fontScale = 1.0f, showBackdrop = false) {
            LocalDownloadScreen(
                playerState = playerState,
                onBack = {},
                onPlayQueue = { _, _ -> },
                onQueueNext = {},
                onPlayPause = {},
                onSongActionRequest = {},
                externalLibrary = if (useEmptyLibrary) emptyLibrary else populatedLibrary,
                downloadLibrary = downloadLibrary,
                downloadedVideoLibraryState = VideoDownloadLibraryState.Empty,
                mediaPermissionGranted = true,
                localImportStateOwner = importOwner,
            )
        }

        listOf(false, true).forEach { empty ->
            useEmptyLibrary = empty
            compose.waitForIdle()
            listOf("歌曲", "歌手", "专辑").forEach { tabLabel ->
                compose.onNodeWithText(tabLabel).performClick()
                compose.waitForIdle()
                compose.onNodeWithText("扫描设备中的歌曲").assertDoesNotExist()
                assertFalse(importOwner.isOpen)

                compose.onNodeWithContentDescription("本地音乐更多操作").performClick()
                compose.waitForIdle()
                compose.onNodeWithText("扫描歌曲").performClick()
                compose.waitForIdle()
                assertTrue("Expected import modal open on tab '$tabLabel' (empty=$empty)", importOwner.isOpen)
                compose.onNodeWithText("扫描本地歌曲").assertIsDisplayed()

                compose.onAllNodesWithText("关闭").onLast().performClick()
                compose.waitForIdle()
                assertFalse(importOwner.isOpen)
            }
        }
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d2Local_threeStepStateTransitionsAndCallbacksWorkEndToEnd() {
        var permissionRequests = 0
        var settingsOpens = 0
        var scannedPolicy: FolderPolicy? = null
        var confirmedKeys: Set<MediaStoreAssetKey>? = null

        val song1 = asset(
            id = 301L,
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            durationMs = 269_000L,
            category = FolderCategory.Music,
            relativePath = "Music/Concept Pad",
            declaredFormat = "FLAC",
            fileName = "晴天.flac",
        )
        val song2 = asset(
            id = 302L,
            title = "蓝色时刻",
            artist = "林屿",
            album = "蓝色时刻",
            durationMs = 238_000L,
            category = FolderCategory.Download,
            relativePath = "Download/Audio",
            declaredFormat = "AAC",
            fileName = "蓝色时刻.m4a",
        )
        val snapshot = LocalImportScanSnapshot(
            folderPolicy = FolderPolicy.Default,
            discoveredAudioCount = 2,
            reconciliation = reconcileLocalAssets(
                discoveredAssets = listOf(song1, song2),
                importedMemberships = emptyList(),
                folderPolicy = FolderPolicy.Default,
            ),
        )
        val owner = LocalImportUiStateOwner(LocalImportUiState.PermissionNotRequested()).apply { open() }

        setHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            LocalImportSurface(
                owner = owner,
                onRequestPermission = { permissionRequests++ },
                onOpenSettings = { settingsOpens++ },
                onScanRequested = { scannedPolicy = it },
                onConfirmImport = { confirmedKeys = it },
            )
        }

        // Step 1: PermissionNotRequested -> PermissionDenied(Temporary) -> PermissionDenied(Permanent) -> Granted
        compose.onNodeWithText("允许访问音频").performClick()
        compose.waitForIdle()
        assertEquals(1, permissionRequests)

        compose.runOnUiThread { owner.onPermissionDenied(permanently = false) }
        compose.waitForIdle()
        compose.onNodeWithText("重新请求权限").performClick()
        compose.waitForIdle()
        assertEquals(2, permissionRequests)

        compose.runOnUiThread { owner.onPermissionDenied(permanently = true) }
        compose.waitForIdle()
        compose.onNodeWithText("前往设置").performClick()
        compose.waitForIdle()
        assertEquals(1, settingsOpens)

        // Step 2: FolderScope -> toggle -> StartScan
        compose.runOnUiThread { owner.onPermissionGranted() }
        compose.waitForIdle()
        assertTrue(owner.state is LocalImportUiState.FolderScope)
        compose.onNodeWithText("音乐").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("播客"))
        compose.waitForIdle()
        compose.onNodeWithText("播客").assertIsDisplayed()
        compose.onNodeWithText("开始扫描").performClick()
        compose.waitForIdle()
        assertEquals(FolderPolicy.Default, scannedPolicy)
        assertTrue(owner.state is LocalImportUiState.Scanning)

        // Step 3: Results -> Select All -> Clear -> Select All -> Import Confirmation -> Confirm
        compose.runOnUiThread { owner.publishScanResult(snapshot) }
        compose.waitForIdle()
        assertTrue(owner.state is LocalImportUiState.Results)

        compose.onNodeWithText("全选当前可导入结果").performClick()
        compose.waitForIdle()
        assertEquals(2, owner.selectedCount)

        compose.onNodeWithText("清除选择").performClick()
        compose.waitForIdle()
        assertEquals(0, owner.selectedCount)

        compose.onNodeWithText("调整范围").performClick()
        compose.waitForIdle()
        assertTrue(owner.state is LocalImportUiState.FolderScope)

        compose.runOnUiThread { owner.publishScanResult(snapshot) }
        compose.waitForIdle()
        compose.onNodeWithText("全选当前可导入结果").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("导入所选歌曲").performClick()
        compose.waitForIdle()
        assertTrue(owner.state is LocalImportUiState.ConfirmImport)

        val cancelBounds = compose.onNodeWithText("取消").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val confirmBounds = compose.onAllNodesWithText("确认导入").onLast().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected cancel left of confirm, got cancel=$cancelBounds confirm=$confirmBounds",
            cancelBounds.left < confirmBounds.left,
        )

        compose.onAllNodesWithText("确认导入").onLast().performClick()
        compose.waitForIdle()
        assertEquals(setOf(song1.key, song2.key), confirmedKeys)
        assertTrue(owner.state is LocalImportUiState.Importing)
    }

    // -------------------------------------------------------------------------
    // Sample state & harness helpers
    // -------------------------------------------------------------------------

    private fun assertSummaryNotSqueezed(summaryText: String, maxLines: Int) {
        val node = compose.onNodeWithText(summaryText).assertIsDisplayed().fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on summary", action.action?.invoke(results) == true)
        assertTrue("Expected TextLayoutResult on summary", results.isNotEmpty())
        assertTrue(
            "Expected summary to stay <= $maxLines lines without narrow vertical column wrapping, got ${results.first().lineCount}",
            results.first().lineCount <= maxLines,
        )
    }

    private fun sampleResultsOwner(): LocalImportUiStateOwner {
        val song1 = asset(
            id = 101L,
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            durationMs = 269_000L,
            category = FolderCategory.Music,
            relativePath = "Music/Concept Pad",
            declaredFormat = "FLAC",
            fileName = "晴天.flac",
        )
        val song2 = asset(
            id = 102L,
            title = "夜曲",
            artist = "周杰伦",
            album = "十一月的萧邦",
            durationMs = 226_000L,
            category = FolderCategory.Music,
            relativePath = "Music/Concept Pad",
            declaredFormat = "MP3",
            fileName = "夜曲.mp3",
        )
        val shortClip = asset(
            id = 103L,
            title = "通知提示音_短片段",
            artist = "未知歌手",
            album = "系统录音",
            durationMs = 24_000L,
            category = FolderCategory.Music,
            relativePath = "Music/Concept Pad",
            declaredFormat = "MP3",
            fileName = "提示音.mp3",
        )
        val importedTrack = asset(
            id = 104L,
            title = "枫",
            artist = "周杰伦",
            album = "十一月的萧邦",
            durationMs = 275_000L,
            category = FolderCategory.Music,
            relativePath = "Music/Concept Pad",
            declaredFormat = "FLAC",
            fileName = "枫.flac",
        )
        val song3 = asset(
            id = 201L,
            title = "蓝色时刻 (Blue Hour)",
            artist = "林屿",
            album = "蓝色时刻",
            durationMs = 238_000L,
            category = FolderCategory.Download,
            relativePath = "Download/Audio",
            declaredFormat = "AAC",
            fileName = "蓝色时刻.m4a",
        )
        val song4 = asset(
            id = 202L,
            title = "白色海岸线",
            artist = "北纬二十二度",
            album = "沿海公路",
            durationMs = 204_000L,
            category = FolderCategory.Download,
            relativePath = "Download/Audio",
            declaredFormat = "FLAC",
            fileName = "白色海岸线.flac",
        )
        val reconciliation = reconcileLocalAssets(
            discoveredAssets = listOf(song1, song2, shortClip, importedTrack, song3, song4),
            importedMemberships = listOf(ImportedMembership(importedTrack.key)),
            folderPolicy = FolderPolicy.Default,
        )
        return LocalImportUiStateOwner(
            LocalImportUiState.Results(
                LocalImportScanSnapshot(
                    folderPolicy = FolderPolicy.Default,
                    discoveredAudioCount = 24,
                    reconciliation = reconciliation,
                ),
            ),
        ).apply {
            open()
            toggleCandidate(song1.key)
            toggleCandidate(song2.key)
            toggleCandidate(song4.key)
        }
    }

    private fun asset(
        id: Long,
        title: String,
        artist: String,
        album: String,
        durationMs: Long?,
        category: FolderCategory,
        relativePath: String,
        declaredFormat: String,
        fileName: String,
        format: FormatEligibility = FormatEligibility.Supported,
    ) = DiscoveredAsset(
        key = MediaStoreAssetKey("external_primary", id),
        contentUri = ContentUri("content://media/external_primary/audio/media/$id"),
        durationMs = durationMs,
        folderScope = FolderScope(category, relativePath),
        formatEligibility = format,
        declaredFormat = declaredFormat,
        title = title,
        artist = artist,
        album = album,
        fileName = fileName,
    )

    private fun emptyDownloadLibrary(): ProductionDownloadLibrary = Proxy.newProxyInstance(
        ProductionDownloadLibrary::class.java.classLoader,
        arrayOf(ProductionDownloadLibrary::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getDownloadedTracks", "getDownloadedVideos", "getActiveDownloads" -> emptyList<Any>()
            "isRootReady" -> true
            "hashCode" -> 0
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "EmptyVisualDD2DownloadLibrary"
            else -> error("Unexpected download library access: ${method.name}")
        }
    } as ProductionDownloadLibrary

    private fun setHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        showBackdrop: Boolean = true,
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
                        if (showBackdrop) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "Samoyed Music · Local Scan & Import Stage",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF1E293B),
                                )
                                Text(
                                    text = "${widthDp}x${heightDp}dp · fontScale=$fontScale",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF64748B),
                                )
                            }
                        }
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun captureComposeBitmap(waitForIdle: Boolean = true): Bitmap {
        val block: () -> Bitmap = {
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
        return if (waitForIdle) compose.runOnIdle(block) else compose.runOnUiThread(block)
    }

    private fun captureTopModalCrop(padPx: Int = 24, waitForIdle: Boolean = true): Bitmap {
        val full = captureComposeBitmap(waitForIdle = waitForIdle)
        val resolveRect: () -> AndroidRect = {
            val decorView = compose.activity.window.decorView
            val topView = windowRootViews().lastOrNull {
                it !== decorView && it.isShown && it.width > 0 && it.height > 0
            }
            if (topView != null && (topView.width < full.width || topView.height < full.height)) {
                val dx = ((full.width - topView.width) / 2f).roundToInt().coerceAtLeast(0)
                val dy = ((full.height - topView.height) / 2f).roundToInt().coerceAtLeast(0)
                AndroidRect(
                    (dx - padPx).coerceIn(0, full.width - 1),
                    (dy - padPx).coerceIn(0, full.height - 1),
                    (dx + topView.width + padPx).coerceIn(1, full.width),
                    (dy + topView.height + padPx).coerceIn(1, full.height),
                )
            } else {
                AndroidRect(0, 0, full.width, full.height)
            }
        }
        val cropRect = if (waitForIdle) compose.runOnIdle(resolveRect) else compose.runOnUiThread(resolveRect)
        val cropped = Bitmap.createBitmap(
            full,
            cropRect.left,
            cropRect.top,
            (cropRect.width()).coerceAtLeast(1),
            (cropRect.height()).coerceAtLeast(1),
        )
        full.recycle()
        return cropped
    }

    private fun windowRootViews(): List<View> {
        val wmgClass = Class.forName("android.view.WindowManagerGlobal")
        val wmg = wmgClass.getMethod("getInstance").invoke(null)
        val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (viewsField.get(wmg) as? List<View>).orEmpty()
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
