package com.wenking.samoyedmusic.feature.library

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState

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
 * Consume one row's distance per swap; residual drag remains relative to the
 * new slot. The >half-row threshold prevents immediate reverse-jitter.
 */
internal data class OwnedDragPlacement(val order: List<String>, val residualPx: Float)

internal fun reorderOwnedDrag(
    ids: List<String>,
    draggedId: String,
    displacementPx: Float,
    rowHeightPx: Float,
): OwnedDragPlacement {
    if (draggedId !in ids || !displacementPx.isFinite() ||
        !rowHeightPx.isFinite() || rowHeightPx <= 0f
    ) return OwnedDragPlacement(ids, 0f)
    var ordered = ids
    var residual = displacementPx
    val threshold = rowHeightPx * 0.55f
    while (kotlin.math.abs(residual) >= threshold) {
        val index = ordered.indexOf(draggedId)
        val direction = if (residual > 0f) 1 else -1
        val next = index + direction
        if (next !in ordered.indices) break
        ordered = moveOwnedId(ordered, draggedId, ordered[next])
        residual -= direction * rowHeightPx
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
) {
    val enabledNow = rememberUpdatedState(enabled)
    val startNow = rememberUpdatedState(onStart)
    val deltaNow = rememberUpdatedState(onDelta)
    val endNow = rememberUpdatedState(onEnd)
    Text(
        "☰",
        modifier = Modifier
            .size(48.dp)
            .testTag("owned-playlist-drag-$id")
            .pointerInput(id, authority) {
                detectDragGestures(
                    onDragStart = { if (enabledNow.value) startNow.value() },
                    onDragEnd = { endNow.value() },
                    onDragCancel = { endNow.value() },
                    onDrag = { change, amount ->
                        if (enabledNow.value) {
                            change.consume()
                            deltaNow.value(amount.y)
                        }
                    },
                )
            }
            .wrapContentSize(),
        style = MaterialTheme.typography.titleLarge,
    )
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
    val listState = rememberLazyListState()
    val dragScope = rememberCoroutineScope()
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
        Surface(
            modifier = Modifier.fillMaxWidth(0.75f).widthIn(max = 600.dp).heightIn(max = 680.dp),
            shape = RoundedCornerShape(20.dp),
            color = KcpTheme.colors.surface,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("管理歌单", style = MaterialTheme.typography.titleLarge)
                Text("仅本机排序 · 不会同步到其他设备", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = available.isNotEmpty() && selected.size == available.size,
                        onCheckedChange = { checked -> selected = if (checked) available.toSet() else emptySet() },
                        enabled = !writePending && !submitted && available.isNotEmpty(),
                    )
                    Text("全选（${selected.size}/${available.size}）", modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { confirm = true },
                        enabled = canDelete && !writePending && !submitted && selected.isNotEmpty(),
                    ) { Text("删除所选") }
                }
                HorizontalDivider()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f, fill = false).heightIn(min = 100.dp, max = 490.dp),
                ) {
                    items(current, key = { it }) { id ->
                        val row = owned.firstOrNull { it.routeRef.providerListId == id } ?: return@items
                        val dragging = dragId == id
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
                                    shadowElevation = if (dragging) 10.dp.toPx() else 0f
                                    shape = RoundedCornerShape(10.dp)
                                }
                                .fillMaxWidth()
                                .height(62.dp)
                                .then(
                                    if (dragging) {
                                        Modifier.background(KcpTheme.colors.surfaceElevated, RoundedCornerShape(10.dp))
                                    } else Modifier
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = id in selected,
                                onCheckedChange = { checked -> selected = if (checked) selected + id else selected - id },
                                enabled = !writePending && !submitted,
                            )
                            Box(
                                modifier = Modifier.size(38.dp).background(KcpTheme.colors.surfaceElevated, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) { Text("♫") }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.summary.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${row.summary.songCount ?: 0} 首", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(
                                onClick = {
                                    renameTargetId = id
                                    renameText = row.summary.title
                                },
                                enabled = canRename && !writePending && !submitted,
                            ) { Text("重命名") }
                            OwnedPlaylistDragHandle(
                                id = id,
                                authority = authority,
                                enabled = !writePending && !submitted,
                                onStart = { dragId = id; dragOffsetY = 0f },
                                onEnd = { dragId = null; dragOffsetY = 0f },
                                onDelta = { amountY ->
                                    if (dragId == id) {
                                        val liveOrder = currentOrderState.value
                                        val placement = reorderOwnedDrag(
                                            liveOrder,
                                            id,
                                            dragOffsetY + amountY,
                                            with(density) { 62.dp.toPx() },
                                        )
                                        order = placement.order
                                        dragOffsetY = placement.residualPx
                                        val visible = listState.layoutInfo.visibleItemsInfo
                                        if (visible.isNotEmpty()) {
                                            val index = liveOrder.indexOf(id)
                                            val first = visible.first().index
                                            val last = visible.last().index
                                            val scrollPx = with(density) { 24.dp.toPx() }
                                            when {
                                                amountY < 0f && index >= 0 && index <= first + 1 ->
                                                    dragScope.launch { listState.scrollBy(-scrollPx) }
                                                amountY > 0f && index >= 0 && index >= last - 1 ->
                                                    dragScope.launch { listState.scrollBy(scrollPx) }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                if (!canDelete) Text("当前 Backend 不支持删除；可使用本机排序。", style = MaterialTheme.typography.bodySmall)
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
                    Text(feedback, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = close, enabled = !writePending && (!submitted || writeState !is AccountWriteState.Idle)) { Text("完成") }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { if (!writePending) confirm = false },
        title = { Text("确认删除歌单") },
        text = { Text("即将删除 ${selected.size} 个自建歌单，此操作会修改真实账号且不可在此恢复。") },
        confirmButton = {
            TextButton(
                onClick = {
                    val targets = current.filter { it in selected }
                    if (canDelete && !writePending && !submitted && targets.isNotEmpty()) {
                        confirm = false
                        submitted = true
                        submittedRename = false
                        onDelete(targets)
                    }
                },
                enabled = canDelete && !writePending && !submitted,
            ) { Text("确认删除") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
    val renameId = renameTargetId
    if (renameId != null) {
        val currentRow = owned.singleOrNull { it.routeRef.providerListId == renameId }
        val normalizedName = renameText.trim()
        AlertDialog(
            onDismissRequest = { if (!writePending && !submitted) renameTargetId = null },
            title = { Text("重命名歌单") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("歌单名称") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (currentRow != null && canRename && !writePending && !submitted &&
                            normalizedName.isNotBlank() && normalizedName != currentRow.summary.title
                        ) {
                            renameTargetId = null
                            submitted = true
                            submittedRename = true
                            onRename(renameId, normalizedName)
                        }
                    },
                    enabled = currentRow != null && canRename && !writePending && !submitted &&
                        normalizedName.isNotBlank() && normalizedName != currentRow.summary.title,
                ) { Text("确认重命名") }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameTargetId = null },
                    enabled = !writePending && !submitted,
                ) { Text("取消") }
            },
        )
    }
}
