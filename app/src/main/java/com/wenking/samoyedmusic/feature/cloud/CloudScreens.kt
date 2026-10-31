package com.wenking.samoyedmusic.feature.cloud

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.toCloudPlaybackQueueEntryOrNull
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.download.ActiveManagedDownload
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.account.session.AccountCapabilityGate
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionRemovalConfirmation
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibrarySegmentedControl
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongTableHeader
import com.wenking.samoyedmusic.feature.library.components.LibraryTableHeaderCell
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.localmusic.ManagedDownloadActiveRow
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteAuthBinding
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteSubmitResult
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class CloudDeleteConfirmationRequest(
    val membershipId: CloudMembershipId,
    val displayName: String,
    val creationBinding: CloudDeleteAuthBinding,
)

internal fun cloudDeleteConfirmationRequest(
    membershipId: CloudMembershipId,
    displayName: String,
    currentBinding: CloudDeleteAuthBinding?,
): CloudDeleteConfirmationRequest? {
    val binding = currentBinding ?: return null
    if (membershipId.accountIdentity != binding.accountIdentity) return null
    return CloudDeleteConfirmationRequest(membershipId, displayName, binding)
}

internal fun retainCurrentCloudDeleteConfirmation(
    confirmation: CloudDeleteConfirmationRequest?,
    currentBinding: CloudDeleteAuthBinding?,
): CloudDeleteConfirmationRequest? = confirmation?.takeIf {
    currentBinding != null &&
        it.creationBinding == currentBinding &&
        it.membershipId.accountIdentity == it.creationBinding.accountIdentity
}

internal fun confirmCloudDelete(
    confirmation: CloudDeleteConfirmationRequest,
    currentBinding: CloudDeleteAuthBinding?,
    onDelete: (CloudMembershipId) -> CloudWriteSubmitResult,
): CloudWriteSubmitResult? {
    val current = retainCurrentCloudDeleteConfirmation(confirmation, currentBinding) ?: return null
    return onDelete(current.membershipId)
}

internal fun cloudDeleteBusy(writeState: CloudWriteState): Boolean = when (writeState) {
    is CloudWriteState.Preparing,
    is CloudWriteState.Committing,
    is CloudWriteState.Reconciling -> true
    else -> false
}

internal fun cloudMembershipPresentationKey(
    membershipId: CloudMembershipId,
): String {
    val provider = membershipId.accountIdentity.provider.name
    val nativeUserId = membershipId.accountIdentity.nativeUserId
    val kvId = membershipId.providerKvId
    return buildString {
        append("cloud-membership:v1")
        append('|').append(provider.length).append(':').append(provider)
        append('|').append(nativeUserId.length).append(':').append(nativeUserId)
        append('|').append(kvId.length).append(':').append(kvId)
    }
}

@Composable
fun PrivateMusicCloudScreen(
    sessionState: AccountSessionState,
    state: CloudReadState,
    writeState: CloudWriteState,
    downloadBackend: KugouBackend,
    downloadLibrary: ProductionDownloadLibrary,
    playerState: PlayerUiState,
    onLogin: () -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onUpload: () -> Unit,
    onRetry: () -> Unit,
    onDelete: (CloudMembershipId) -> CloudWriteSubmitResult,
    onPlayQueue: (List<PlaybackQueueEntry>, Int) -> Unit,
    onQueueNext: (List<PlaybackQueueEntry>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit = {},
    videoIdForSong: (String) -> String? = { null },
    deleteAuthBinding: CloudDeleteAuthBinding? = null,
    currentDeleteAuthBinding: () -> CloudDeleteAuthBinding? = { deleteAuthBinding },
    modifier: Modifier = Modifier,
) {
    val downloadScope = rememberCoroutineScope()
    val downloadSubmissionState = remember { CloudDownloadSubmissionState() }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<CloudDeleteConfirmationRequest?>(null) }
    val content = state as? CloudReadState.Content
    val membership = content?.snapshot?.orderedItems.orEmpty()
    val queue = membership.mapNotNull(CloudProviderItem::toCloudPlaybackQueueEntryOrNull)
    val membershipIds = membership.map(CloudProviderItem::membershipId)
    var selection by remember { mutableStateOf(CollectionSelectionState<CloudMembershipId>()) }
    LaunchedEffect(content?.snapshot?.sessionGeneration) {
        selection = selection.exit()
    }
    LaunchedEffect(membershipIds) {
        selection = selection.reconcile(membershipIds)
    }
    if (selection.isActive) BackHandler { selection = selection.exit() }
    val selectedItems = membership.filter { it.membershipId in selection.selectedIds }
    val selectedSongs = selectedItems.mapNotNull(CloudProviderItem::canonicalSong)
    val selectedEntries = selectedItems.mapNotNull(CloudProviderItem::toCloudPlaybackQueueEntryOrNull)
    LaunchedEffect(deleteAuthBinding) {
        pendingDelete = retainCurrentCloudDeleteConfirmation(pendingDelete, deleteAuthBinding)
    }
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                item("cloud-header") {
                    CloudHeader(
                        title = "私人音乐云盘",
                        subtitle = if (sessionState == AccountSessionState.LoggedIn) "容量信息暂不可用" else "账号音乐能力",
                        onBack = onBack,
                        onSearch = if (sessionState == AccountSessionState.LoggedIn) onSearch else null,
                    )
                }
                item("cloud-header-gap") { Spacer(Modifier.height(KcpSpacing.md)) }
                item("cloud-capacity") { CloudCapacityUnavailableCard() }
                item("cloud-capacity-gap") { Spacer(Modifier.height(KcpSpacing.sm)) }
                if (writeState !is CloudWriteState.Idle) {
                    item("cloud-write-status") {
                        CloudDeleteStatus(writeState = writeState, onRefresh = onRetry)
                    }
                    item("cloud-write-status-gap") { Spacer(Modifier.height(KcpSpacing.sm)) }
                }
                when (state) {
                    CloudReadState.LoginRequired -> item("cloud-login-required") {
                        CloudLoggedOutGate(onLogin, Modifier.fillParentMaxHeight())
                    }
                    CloudReadState.Idle,
                    is CloudReadState.Loading,
                    -> item("cloud-loading") {
                        CloudLoading(Modifier.fillParentMaxHeight())
                    }
                    is CloudReadState.Empty -> item("cloud-empty") {
                        CloudEmpty(onUpload, Modifier.fillParentMaxHeight())
                    }
                    is CloudReadState.Error -> item("cloud-error") {
                        CloudError(onRetry, Modifier.fillParentMaxHeight())
                    }
                    is CloudReadState.RiskVerificationRequired -> item("cloud-risk") {
                        CloudCenteredMessage(
                            "云盘暂不可读取",
                            "账号需要完成安全验证后才能继续。",
                            Modifier.fillParentMaxHeight(),
                        )
                    }
                    is CloudReadState.ReAuthRequired -> item("cloud-reauth") {
                        CloudLoggedOutGate(onLogin, Modifier.fillParentMaxHeight())
                    }
                    is CloudReadState.Content -> {
                        stickyHeader("cloud-toolbar") {
                            Column(Modifier.background(KcpTheme.colors.background)) {
                                if (selection.isActive) {
                                    LibrarySelectionHeader(
                                        selectedCount = selection.selectedCount,
                                        allSelected = selection.isAllSelected(membershipIds),
                                        onToggleAll = {
                                            selection = if (selection.isAllSelected(membershipIds)) {
                                                selection.deselectAll()
                                            } else {
                                                selection.selectAll(membershipIds)
                                            }
                                        },
                                        onDone = { selection = selection.exit() },
                                    )
                                } else {
                                    LibraryListToolbar(
                                        songCount = state.snapshot.providerTotal.toInt(),
                                        onPlayAll = { if (queue.isNotEmpty()) onPlayQueue(queue, 0) },
                                        actions = listOf(
                                            LibraryToolbarAction("上传", LibraryIconGraphic.Download, onClick = onUpload),
                                            LibraryToolbarAction("多选", LibraryIconGraphic.Manage, onClick = { selection = selection.enter() }),
                                        ),
                                        playAllContentDescription = "播放全部云盘歌曲",
                                        playAllEnabled = queue.isNotEmpty(),
                                    )
                                }
                                CloudSongTableHeader()
                            }
                        }
                        itemsIndexed(
                            membership,
                            key = { _, item -> cloudMembershipPresentationKey(item.membershipId) },
                        ) { index, item ->
                            val queueIndex = queue.indexOfFirst {
                                (it.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)?.membershipId ==
                                    item.membershipId
                            }
                            val downloadIntent = cloudDownloadIntent(downloadBackend, state.snapshot, item)
                            val activeDownload = downloadIntent?.let { intent ->
                                downloadLibrary.activeDownloads.firstOrNull {
                                    it.managedDownloadId == intent.requestIdentity.stableId
                                }
                            }
                            val downloadCompleted = downloadIntent?.let { intent ->
                                downloadLibrary.downloadedTracks.any {
                                    it.song.id == intent.requestIdentity.sourceKey
                                }
                            } == true
                            CloudProviderRow(
                                index = index,
                                item = item,
                                queue = queue,
                                queueIndex = queueIndex,
                                playerState = playerState,
                                onPlayQueue = onPlayQueue,
                                onPlayPause = onPlayPause,
                                onSongActionRequest = onSongActionRequest,
                                downloadIntent = downloadIntent,
                                activeDownload = activeDownload,
                                downloadCompleted = downloadCompleted,
                                downloadSubmitting = downloadIntent?.requestIdentity?.stableId
                                    ?.let(downloadSubmissionState::isSubmitting) == true,
                                onDownload = { intent ->
                                    val managedId = intent.requestIdentity.stableId
                                    if (downloadSubmissionState.tryBegin(managedId)) {
                                        downloadScope.launch {
                                            try {
                                                cloudDownloadAdmissionFeedback(
                                                    downloadLibrary.admitCloudDownload(intent),
                                                )?.let { downloadNotice = it }
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                downloadNotice = "原文件下载暂时无法开始，请稍后重试。"
                                            } finally {
                                                downloadSubmissionState.finish(managedId)
                                            }
                                        }
                                    }
                                },
                                deleteEnabled = deleteAuthBinding != null && !cloudDeleteBusy(writeState),
                                onDeleteRequest = { membershipId, displayName ->
                                    pendingDelete = cloudDeleteConfirmationRequest(
                                        membershipId = membershipId,
                                        displayName = displayName,
                                        currentBinding = currentDeleteAuthBinding(),
                                    )
                                },
                                selection = selection.takeIf { it.isActive }?.let {
                                    LibrarySongRowSelection(
                                        selected = item.membershipId in it.selectedIds,
                                        onToggle = { selection = selection.toggle(item.membershipId) },
                                    )
                                },
                            )
                            activeDownload?.let { active ->
                                ManagedDownloadActiveRow(active) { action ->
                                    downloadLibrary.performActiveDownloadAction(active.managedDownloadId, action)
                                }
                            }
                        }
                    }
                }
            }
            if (selection.isActive && state is CloudReadState.Content) {
                LibrarySelectionActionBar(
                    policy = CollectionSelectionPolicies.cloud,
                    selectedCount = selection.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> onQueueNext(selectedEntries)
                            CollectionSelectionActionId.AddTo -> PlaylistAddRequest.of(selectedSongs)?.let(onAddToPlaylist)
                            else -> Unit
                        }
                        selection = selection.exit()
                    },
                )
            }
        }
    }
    downloadNotice?.let { notice ->
        LocalNoticeSurface(notice = notice, onDismiss = { downloadNotice = null })
    }
    pendingDelete?.let { confirmation ->
        LibraryCollectionRemovalConfirmation(
            title = "从私人音乐云盘移除",
            message = "将“${confirmation.displayName.ifBlank { "此云盘项目" }}”从当前账号的私人音乐云盘中移除。此操作只移除云盘成员关系。",
            confirmLabel = "移除",
            onConfirm = {
                pendingDelete = null
                confirmCloudDelete(confirmation, currentDeleteAuthBinding(), onDelete)
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
fun CloudSearchScreen(
    sessionState: AccountSessionState,
    state: CloudReadState,
    writeState: CloudWriteState,
    downloadBackend: KugouBackend,
    downloadLibrary: ProductionDownloadLibrary,
    localTracks: List<LocalDownloadTrack>,
    playerState: PlayerUiState,
    onLogin: () -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onDelete: (CloudMembershipId) -> CloudWriteSubmitResult,
    onPlayQueue: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    deleteAuthBinding: CloudDeleteAuthBinding? = null,
    currentDeleteAuthBinding: () -> CloudDeleteAuthBinding? = { deleteAuthBinding },
    modifier: Modifier = Modifier,
) {
    val downloadScope = rememberCoroutineScope()
    val downloadSubmissionState = remember { CloudDownloadSubmissionState() }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<CloudDeleteConfirmationRequest?>(null) }
    LaunchedEffect(deleteAuthBinding) {
        pendingDelete = retainCurrentCloudDeleteConfirmation(pendingDelete, deleteAuthBinding)
    }
    val results = cloudReadSearchResults(query, state)

    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            CloudHeader("云盘搜索", "搜索当前真实云盘内容", onBack, onSearch = null, backContentDescription = "返回云盘")
            Spacer(Modifier.height(KcpSpacing.md))
            CloudDeleteStatus(writeState = writeState, onRefresh = onRetry)
            if (writeState !is CloudWriteState.Idle) Spacer(Modifier.height(KcpSpacing.sm))
            when (state) {
                CloudReadState.LoginRequired -> {
                    CloudLoggedOutGate(onLogin, Modifier.weight(1f))
                    return@Column
                }
                CloudReadState.Idle,
                is CloudReadState.Loading -> {
                    CloudLoading(Modifier.weight(1f))
                    return@Column
                }
                is CloudReadState.Error -> {
                    CloudCenteredMessage("云盘内容暂时无法加载", "返回云盘页后可重试。", Modifier.weight(1f))
                    return@Column
                }
                is CloudReadState.RiskVerificationRequired -> {
                    CloudCenteredMessage("云盘暂不可读取", "账号需要完成安全验证后才能继续。", Modifier.weight(1f))
                    return@Column
                }
                is CloudReadState.ReAuthRequired -> {
                    CloudLoggedOutGate(onLogin, Modifier.weight(1f))
                    return@Column
                }
                is CloudReadState.Empty -> {
                    CloudCenteredMessage("云盘暂无歌曲", "当前账号的云盘为空。", Modifier.weight(1f))
                    return@Column
                }
                is CloudReadState.Content -> Unit
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索云盘歌曲") },
            )
            Spacer(Modifier.height(KcpSpacing.md))
            when {
                query.isBlank() -> CloudCenteredMessage("搜索你的云盘", "按云盘已有的文件名或歌曲元数据搜索。", Modifier.weight(1f))
                results.isEmpty() -> CloudCenteredMessage("未找到匹配歌曲", "请尝试其他关键词。", Modifier.weight(1f))
                else -> CloudReadSearchResults(
                    results = results,
                    snapshot = (state as CloudReadState.Content).snapshot,
                    downloadBackend = downloadBackend,
                    downloadLibrary = downloadLibrary,
                    downloadSubmissionState = downloadSubmissionState,
                    onDownload = { intent ->
                        val managedId = intent.requestIdentity.stableId
                        if (downloadSubmissionState.tryBegin(managedId)) {
                            downloadScope.launch {
                                try {
                                    cloudDownloadAdmissionFeedback(
                                        downloadLibrary.admitCloudDownload(intent),
                                    )?.let { downloadNotice = it }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    downloadNotice = "原文件下载暂时无法开始，请稍后重试。"
                                } finally {
                                    downloadSubmissionState.finish(managedId)
                                }
                            }
                        }
                    },
                    writeState = writeState,
                    playerState = playerState,
                    onPlayQueue = onPlayQueue,
                    onPlayPause = onPlayPause,
                    onSongActionRequest = onSongActionRequest,
                    deleteEnabled = deleteAuthBinding != null,
                    onDeleteRequest = { membershipId, displayName ->
                        pendingDelete = cloudDeleteConfirmationRequest(
                            membershipId = membershipId,
                            displayName = displayName,
                            currentBinding = currentDeleteAuthBinding(),
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    downloadNotice?.let { notice ->
        LocalNoticeSurface(notice = notice, onDismiss = { downloadNotice = null })
    }
    pendingDelete?.let { confirmation ->
        LibraryCollectionRemovalConfirmation(
            title = "从私人音乐云盘移除",
            message = "将“${confirmation.displayName.ifBlank { "此云盘项目" }}”从当前账号的私人音乐云盘中移除。此操作只移除云盘成员关系。",
            confirmLabel = "移除",
            onConfirm = {
                pendingDelete = null
                confirmCloudDelete(confirmation, currentDeleteAuthBinding(), onDelete)
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
fun CloudUploadPickerScreen(
    sessionState: AccountSessionState,
    pickerStateOwner: Stage1CloudLibraryState,
    onLogin: () -> Unit,
    onCancel: () -> Unit,
    onConfirmed: (CloudUploadResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val picker = pickerStateOwner.pickerState
    BackHandler {
        pickerStateOwner.cancelUploadPicker()
        onCancel()
    }
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            CloudHeader("选择歌曲上传", "上传功能暂不可用", onBack = {
                pickerStateOwner.cancelUploadPicker()
                onCancel()
            }, onSearch = null, backContentDescription = "返回云盘")
            Spacer(Modifier.height(KcpSpacing.md))
            if (sessionState == AccountSessionState.LoggedOut) {
                CloudLoggedOutGate(onLogin, Modifier.weight(1f))
                return@Column
            }
            if (picker == null) {
                CloudCenteredMessage("上传功能暂不可用", "真实云盘上传将在写入能力接入后开放。", Modifier.weight(1f))
                return@Column
            }
            UploadPickerSummary(picker, pickerStateOwner::toggleSelectAllEligible)
            Spacer(Modifier.height(KcpSpacing.sm))
            KcpGlassSurface(
                level = GlassLevel.Level1,
                shape = RoundedCornerShape(KcpRadii.xl),
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = KcpSpacing.sm)) {
                    items(picker.candidates, key = CloudUploadCandidate::sourceAssetId) { candidate ->
                        UploadCandidateRow(
                            candidate = candidate,
                            selected = candidate.sourceAssetId in picker.selectedAssetIds,
                            onToggle = { pickerStateOwner.toggleUploadCandidate(candidate.sourceAssetId) },
                        )
                    }
                }
            }
            UploadPickerConfirmBar(
                picker = picker,
                onCancel = {
                    pickerStateOwner.cancelUploadPicker()
                    onCancel()
                },
                onConfirm = {},
                confirmEnabled = false,
            )
        }
    }
}

@Composable
private fun CloudHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    onSearch: (() -> Unit)?,
    backContentDescription: String = "返回我的",
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(72.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        LibraryCircleAction(LibraryIconGraphic.Back, backContentDescription, onBack)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
        }
        onSearch?.let {
            LibraryCircleAction(LibraryIconGraphic.Search, "搜索私人音乐云盘", it)
        }
    }
}

@Composable
private fun CloudCapacityUnavailableCard() {
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(KcpSpacing.lg), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(KcpTheme.colors.accentSoft), contentAlignment = Alignment.Center) {
                Text("☁", color = KcpTheme.colors.accent, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(KcpSpacing.md))
            Column(Modifier.weight(1f)) {
                Text("容量信息暂不可用", color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                Text("当前未取得可信的云盘容量与配额信息。", color = KcpTheme.colors.textSecondary)
            }
        }
    }
}

@Composable
private fun CloudReadSearchResults(
    results: List<CloudProviderItem>,
    snapshot: com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot,
    downloadBackend: KugouBackend,
    downloadLibrary: ProductionDownloadLibrary,
    downloadSubmissionState: CloudDownloadSubmissionState,
    onDownload: (CloudDownloadIntent) -> Unit,
    writeState: CloudWriteState,
    playerState: PlayerUiState,
    onPlayQueue: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onDeleteRequest: (CloudMembershipId, String) -> Unit,
    deleteEnabled: Boolean,
    modifier: Modifier,
) {
    val queue = results.mapNotNull(CloudProviderItem::toCloudPlaybackQueueEntryOrNull)
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = KcpSpacing.sm)) {
            item { CloudSongTableHeader() }
            itemsIndexed(results, key = { _, item -> cloudMembershipPresentationKey(item.membershipId) }) { index, item ->
                val song = item.canonicalSong
                val queueIndex = queue.indexOfFirst { (it.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)?.membershipId == item.membershipId }
                val downloadIntent = cloudDownloadIntent(downloadBackend, snapshot, item)
                val activeDownload = downloadIntent?.let { intent ->
                    downloadLibrary.activeDownloads.firstOrNull {
                        it.managedDownloadId == intent.requestIdentity.stableId
                    }
                }
                val downloadCompleted = downloadIntent?.let { intent ->
                    downloadLibrary.downloadedTracks.any {
                        it.song.id == intent.requestIdentity.sourceKey
                    }
                } == true
                CloudProviderRow(
                    index = index,
                    item = item,
                    queue = queue,
                    queueIndex = queueIndex,
                    playerState = playerState,
                    onPlayQueue = onPlayQueue,
                    onPlayPause = onPlayPause,
                    onSongActionRequest = onSongActionRequest,
                    downloadIntent = downloadIntent,
                    activeDownload = activeDownload,
                    downloadCompleted = downloadCompleted,
                    downloadSubmitting = downloadIntent?.requestIdentity?.stableId
                        ?.let(downloadSubmissionState::isSubmitting) == true,
                    onDownload = onDownload,
                    deleteEnabled = deleteEnabled && !cloudDeleteBusy(writeState),
                    onDeleteRequest = onDeleteRequest,
                )
                activeDownload?.let { active ->
                    ManagedDownloadActiveRow(active) { action ->
                        downloadLibrary.performActiveDownloadAction(active.managedDownloadId, action)
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudProviderRow(
    index: Int,
    item: CloudProviderItem,
    queue: List<PlaybackQueueEntry>,
    queueIndex: Int,
    playerState: PlayerUiState,
    onPlayQueue: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadIntent: CloudDownloadIntent?,
    activeDownload: ActiveManagedDownload?,
    downloadCompleted: Boolean,
    downloadSubmitting: Boolean,
    onDownload: (CloudDownloadIntent) -> Unit,
    deleteEnabled: Boolean,
    onDeleteRequest: (CloudMembershipId, String) -> Unit,
    selection: LibrarySongRowSelection? = null,
) {
    val song = item.canonicalSong
    val displayName = cloudProviderDisplayName(item)
    var actionsOpen by remember(item.membershipId) { mutableStateOf(false) }
    var songActionAnchor by remember(item.membershipId) { mutableStateOf<SongOverflowAnchor?>(null) }

    LibrarySongRow(
        rowNumber = index + 1,
        title = displayName,
        isCurrentSong = (playerState.currentOccurrence?.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)?.membershipId == item.membershipId,
        isPlaying = (playerState.currentOccurrence?.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)?.membershipId == item.membershipId && playerState.isPlaying,
        onRowPlayback = {
            if (queueIndex >= 0) {
                val currentMembership = (playerState.currentOccurrence?.sourceContext as? PlaybackSourceContext.PrivateMusicCloudResolution)?.membershipId
                if (currentMembership == item.membershipId) onPlayPause() else onPlayQueue(queue, queueIndex)
            }
        },
        onOverflow = { anchor ->
            songActionAnchor = anchor
            actionsOpen = true
        },
        selection = selection,
        artwork = { CloudArtwork(displayName) },
        metadata = {
            LibraryMetadataCell(cloudProviderDisplayArtist(item), Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
            LibraryMetadataCell(cloudProviderDisplayAlbum(item), Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
            LibraryMetadataCell(cloudProviderDurationLabel(item), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
        },
        playbackEnabled = queueIndex >= 0,
    )

    if (actionsOpen) {
        val downloadPresentation = cloudDownloadMenuPresentation(
            phase = activeDownload?.phase,
            completed = downloadCompleted,
            submitting = downloadSubmitting,
        )
        CloudProviderActionSurface(
            displayName = displayName,
            hasSongActions = song != null,
            downloadAvailable = downloadIntent != null,
            downloadPresentation = downloadPresentation,
            deleteEnabled = deleteEnabled,
            onSongActions = {
                actionsOpen = false
                song?.let { onSongActionRequest(cloudSongActionRequest(it, songActionAnchor, queue.getOrNull(queueIndex))) }
            },
            onDownload = {
                actionsOpen = false
                downloadIntent?.let(onDownload)
            },
            onDelete = {
                actionsOpen = false
                onDeleteRequest(item.membershipId, displayName)
            },
            onDismiss = { actionsOpen = false },
        )
    }
}

@Composable
private fun CloudProviderActionSurface(
    displayName: String,
    hasSongActions: Boolean,
    downloadAvailable: Boolean,
    downloadPresentation: CloudDownloadMenuPresentation,
    deleteEnabled: Boolean,
    onSongActions: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(KcpRadii.lg),
            modifier = Modifier.widthIn(min = 300.dp, max = 360.dp),
        ) {
            Column(Modifier.padding(vertical = KcpSpacing.xs)) {
                Text(
                    text = displayName.ifBlank { "云盘项目" },
                    modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider(color = KcpTheme.colors.divider.copy(alpha = 0.55f))
                if (hasSongActions) {
                    CloudProviderActionRow("歌曲操作", enabled = true, destructive = false, onClick = onSongActions)
                }
                CloudProviderActionRow(
                    label = downloadPresentation.label,
                    enabled = downloadAvailable && downloadPresentation.enabled,
                    destructive = false,
                    onClick = onDownload,
                )
                CloudProviderActionRow(
                    label = "从私人音乐云盘移除",
                    enabled = deleteEnabled,
                    destructive = true,
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun CloudProviderActionRow(
    label: String,
    enabled: Boolean,
    destructive: Boolean,
    onClick: () -> Unit,
) {
    val interaction = if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .then(interaction)
            .semantics { if (!enabled) disabled() }
            .padding(horizontal = KcpSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = when {
                !enabled -> KcpTheme.colors.textSecondary
                destructive -> Color(0xFFD94B55)
                else -> KcpTheme.colors.textPrimary
            },
        )
    }
}

@Composable
private fun CloudDeleteStatus(writeState: CloudWriteState, onRefresh: () -> Unit) {
    val message = when (writeState) {
        CloudWriteState.Idle -> return
        is CloudWriteState.Preparing -> "正在准备从私人音乐云盘移除…"
        is CloudWriteState.Committing -> "正在提交移除请求…"
        is CloudWriteState.Reconciling -> "正在确认云盘成员状态…"
        is CloudWriteState.Succeeded -> "已从私人音乐云盘移除。"
        is CloudWriteState.NoOpAlreadySatisfied -> "该项目已不在私人音乐云盘中。"
        is CloudWriteState.Failed -> "未能完成云盘移除，请刷新后检查当前状态。"
        is CloudWriteState.Ambiguous -> "云盘状态暂时无法确认，请刷新后再次检查。"
    }
    val busy = cloudDeleteBusy(writeState)
    val refreshable = writeState is CloudWriteState.Failed || writeState is CloudWriteState.Ambiguous
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.lg), Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(message, modifier = Modifier.weight(1f), color = KcpTheme.colors.textSecondary)
            if (refreshable) OutlinedButton(onClick = onRefresh) { Text("刷新") }
        }
    }
}

internal fun cloudProviderDurationLabel(item: CloudProviderItem): String =
    cloudProviderDisplayDurationMs(item)?.let(::formatLibraryDuration).orEmpty()

@Composable
private fun CloudSongTableHeader() {
    LibrarySongTableHeader {
        LibraryTableHeaderCell("#", Modifier.width(CanonicalSongColumnMetrics.indexWidth))
        LibraryTableHeaderCell("歌曲", Modifier.weight(CanonicalSongColumnMetrics.titleWeight))
        LibraryTableHeaderCell("歌手", Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
        LibraryTableHeaderCell("专辑", Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
        LibraryTableHeaderCell("时长", Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
        LibraryTableHeaderCell("操作", Modifier.width(CanonicalSongColumnMetrics.actionWidth))
    }
}

@Composable
private fun UploadPickerSummary(picker: CloudUploadPickerState, onToggleAll: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("本地音乐候选 ${picker.candidates.size} 首", style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text("可选 ${picker.eligibleAssetIds.size} 首 · 不可选原因会直接显示", color = KcpTheme.colors.textSecondary)
        }
        OutlinedButton(onClick = onToggleAll, enabled = picker.eligibleAssetIds.isNotEmpty()) {
            Text(if (picker.allEligibleSelected) "取消全选" else "全选")
        }
    }
}

@Composable
private fun UploadCandidateRow(candidate: CloudUploadCandidate, selected: Boolean, onToggle: () -> Unit) {
    val selectable = candidate.status.selectable
    val interaction = if (selectable) Modifier.clickable(role = Role.Checkbox, onClick = onToggle) else Modifier
    Row(
        modifier = Modifier.fillMaxWidth().height(72.dp).then(interaction).semantics {
            contentDescription = "${candidate.track.title}，${candidate.status.label}"
            if (!selectable) disabled()
        }.padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Checkbox(checked = selected, onCheckedChange = if (selectable) { { onToggle() } } else null, enabled = selectable)
        CloudArtwork(candidate.track.title)
        Column(Modifier.weight(1f)) {
            Text(candidate.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (selectable) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary, fontWeight = FontWeight.Medium)
            Text("${candidate.track.artist} · ${candidate.sourceLabel}", maxLines = 1, overflow = TextOverflow.Ellipsis, color = KcpTheme.colors.textSecondary)
        }
        candidate.sizeBytes?.let { Text(formatCloudBytes(it), color = KcpTheme.colors.textSecondary) }
        Text(candidate.status.label, modifier = Modifier.widthIn(min = 88.dp), color = if (selectable) KcpTheme.colors.accent else KcpTheme.colors.textSecondary)
    }
}

@Composable
private fun UploadPickerConfirmBar(
    picker: CloudUploadPickerState,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = picker.confirmEnabled,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        Column(Modifier.weight(1f)) {
            Text("已选 ${picker.selectedCount} 首", color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            picker.selectedKnownSizeBytes?.let { knownBytes ->
                Text(
                    buildString {
                        append("已知大小 ${formatCloudBytes(knownBytes)}")
                        if (picker.selectedUnknownSizeCount > 0) append("，${picker.selectedUnknownSizeCount} 首大小未知")
                    },
                    color = KcpTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Text("上传功能暂不可用；当前选择不会写入真实云盘。", color = KcpTheme.colors.textSecondary, style = MaterialTheme.typography.labelMedium)
        }
        OutlinedButton(onClick = onCancel) { Text("取消") }
        Button(onClick = onConfirm, enabled = confirmEnabled && picker.confirmEnabled) {
            Text(if (confirmEnabled) "确认上传" else "暂不可用")
        }
    }
}

@Composable
private fun CloudArtwork(title: String) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(KcpRadii.sm)).background(
            Brush.linearGradient(listOf(Color(0xFFDDF1FF), Color(0xFFDCDFFF), Color(0xFFFFE6F0))),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(title.take(1).ifBlank { "♪" }, color = KcpTheme.colors.accent, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CloudLoggedOutGate(onLogin: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AccountCapabilityGate(
            title = "登录后使用私人音乐云盘",
            message = "云盘是账号能力。登录前不会将未登录状态视为加载错误。",
            onLogin = onLogin,
            modifier = Modifier.widthIn(max = 620.dp),
        )
    }
}

@Composable
private fun CloudLoading(modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
            CircularProgressIndicator()
            Text("正在加载云盘内容…", color = KcpTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun CloudEmpty(onUpload: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        LibraryEmptyState("云盘暂无歌曲", "当前账号的云盘没有成员。")
        Spacer(Modifier.height(KcpSpacing.md))
        Button(onClick = onUpload) { Text("上传") }
    }
}

@Composable
private fun CloudError(onRetry: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), Modifier.widthIn(max = 620.dp).fillMaxWidth()) {
            Column(Modifier.padding(KcpSpacing.xl), verticalArrangement = Arrangement.spacedBy(KcpSpacing.md), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("云盘内容暂时无法加载", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textPrimary)
                Text("本地音乐与播放能力不受影响。", color = KcpTheme.colors.textSecondary)
                OutlinedButton(onClick = onRetry) { Text("重试") }
            }
        }
    }
}

@Composable
private fun CloudCenteredMessage(title: String, message: String, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(message, color = KcpTheme.colors.textSecondary)
        }
    }
}
