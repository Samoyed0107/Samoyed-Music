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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpConfirmDialog
import com.wenking.samoyedmusic.core.design.KcpNoticeDialog
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import com.wenking.samoyedmusic.feature.library.OwnedPlaylistManagementDialog
import com.wenking.samoyedmusic.feature.library.components.CollectionPickerPresentation
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionRemovalConfirmation
import com.wenking.samoyedmusic.feature.localmusic.LocalConfirmationKind
import com.wenking.samoyedmusic.feature.localmusic.LocalConfirmationRequest
import com.wenking.samoyedmusic.feature.localmusic.LocalConfirmationSurface
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.playlist.PlaylistDeleteConfirmationSurface
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadOption
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadQualityState
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadQualitySurface
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadScope
import com.wenking.samoyedmusic.feature.playlist.PlaylistRemovalConfirmationSurface
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionConfirmationSurface
import com.wenking.samoyedmusic.feature.songaction.SongActionGroup
import com.wenking.samoyedmusic.feature.songaction.SongActionId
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
class VisualDD1ModalScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun d1Modal_phone360dp_fontScale1_0() {
        var mode by mutableIntStateOf(0)
        var localConfirm = 0
        var localDismiss = 0
        var deleteConfirm = 0
        var deleteDismiss = 0
        var removalConfirm = 0
        var removalDismiss = 0

        setModalHost(widthDp = 360, heightDp = 800, fontScale = 1.0f) {
            when (mode) {
                0 -> LocalConfirmationSurface(
                    request = LocalConfirmationRequest(
                        kind = LocalConfirmationKind.DeleteDownload,
                        trackIds = listOf("local-1", "local-2"),
                        targetLabel = "已选 2 首歌曲",
                    ),
                    presentation = CollectionPickerPresentation.CompactBottomSheet,
                    onDismiss = { localDismiss++ },
                    onConfirm = { localConfirm++ },
                )
                1 -> PlaylistDeleteConfirmationSurface(
                    playlistTitle = "夜航电台",
                    windowWidthDp = 360,
                    confirmEnabled = true,
                    onConfirm = { deleteConfirm++ },
                    onDismiss = { deleteDismiss++ },
                )
                else -> PlaylistRemovalConfirmationSurface(
                    trackCount = 3,
                    windowWidthDp = 360,
                    onConfirm = { removalConfirm++ },
                    onDismiss = { removalDismiss++ },
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D1_GLOBAL_MODAL", "d1_modal_phone_360dp_1_0.png", bitmap)
        bitmap.recycle()

        assertSingleLineButtonText("取消")
        assertSingleLineButtonText("删除下载")
        assertCancelLeftConfirmRight("取消", "删除下载")
        compose.onAllNodesWithText("删除下载").onLast().performClick()
        compose.onAllNodesWithText("取消").onLast().performClick()
        compose.waitForIdle()
        assertEquals(1, localConfirm)
        assertEquals(1, localDismiss)

        mode = 1
        compose.waitForIdle()
        assertSingleLineButtonText("取消")
        assertSingleLineButtonText("确认删除")
        compose.onNodeWithText("确认删除").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertEquals(1, deleteConfirm)
        assertEquals(1, deleteDismiss)

        mode = 2
        compose.waitForIdle()
        assertSingleLineButtonText("取消")
        assertSingleLineButtonText("确认移除")
        compose.onNodeWithText("确认移除").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertEquals(1, removalConfirm)
        assertEquals(1, removalDismiss)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d1Modal_phone393dp_fontScale1_0() {
        var showLibraryRemoval by mutableStateOf(false)
        var disabledConfirmEnabled by mutableStateOf(true)
        var downloadConfirm = 0
        var downloadDismiss = 0
        var removalConfirm = 0
        var removalDismiss = 0
        var disabledConfirm = 0

        setModalHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            if (!showLibraryRemoval) {
                SongActionConfirmationSurface(
                    action = SongAction(
                        id = SongActionId.Download,
                        label = "下载",
                        destructive = false,
                        group = SongActionGroup.PersonalLibrary,
                    ),
                    songTitle = "蓝色时刻 (Blue Hour)",
                    onConfirm = { downloadConfirm++ },
                    onDismiss = { downloadDismiss++ },
                )
            } else {
                if (disabledConfirmEnabled) {
                    LibraryCollectionRemovalConfirmation(
                        title = "移出喜欢",
                        message = "确定从“我喜欢”移出已选 2 首歌曲吗？",
                        confirmLabel = "移出",
                        onConfirm = { removalConfirm++ },
                        onDismiss = { removalDismiss++ },
                    )
                } else {
                    KcpConfirmDialog(
                        title = "提交中",
                        message = "正在处理账号歌单变更，请稍候。",
                        confirmLabel = "确认删除",
                        destructive = true,
                        confirmEnabled = false,
                        onConfirm = { disabledConfirm++ },
                        onDismiss = {},
                    )
                }
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D1_GLOBAL_MODAL", "d1_modal_phone_393dp_1_0.png", bitmap)
        bitmap.recycle()

        assertCancelLeftConfirmRight("取消", "下载")
        compose.onAllNodesWithText("下载").onLast().performClick()
        compose.onAllNodesWithText("取消").onLast().performClick()
        compose.waitForIdle()
        assertEquals(1, downloadConfirm)
        assertEquals(1, downloadDismiss)

        showLibraryRemoval = true
        compose.waitForIdle()
        assertCancelLeftConfirmRight("取消", "移出")
        compose.onNodeWithText("移出").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertEquals(1, removalConfirm)
        assertEquals(1, removalDismiss)

        disabledConfirmEnabled = false
        compose.waitForIdle()
        compose.onNodeWithText("确认删除").performClick()
        compose.waitForIdle()
        assertEquals(0, disabledConfirm)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d1Modal_phone393dp_fontScale1_3() {
        var confirmCount = 0
        var dismissCount = 0
        setModalHost(widthDp = 393, heightDp = 852, fontScale = 1.3f) {
            LibraryCollectionRemovalConfirmation(
                title = "从云盘删除",
                message = "确定将《风经过的地方》从云盘移出吗？此操作无法撤销。",
                confirmLabel = "确认删除",
                onConfirm = { confirmCount++ },
                onDismiss = { dismissCount++ },
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D1_GLOBAL_MODAL", "d1_modal_phone_393dp_1_3.png", bitmap)
        bitmap.recycle()

        assertSingleLineButtonText("取消")
        assertSingleLineButtonText("确认删除")
        assertCancelLeftConfirmRight("取消", "确认删除")
        compose.onNodeWithText("确认删除").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertEquals(1, confirmCount)
        assertEquals(1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d1Modal_phone393dp_fontScale1_6() {
        var confirmCount = 0
        var dismissCount = 0
        var confirmEnabled by mutableStateOf(true)
        setModalHost(widthDp = 393, heightDp = 852, fontScale = 1.6f) {
            PlaylistDeleteConfirmationSurface(
                playlistTitle = "夜航电台",
                windowWidthDp = 393,
                confirmEnabled = confirmEnabled,
                onConfirm = { confirmCount++ },
                onDismiss = { dismissCount++ },
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D1_GLOBAL_MODAL", "d1_modal_phone_393dp_1_6.png", bitmap)
        bitmap.recycle()

        assertSingleLineButtonText("取消")
        assertSingleLineButtonText("确认删除")
        assertCancelLeftConfirmRight("取消", "确认删除")
        compose.onNodeWithText("确认删除").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertEquals(1, confirmCount)
        assertEquals(1, dismissCount)

        confirmEnabled = false
        compose.waitForIdle()
        compose.onNodeWithText("确认删除").performClick()
        compose.waitForIdle()
        assertEquals(1, confirmCount)
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d1Modal_phone430dp_fontScale1_0() {
        var dismissCount = 0
        var customNoticeDismiss = 0
        var showCustomNotice by mutableStateOf(false)
        setModalHost(widthDp = 430, heightDp = 932, fontScale = 1.0f) {
            if (!showCustomNotice) {
                LocalNoticeSurface(
                    notice = "已从本地音乐移除 2 首歌曲，歌曲文件仍保留在设备中。",
                    onDismiss = { dismissCount++ },
                )
            } else {
                KcpNoticeDialog(
                    title = "歌单已更新",
                    message = "新歌单名称已同步至账号。",
                    confirmLabel = "好的",
                    onDismiss = { customNoticeDismiss++ },
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D1_GLOBAL_MODAL", "d1_modal_phone_430dp_1_0.png", bitmap)
        bitmap.recycle()

        assertSingleLineButtonText("知道了")
        compose.onNodeWithText("知道了").performClick()
        compose.waitForIdle()
        assertEquals(1, dismissCount)

        showCustomNotice = true
        compose.waitForIdle()
        assertSingleLineButtonText("好的")
        compose.onNodeWithText("好的").performClick()
        compose.waitForIdle()
        assertEquals(1, customNoticeDismiss)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun d1Modal_pad1200dp_fontScale1_0() {
        var selectedQuality by mutableStateOf<AudioQuality?>(AudioQuality.HighQuality)
        var confirmCount = 0
        var dismissCount = 0
        val request = PlaylistDownloadRequest(
            scope = PlaylistDownloadScope.WholePlaylist,
            trackIds = listOf("track-1", "track-2", "track-3"),
        )
        val state = PlaylistDownloadQualityState.Content(
            request = request,
            tracks = emptyList(),
            options = listOf(
                PlaylistDownloadOption(
                    quality = AudioQuality.Standard,
                    label = "标准音质 (128kbps)",
                    estimatedBytes = 9_600_000L,
                    requiresPrivilege = false,
                    enabled = true,
                ),
                PlaylistDownloadOption(
                    quality = AudioQuality.HighQuality,
                    label = "高品音质 (320kbps)",
                    estimatedBytes = 24_800_000L,
                    requiresPrivilege = false,
                    enabled = true,
                ),
                PlaylistDownloadOption(
                    quality = AudioQuality.SuperQuality,
                    label = "无损音质 FLAC",
                    estimatedBytes = 86_400_000L,
                    requiresPrivilege = true,
                    enabled = false,
                    unavailableReason = "部分歌曲需开通会员后下载",
                ),
            ),
        )

        setModalHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            PlaylistDownloadQualitySurface(
                request = request,
                state = state,
                selectedQuality = selectedQuality,
                windowWidthDp = 1200,
                onQualitySelected = { selectedQuality = it },
                onRetry = {},
                onConfirm = { confirmCount++ },
                onDismiss = { dismissCount++ },
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D1_GLOBAL_MODAL", "d1_modal_pad_1200dp_1_0.png", bitmap)
        bitmap.recycle()

        assertSingleLineButtonText("取消")
        assertSingleLineButtonText("下载这些歌曲")
        assertCancelLeftConfirmRight("取消", "下载这些歌曲")
        compose.onNodeWithText("标准音质 (128kbps)").performClick()
        compose.waitForIdle()
        assertEquals(AudioQuality.Standard, selectedQuality)
        compose.onNodeWithText("下载这些歌曲").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertEquals(1, confirmCount)
        assertEquals(1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d1Modal_variants_contact_sheet() {
        var variant by mutableIntStateOf(0)
        val account = AccountIdentity(AccountProvider.KUGOU, "1967952318")
        val membership = AccountPlaylistMembership(
            "10001", null, AccountPlaylistRelationship.Owned, 0, 1, "夜航电台",
            null, null, null, null, null, 12,
            null, null, null, AccountPlaylistSystemKind.Regular, null, emptyList(),
        )
        val libraryContent = AccountLibraryPresentationState.from(
            AccountLibraryState.Content(
                AccountLibrarySnapshot(account, SessionGeneration(1), 1, listOf(membership), null),
            ),
        ) as AccountLibraryPresentationState.Content

        setModalHost(widthDp = 430, heightDp = 932, fontScale = 1.0f) {
            when (variant) {
                0 -> PlaylistDeleteConfirmationSurface(
                    playlistTitle = "夜航电台",
                    windowWidthDp = 430,
                    confirmEnabled = true,
                    onConfirm = {},
                    onDismiss = {},
                )
                1 -> SongActionConfirmationSurface(
                    action = SongAction(
                        id = SongActionId.Download,
                        label = "下载",
                        destructive = false,
                        group = SongActionGroup.PersonalLibrary,
                    ),
                    songTitle = "蓝色时刻 (Blue Hour)",
                    onConfirm = {},
                    onDismiss = {},
                )
                2 -> {
                    var renameText by remember { mutableStateOf("夜航电台") }
                    KcpConfirmDialog(
                        title = "重命名歌单",
                        message = "",
                        confirmLabel = "确认重命名",
                        destructive = false,
                        confirmEnabled = renameText.trim().isNotBlank(),
                        onConfirm = {},
                        onDismiss = {},
                    ) {
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            label = { Text("歌单名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                else -> LocalNoticeSurface(
                    notice = "已从本地音乐移除 2 首歌曲，歌曲文件仍保留在设备中。",
                    onDismiss = {},
                )
            }
        }

        val destructiveCrop = captureTopModalCrop()

        variant = 1
        compose.waitForIdle()
        val downloadCrop = captureTopModalCrop()

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { variant = 2 }
        repeat(8) {
            compose.mainClock.advanceTimeByFrame()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        val renameCrop = captureTopModalCrop(waitForIdle = false)
        compose.mainClock.autoAdvance = true

        variant = 3
        compose.waitForIdle()
        val noticeCrop = captureTopModalCrop()

        val sheet = stackLabeledCrops(
            listOf(
                "1. Destructive Confirm Dialog (Delete Playlist)" to destructiveCrop,
                "2. Primary Blue Confirm Dialog (Download Song)" to downloadCrop,
                "3. Rename Input Confirm Dialog (Owned Playlist)" to renameCrop,
                "4. Single-Button Notice Dialog (Local Notice)" to noticeCrop,
            ),
        )
        destructiveCrop.recycle()
        downloadCrop.recycle()
        renameCrop.recycle()
        noticeCrop.recycle()
        saveAndMaybeCompare("D1_GLOBAL_MODAL", "d1_modal_variants_crop.png", sheet)
        sheet.recycle()
    }

    // -------------------------------------------------------------------------
    // Harness helpers
    // -------------------------------------------------------------------------

    private fun setModalHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        modalContent: @Composable () -> Unit,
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
                                text = "Samoyed Music · Global Modal Stage",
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
                        modalContent()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertCancelLeftConfirmRight(cancelLabel: String, confirmLabel: String) {
        val cancelBounds = compose.onAllNodesWithText(cancelLabel).onLast().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val confirmBounds = compose.onAllNodesWithText(confirmLabel).onLast().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected cancel ('$cancelLabel') left of confirm ('$confirmLabel'), got cancel=$cancelBounds confirm=$confirmBounds",
            cancelBounds.left < confirmBounds.left,
        )
    }

    private fun assertSingleLineButtonText(label: String) {
        val node = compose.onAllNodesWithText(label).onLast().assertIsDisplayed().fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on '$label'", action.action?.invoke(results) == true)
        assertTrue("Expected TextLayoutResult for '$label'", results.isNotEmpty())
        assertEquals(
            "Button text '$label' must stay single-line without vertical char wrapping",
            1,
            results.first().lineCount,
        )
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
                // Bottom-sheet style full-height window: crop bottom half where sheet card sits.
                AndroidRect(0, (full.height * 0.50f).roundToInt().coerceIn(0, full.height - 1), full.width, full.height)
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
