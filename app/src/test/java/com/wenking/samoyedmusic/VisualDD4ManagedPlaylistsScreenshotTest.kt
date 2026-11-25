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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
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
import java.io.File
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
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class VisualDD4ManagedPlaylistsScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun d4Playlists_phone360dp_fontScale1_0() {
        val content = sampleContent()
        setModalHost(widthDp = 360, heightDp = 800, fontScale = 1.0f) {
            OwnedPlaylistManagementDialog(
                authority = "standard:d4-360",
                content = content,
                canDelete = true,
                canRename = true,
                writePending = false,
                writeState = AccountWriteState.Idle,
                onDelete = {},
                onRename = { _, _ -> },
                onOrderSaved = {},
                onDismiss = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D4_MANAGED_PLAYLISTS", "d4_playlists_phone_360dp_1_0.png", bitmap)
        bitmap.recycle()

        assertPlaylistRowsWideAndSingleLine()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d4Playlists_phone393dp_fontScale1_0() {
        val content = sampleContent()
        setModalHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            OwnedPlaylistManagementDialog(
                authority = "standard:d4-393",
                content = content,
                canDelete = true,
                canRename = true,
                writePending = false,
                writeState = AccountWriteState.Idle,
                onDelete = {},
                onRename = { _, _ -> },
                onOrderSaved = {},
                onDismiss = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D4_MANAGED_PLAYLISTS", "d4_playlists_phone_393dp_1_0.png", bitmap)
        bitmap.recycle()

        assertPlaylistRowsWideAndSingleLine()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d4Playlists_phone393dp_fontScale1_3() {
        val content = sampleContent()
        setModalHost(widthDp = 393, heightDp = 852, fontScale = 1.3f) {
            OwnedPlaylistManagementDialog(
                authority = "standard:d4-393-13",
                content = content,
                canDelete = true,
                canRename = true,
                writePending = false,
                writeState = AccountWriteState.Idle,
                onDelete = {},
                onRename = { _, _ -> },
                onOrderSaved = {},
                onDismiss = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D4_MANAGED_PLAYLISTS", "d4_playlists_phone_393dp_1_3.png", bitmap)
        bitmap.recycle()

        assertPlaylistRowsWideAndSingleLine()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d4Playlists_phone393dp_fontScale1_6() {
        val content = sampleContent()
        setModalHost(widthDp = 393, heightDp = 852, fontScale = 1.6f) {
            OwnedPlaylistManagementDialog(
                authority = "standard:d4-393-16",
                content = content,
                canDelete = true,
                canRename = true,
                writePending = false,
                writeState = AccountWriteState.Idle,
                onDelete = {},
                onRename = { _, _ -> },
                onOrderSaved = {},
                onDismiss = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D4_MANAGED_PLAYLISTS", "d4_playlists_phone_393dp_1_6.png", bitmap)
        bitmap.recycle()

        assertPlaylistRowsWideAndSingleLine()
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d4Playlists_phone430dp_fontScale1_0() {
        val content = sampleContent()
        setModalHost(widthDp = 430, heightDp = 932, fontScale = 1.0f) {
            OwnedPlaylistManagementDialog(
                authority = "standard:d4-430",
                content = content,
                canDelete = true,
                canRename = true,
                writePending = false,
                writeState = AccountWriteState.Idle,
                onDelete = {},
                onRename = { _, _ -> },
                onOrderSaved = {},
                onDismiss = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D4_MANAGED_PLAYLISTS", "d4_playlists_phone_430dp_1_0.png", bitmap)
        bitmap.recycle()

        assertPlaylistRowsWideAndSingleLine()
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun d4Playlists_pad1200dp_fontScale1_0() {
        val content = sampleContent()
        setModalHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            OwnedPlaylistManagementDialog(
                authority = "standard:d4-1200",
                content = content,
                canDelete = true,
                canRename = true,
                writePending = false,
                writeState = AccountWriteState.Idle,
                onDelete = {},
                onRename = { _, _ -> },
                onOrderSaved = {},
                onDismiss = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D4_MANAGED_PLAYLISTS", "d4_playlists_pad_1200dp_1_0.png", bitmap)
        bitmap.recycle()

        assertPlaylistRowsWideAndSingleLine()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d4Playlists_rows_and_states_contact_sheet() {
        val content = sampleContent()
        var hostWidthDp by mutableIntStateOf(360)
        var hostFontScale by mutableFloatStateOf(1.0f)
        var authority by mutableStateOf("standard:d4-sheet-360")

        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = hostWidthDp
                screenHeightDp = 852
                fontScale = hostFontScale
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = hostFontScale),
            ) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .size(hostWidthDp.dp, 852.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xFFF6FAFF), Color(0xFFEAF4FF)),
                                ),
                            ),
                    ) {
                        OwnedPlaylistManagementDialog(
                            authority = authority,
                            content = content,
                            canDelete = true,
                            canRename = true,
                            writePending = false,
                            writeState = AccountWriteState.Idle,
                            onDelete = {},
                            onRename = { _, _ -> },
                            onOrderSaved = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val crop360 = captureTopModalCrop()

        hostWidthDp = 393
        hostFontScale = 1.0f
        authority = "standard:d4-sheet-393-selected"
        compose.waitForIdle()
        val checkboxes = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        checkboxes[1].performClick()
        checkboxes[2].performClick()
        compose.waitForIdle()
        val crop393Selected = captureTopModalCrop()

        hostWidthDp = 393
        hostFontScale = 1.6f
        authority = "standard:d4-sheet-393-16"
        compose.waitForIdle()
        val crop393Large = captureTopModalCrop()

        val sheet = stackLabeledCrops(
            listOf(
                "1. Phone 360dp Playlist Rows (1.0x)" to crop360,
                "2. Phone 393dp Playlist Rows · 2 Selected (1.0x)" to crop393Selected,
                "3. Phone 393dp Playlist Rows (fontScale=1.6x)" to crop393Large,
            ),
        )
        crop360.recycle()
        crop393Selected.recycle()
        crop393Large.recycle()
        saveAndMaybeCompare("D4_MANAGED_PLAYLISTS", "d4_playlists_rows_crop.png", sheet)
        sheet.recycle()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d4Playlists_selectAllDeleteRenameDragAndWritePendingWorkEndToEnd() {
        val content = sampleContent()
        var deleteTargets: List<String>? = null
        var renamedPair: Pair<String, String>? = null
        var savedOrder: List<String>? = null
        var dismissedCount = 0
        var writePending by mutableStateOf(false)
        var authority by mutableStateOf("standard:d4-behavior-delete")

        setModalHost(widthDp = 393, heightDp = 852, fontScale = 1.0f) {
            OwnedPlaylistManagementDialog(
                authority = authority,
                content = content,
                canDelete = true,
                canRename = true,
                writePending = writePending,
                writeState = if (writePending) AccountWriteState.Pending(operationGeneration = 1L) else AccountWriteState.Idle,
                onDelete = { deleteTargets = it },
                onRename = { id, name -> renamedPair = id to name },
                onOrderSaved = { savedOrder = it },
                onDismiss = { dismissedCount++ },
            )
        }

        // 1. Select All -> Delete Selected -> Confirm Delete
        compose.onNodeWithText("全选 (0/6)").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("全选 (6/6)").assertIsDisplayed()
        compose.onNodeWithText("删除所选").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("确认删除歌单").assertIsDisplayed()
        compose.onNodeWithText("确认删除").performClick()
        compose.waitForIdle()
        assertEquals(listOf("101", "102", "103", "104", "105", "106"), deleteTargets)

        // 2. Rename flow (fresh authority so submitted=false)
        authority = "standard:d4-behavior-rename"
        compose.waitForIdle()
        compose.onAllNodesWithText("重命名").onFirst().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("重命名歌单").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("夜航歌单")
        compose.waitForIdle()
        compose.onNodeWithText("确认重命名").performClick()
        compose.waitForIdle()
        assertEquals("101" to "夜航歌单", renamedPair)

        // 3. Drag reorder + Done saves new order (fresh authority)
        authority = "standard:d4-behavior-drag"
        compose.waitForIdle()
        val slotPx = with(compose.density) { 76.dp.toPx() }
        compose.onNodeWithTag("owned-playlist-drag-101").performTouchInput {
            down(center)
            moveBy(Offset(0f, slotPx * 0.5f))
            moveBy(Offset(0f, slotPx * 0.8f))
            moveBy(Offset(0f, slotPx * 0.8f))
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithText("完成").performClick()
        compose.waitForIdle()
        val orderAfterDrag = requireNotNull(savedOrder)
        assertEquals(6, orderAfterDrag.size)
        assertNotEquals("101", orderAfterDrag.first())
        assertEquals(1, dismissedCount)

        // 4. writePending = true disables rename/delete/done
        authority = "standard:d4-behavior-pending"
        deleteTargets = null
        renamedPair = null
        savedOrder = null
        writePending = true
        compose.waitForIdle()
        compose.onAllNodesWithText("重命名").onFirst().performClick()
        compose.onNodeWithText("删除所选").performClick()
        compose.onNodeWithText("完成").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("重命名歌单").assertDoesNotExist()
        compose.onNodeWithText("确认删除歌单").assertDoesNotExist()
        assertEquals(null, deleteTargets)
        assertEquals(null, renamedPair)
        assertEquals(null, savedOrder)
    }

    // -------------------------------------------------------------------------
    // Geometry & sample data helpers
    // -------------------------------------------------------------------------

    private fun assertPlaylistRowsWideAndSingleLine() {
        val minWidthPx = with(compose.density) { 75.dp.toPx() }
        listOf(
            "恢复歌单",
            "风流千古",
            "Electronic music",
            "纯音乐",
            "华语",
            "我的2022概念版年度歌单",
            "420 首",
            "17 首",
            "222 首",
        ).forEach { label ->
            val node = compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode()
            assertTrue(
                "Expected '$label' width >= ${minWidthPx}px (75.dp), got ${node.boundsInRoot.width}px",
                node.boundsInRoot.width >= minWidthPx,
            )
            val results = mutableListOf<TextLayoutResult>()
            val action = node.config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult on '$label'", action.action?.invoke(results) == true)
            assertTrue("Expected TextLayoutResult for '$label'", results.isNotEmpty())
            assertEquals(
                "Expected '$label' on 1 line without vertical wrapping, got ${results.first().lineCount}",
                1,
                results.first().lineCount,
            )
        }
    }

    private fun sampleContent(): AccountLibraryPresentationState.Content {
        val account = AccountIdentity(AccountProvider.KUGOU, "1967952318")
        val playlists = listOf(
            owned("101", "恢复歌单", 420),
            owned("102", "风流千古", 17),
            owned("103", "Electronic music", 222),
            owned("104", "纯音乐", 73),
            owned("105", "华语", 259),
            owned("106", "我的2022概念版年度歌单", 10),
        )
        return AccountLibraryPresentationState.from(
            AccountLibraryState.Content(
                AccountLibrarySnapshot(
                    accountIdentity = account,
                    sessionGeneration = SessionGeneration(1),
                    totalVersion = 1L,
                    playlists = playlists,
                    favorites = null,
                ),
            ),
        ) as AccountLibraryPresentationState.Content
    }

    private fun owned(id: String, title: String, songCount: Int) = AccountPlaylistMembership(
        providerListId = id,
        canonicalPlaylist = null,
        relationship = AccountPlaylistRelationship.Owned,
        providerType = 0,
        providerListVersion = 1,
        title = title,
        description = null,
        artworkUrl = null,
        creator = null,
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = songCount,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Regular,
        providerDefaultFlag = null,
        tags = emptyList(),
    )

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
                                text = "Samoyed Music · Managed Playlists Stage",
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
