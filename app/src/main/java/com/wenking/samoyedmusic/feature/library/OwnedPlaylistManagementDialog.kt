package com.wenking.samoyedmusic.feature.library

import android.content.Context
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.KcpConfirmDialog
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Strictly account-owned, regular, numeric provider membership identities. */
internal fun manageableOwnedPlaylists(content: AccountLibraryPresentationState.Content?): List<AccountPlaylistPresentation> =
    content?.owned.orEmpty().filter { row ->
        row.membership.relationship == AccountPlaylistRelationship.Owned &&
            row.membership.systemKind == AccountPlaylistSystemKind.Regular &&
            row.routeRef.providerListId.toLongOrNull()?.let { it > 0L } == true &&
            row.membership.providerListId == row.routeRef.providerListId
    }.distinctBy { it.routeRef.providerListId }

internal fun orderedOwnedIds(available: List<String>, saved: List<String>): List<String> {
    val unique = available.distinct()
    return saved.distinct().filter { it in unique } + unique.filterNot { it in saved }
}

internal fun moveOwnedId(ids: List<String>, from: String, to: String): List<String> {
    if (from == to || from !in ids || to !in ids) return ids
    val result = ids.toMutableList()
    val fromIndex = result.indexOf(from)
    val toIndex = result.indexOf(to)
    result.removeAt(fromIndex)
    result.add(toIndex, from)
    return result
}

/**
 * Keep the finger's visual offset continuous when the dragged row changes slots.
 * Consume one complete item slot (row height plus item spacing) per swap; residual remains relative to the
 * new slot. The >half-row threshold prevents immediate reverse-jitter.
 */
internal data class OwnedDragPlacement(val order: List<String>, val residualPx: Float)

internal fun reorderOwnedDrag(
    ids: List<String>,
    draggedId: String,
    displacementPx: Float,
    slotStepPx: Float,
): OwnedDragPlacement {
    if (draggedId !in ids || !displacementPx.isFinite() ||
        !slotStepPx.isFinite() || slotStepPx <= 0f
    ) return OwnedDragPlacement(ids, 0f)
    var ordered = ids
    var residual = displacementPx
    val threshold = slotStepPx * 0.55f
    while (kotlin.math.abs(residual) >= threshold) {
        val index = ordered.indexOf(draggedId)
        val direction = if (residual > 0f) 1 else -1
        val next = index + direction
        if (next !in ordered.indices) break
        ordered = moveOwnedId(ordered, draggedId, ordered[next])
        residual -= direction * slotStepPx
    }
    return OwnedDragPlacement(ordered, residual)
}

/**
 * Real pointer gesture primitive kept separate from list-order arithmetic so
 * instrumented Compose tests can exercise direct-touch drag admission.
 */
@Composable
internal fun OwnedPlaylistDragHandle(
    id: String,
    authority: String,
    enabled: Boolean,
    onStart: () -> Unit,
    onDelta: (Float) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit = onEnd,
) {
    val enabledNow = rememberUpdatedState(enabled)
    val startNow = rememberUpdatedState(onStart)
    val deltaNow = rememberUpdatedState(onDelta)
    val endNow = rememberUpdatedState(onEnd)
    val cancelNow = rememberUpdatedState(onCancel)
    Box(
        modifier = Modifier
            .size(36.dp)
            .testTag("owned-playlist-drag-$id")
            .pointerInput(id, authority) {
                detectDragGestures(
                    onDragStart = { if (enabledNow.value) startNow.value() },
                    onDragEnd = { endNow.value() },
                    onDragCancel = { cancelNow.value() },
                    onDrag = { change, amount ->
                        if (enabledNow.value) {
                            change.consume()
                            deltaNow.value(amount.y)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "☰",
            color = if (enabled) Color(0xFF66758C) else Color(0xFFCCD6E0),
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

internal class OwnedPlaylistLocalOrder(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("owned_playlist_local_order_v1", Context.MODE_PRIVATE)
    private fun key(authority: String): String = "order_" + authority.toByteArray(Charsets.UTF_8)
        .joinToString("") { "%02x".format(it) }
    fun read(authority: String): List<String> = prefs.getString(key(authority), null)
        ?.split(",")?.filter { it.toLongOrNull()?.let { id -> id > 0L } == true }.orEmpty().distinct()
    fun save(authority: String, ids: List<String>) {
        prefs.edit().putString(key(authority), ids.distinct().joinToString(",")).apply()
    }
}

@Composable
internal fun OwnedPlaylistManagementDialog(
    authority: String,
    content: AccountLibraryPresentationState.Content,
    canDelete: Boolean,
    canRename: Boolean,
    writePending: Boolean,
    writeState: AccountWriteState,
    onDelete: (List<String>) -> Unit,
    onRename: (String, String) -> Unit,
    onOrderSaved: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val applicationContext = LocalContext.current.applicationContext
    val store = remember(applicationContext) { OwnedPlaylistLocalOrder(applicationContext) }
    val owned = remember(content) { manageableOwnedPlaylists(content) }
    val available = owned.map { it.routeRef.providerListId }
    var order by remember(authority) { mutableStateOf(orderedOwnedIds(available, store.read(authority))) }
    var selected by remember(authority) { mutableStateOf(emptySet<String>()) }
    var confirm by remember(authority) { mutableStateOf(false) }
    var renameTargetId by remember(authority) { mutableStateOf<String?>(null) }
    var renameText by remember(authority) { mutableStateOf("") }
    var submittedRename by remember(authority) { mutableStateOf(false) }
    var dragId by remember(authority) { mutableStateOf<String?>(null) }
    var dragOffsetY by remember(authority) { mutableFloatStateOf(0f) }
    var dragStartOrder by remember(authority) { mutableStateOf<List<String>?>(null) }
    val listState = rememberLazyListState()
    val dragScope = rememberCoroutineScope()
    var autoScrollJob by remember { mutableStateOf<Job?>(null) }
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val isPhone = configuration.screenWidthDp < 600
    val compactPhone = isPhone && (configuration.screenWidthDp < 380 || configuration.fontScale > 1.25f)
    val rowHeightDp = if (configuration.fontScale > 1.35f) 76.dp else 68.dp
    val rowSpacingDp = 8.dp
    val itemSlotPx = with(density) { (rowHeightDp + rowSpacingDp).toPx() } // 68dp row + 8dp LazyColumn spacing (or 76dp + 8dp at large fontScale)
    var submitted by remember(authority) { mutableStateOf(false) }
    var lastAvailable by remember(authority) { mutableStateOf(available) }
    val current = remember(order, available) { orderedOwnedIds(available, order) }
    val currentOrderState = rememberUpdatedState(current)
    LaunchedEffect(available) {
        order = orderedOwnedIds(available, order)
        selected = selected.intersect(available.toSet())
        if (submitted && available != lastAvailable) submitted = false
        lastAvailable = available
    }
    val close = {
        if (!writePending && (!submitted || writeState !is AccountWriteState.Idle)) {
            store.save(authority, current)
            onOrderSaved(current)
            onDismiss()
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        SoftRaisedBox(
            shape = RoundedCornerShape(if (isPhone) 26.dp else 32.dp),
            level = SoftMaterialLevel.MyCardProminent,
            modifier = Modifier
                .then(
                    if (isPhone) {
                        Modifier
                            .fillMaxWidth(0.95f)
                            .widthIn(max = 440.dp)
                            .padding(horizontal = 4.dp, vertical = 12.dp)
                    } else {
                        Modifier
                            .widthIn(min = 520.dp, max = 640.dp)
                            .fillMaxWidth(0.85f)
                            .padding(horizontal = 24.dp, vertical = 20.dp)
                    },
                )
                .heightIn(max = 760.dp),
        ) {
            Column(
                modifier = Modifier
                    .padding(
                        horizontal = if (isPhone) 16.dp else 28.dp,
                        vertical = if (isPhone) 18.dp else 24.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Header Row (Figma 1333:6302)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "管理歌单",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = Color(0xFF101829),
                    )
                    Surface(
                        modifier = Modifier
                            .size(34.dp)
                            .clickable(role = Role.Button, onClick = close),
                        shape = CircleShape,
                        color = Color(0x0F14294D),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = "✕",
                                color = Color(0xFF66758C),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                // Subtitle Helper (Figma 1333:6306)
                Text(
                    text = "长按拖拽调整排序，支持批量选择管理 · 仅本机排序",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = Color(0xFF66758C),
                )

                // Selection Toolbar (Figma 1333:6307)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val allSelected = available.isNotEmpty() && selected.size == available.size
                    val selectAllEnabled = !writePending && !submitted && available.isNotEmpty()

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                enabled = selectAllEnabled,
                                role = Role.Checkbox,
                            ) {
                                selected = if (allSelected) emptySet() else available.toSet()
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(if (allSelected) Color(0xFF00A8FF) else Color(0xE5FFFFFF))
                                .then(
                                    if (!allSelected) {
                                        Modifier.border(BorderStroke(1.5.dp, Color(0xFFB8CCE5)), CircleShape)
                                    } else Modifier
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (allSelected) {
                                Text(
                                    text = "✓",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Text(
                            text = "全选 (${selected.size}/${available.size})",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = if (selectAllEnabled) Color(0xFF1F293D) else Color(0xFF94A3B8),
                        )
                    }

                    val canDeleteNow = canDelete && !writePending && !submitted && selected.isNotEmpty()
                    Surface(
                        modifier = Modifier
                            .height(34.dp)
                            .clickable(
                                enabled = canDeleteNow,
                                role = Role.Button,
                                onClick = { confirm = true },
                            ),
                        shape = RoundedCornerShape(8.dp),
                        color = if (canDeleteNow) Color(0x14F04545) else Color(0x08F04545),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "删除所选",
                                color = if (canDeleteNow) Color(0xFFF04545) else Color(0x66F04545),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            )
                        }
                    }
                }

                HorizontalDivider(
                    color = Color(0x1AD9E8F7),
                    thickness = 1.dp,
                )

                // Playlist List (Figma 1333:6313)
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp, max = 460.dp),
                    verticalArrangement = Arrangement.spacedBy(rowSpacingDp),
                ) {
                    items(current, key = { it }) { id ->
                        val row = owned.firstOrNull { it.routeRef.providerListId == id } ?: return@items
                        val dragging = dragId == id
                        val isSelected = id in selected
                        val rowSelectEnabled = !writePending && !submitted

                        Row(
                            modifier = Modifier
                                .then(
                                    if (dragging) Modifier
                                    else Modifier.animateItem(
                                        fadeInSpec = null,
                                        placementSpec = tween(durationMillis = 170),
                                        fadeOutSpec = null,
                                    ),
                                )
                                .zIndex(if (dragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (dragging) dragOffsetY else 0f
                                    shadowElevation = if (dragging) 12.dp.toPx() else 0f
                                    shape = RoundedCornerShape(16.dp)
                                }
                                .fillMaxWidth()
                                .height(rowHeightDp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    when {
                                        dragging -> Color(0xF5FFFFFF)
                                        isSelected -> Color(0xF2F0F9FF)
                                        else -> Color(0xE5F7FBFF)
                                    }
                                )
                                .border(
                                    BorderStroke(
                                        1.dp,
                                        when {
                                            dragging -> Color(0xFF00A8FF)
                                            isSelected -> Color(0xE5BAE0FF)
                                            else -> Color(0xB2D9E8F7)
                                        }
                                    ),
                                    RoundedCornerShape(16.dp),
                                )
                                .padding(horizontal = if (isPhone) 10.dp else 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Selection Checkbox (Figma 1333:6428 / 1333:6464)
                            Box(
                                modifier = Modifier
                                    .size(if (isPhone) 22.dp else 26.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) Color(0xFF00A8FF) else Color(0xE5FFFFFF))
                                    .then(
                                        if (!isSelected) {
                                            Modifier.border(BorderStroke(1.5.dp, Color(0xFFB8CCE5)), CircleShape)
                                        } else Modifier
                                    )
                                    .clickable(
                                        enabled = rowSelectEnabled,
                                        role = Role.Checkbox,
                                    ) {
                                        selected = if (isSelected) selected - id else selected + id
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Text(
                                        text = "✓",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }

                            Spacer(Modifier.width(if (isPhone) 8.dp else 14.dp))

                            // Artwork cover box (Figma 1333:6431)
                            Box(
                                modifier = Modifier
                                    .size(if (isPhone) 40.dp else 44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFF5C8CB8), Color(0xFF4A749B))
                                        )
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                val artworkUrl = row.artworkUrl
                                if (!artworkUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = artworkUrl,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                    )
                                } else {
                                    Text(
                                        text = "♫",
                                        color = Color.White,
                                        fontSize = 18.sp,
                                    )
                                }
                            }

                            Spacer(Modifier.width(if (isPhone) 10.dp else 14.dp))

                            // Title and count (Figma 1333:6433)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = row.summary.title,
                                    modifier = Modifier.fillMaxWidth(),
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = if (compactPhone) 14.sp else 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = Color(0xFF101829),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${row.summary.songCount ?: 0} 首",
                                    modifier = Modifier.fillMaxWidth(),
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                    color = Color(0xFF66758C),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Clip,
                                )
                            }

                            Spacer(Modifier.width(if (isPhone) 6.dp else 10.dp))

                            // Rename Action (Preserved production capability)
                            val renameEnabled = canRename && !writePending && !submitted
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(
                                        enabled = renameEnabled,
                                        role = Role.Button,
                                        onClick = {
                                            renameTargetId = id
                                            renameText = row.summary.title
                                        },
                                    )
                                    .padding(horizontal = if (isPhone) 6.dp else 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CompositionLocalProvider(
                                    LocalContentColor provides if (renameEnabled) Color(0xFF00A8FF) else Color(0xFF94A3B8),
                                    LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(
                                        fontSize = if (compactPhone) 12.sp else 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                ) {
                                    Text("重命名")
                                }
                            }

                            Spacer(Modifier.width(if (isPhone) 2.dp else 4.dp))

                            // Drag Handle (Figma 1333:6424)
                            OwnedPlaylistDragHandle(
                                id = id,
                                authority = authority,
                                enabled = !writePending && !submitted,
                                onStart = {
                                    autoScrollJob?.cancel()
                                    dragStartOrder = currentOrderState.value
                                    dragId = id
                                    dragOffsetY = 0f
                                },
                                onEnd = {
                                    autoScrollJob?.cancel()
                                    dragId = null
                                    dragOffsetY = 0f
                                    dragStartOrder = null
                                },
                                onCancel = {
                                    autoScrollJob?.cancel()
                                    dragStartOrder?.let { order = it }
                                    dragId = null
                                    dragOffsetY = 0f
                                    dragStartOrder = null
                                },
                                onDelta = { amountY ->
                                    if (dragId == id) {
                                        val liveOrder = currentOrderState.value
                                        val placement = reorderOwnedDrag(
                                            liveOrder,
                                            id,
                                            dragOffsetY + amountY,
                                            itemSlotPx,
                                        )
                                        order = placement.order
                                        dragOffsetY = placement.residualPx
                                        val layout = listState.layoutInfo
                                        val item = layout.visibleItemsInfo.firstOrNull { it.key == id }
                                        if (item != null && autoScrollJob?.isActive != true) {
                                            val fingerY = item.offset + dragOffsetY + item.size / 2f
                                            val edgePx = with(density) { 36.dp.toPx() }
                                            val scrollPx = with(density) { 24.dp.toPx() }
                                            val scroll = when {
                                                amountY < 0f && fingerY < layout.viewportStartOffset + edgePx -> -scrollPx
                                                amountY > 0f && fingerY > layout.viewportEndOffset - edgePx -> scrollPx
                                                else -> 0f
                                            }
                                            if (scroll != 0f) {
                                                autoScrollJob = dragScope.launch {
                                                    val consumed = listState.scrollBy(scroll)
                                                    // Scrolling moves the item in the opposite screen direction:
                                                    // compensate with the *actual* consumed pixels, not the request.
                                                    if (dragId == id && consumed != 0f) {
                                                        val shifted = reorderOwnedDrag(
                                                            currentOrderState.value, id,
                                                            dragOffsetY + consumed, itemSlotPx,
                                                        )
                                                        order = shifted.order
                                                        dragOffsetY = shifted.residualPx
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }

                if (!canDelete) {
                    Text(
                        text = "当前 Backend 不支持删除；可使用本机排序。",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = Color(0xFF66758C),
                    )
                }

                if (submitted) {
                    val feedback = when (writeState) {
                        is AccountWriteState.Pending, AccountWriteState.Idle ->
                            if (submittedRename) "重命名处理中，请等待回读" else "删除处理中，请等待回读"
                        is AccountWriteState.Succeeded ->
                            if (submittedRename) "重命名已确认，账户列表正在刷新" else "删除已确认，账户列表正在刷新"
                        is AccountWriteState.Partial ->
                            if (submittedRename) "重命名结果异常，请核对账户列表" else "部分删除成功，请核对账户列表"
                        is AccountWriteState.Failed ->
                            if (submittedRename) "重命名失败，原名称仍以账户回读为准" else "删除失败，未确认的项目仍保留"
                        is AccountWriteState.Ambiguous ->
                            if (submittedRename) "重命名结果不明确，请刷新账号歌单后核对，勿立即重复提交"
                            else "删除结果不明确，请刷新账号歌单后核对，勿立即重复提交"
                    }
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = Color(0xFF00A8FF),
                    )
                }

                // Footer Row (Figma 1333:6314)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val doneEnabled = !writePending && (!submitted || writeState !is AccountWriteState.Idle)
                    Surface(
                        modifier = Modifier
                            .widthIn(min = 160.dp, max = 220.dp)
                            .height(48.dp)
                            .clickable(
                                enabled = doneEnabled,
                                role = Role.Button,
                                onClick = close,
                            ),
                        shape = RoundedCornerShape(999.dp),
                        color = if (doneEnabled) Color(0xFF00A8FF) else Color(0x4D00A8FF),
                        border = BorderStroke(
                            1.dp,
                            if (doneEnabled) Color(0x73B2E5FF) else Color(0x20B2E5FF),
                        ),
                        shadowElevation = if (doneEnabled) 6.dp else 0.dp,
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Text(
                                text = "完成",
                                color = if (doneEnabled) Color.White else Color(0xB3FFFFFF),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirm) KcpConfirmDialog(
        title = "确认删除歌单",
        message = "即将删除 ${selected.size} 个自建歌单，此操作会修改真实账号且不可在此恢复。",
        confirmLabel = "确认删除",
        destructive = true,
        confirmEnabled = canDelete && !writePending && !submitted,
        onConfirm = {
            val targets = current.filter { it in selected }
            if (canDelete && !writePending && !submitted && targets.isNotEmpty()) {
                confirm = false
                submitted = true
                submittedRename = false
                onDelete(targets)
            }
        },
        onDismiss = { confirm = false },
        onOutsideDismiss = { if (!writePending) confirm = false },
    )
    val renameId = renameTargetId
    if (renameId != null) {
        val currentRow = owned.singleOrNull { it.routeRef.providerListId == renameId }
        val normalizedName = renameText.trim()
        KcpConfirmDialog(
            title = "重命名歌单",
            message = "",
            confirmLabel = "确认重命名",
            destructive = false,
            confirmEnabled = currentRow != null && canRename && !writePending && !submitted &&
                normalizedName.isNotBlank() && normalizedName != currentRow.summary.title,
            dismissEnabled = !writePending && !submitted,
            onConfirm = {
                if (currentRow != null && canRename && !writePending && !submitted &&
                    normalizedName.isNotBlank() && normalizedName != currentRow.summary.title
                ) {
                    renameTargetId = null
                    submitted = true
                    submittedRename = true
                    onRename(renameId, normalizedName)
                }
            },
            onDismiss = { if (!writePending && !submitted) renameTargetId = null },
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
}
