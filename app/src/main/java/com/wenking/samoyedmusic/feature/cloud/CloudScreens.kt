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
import androidx.compose.runtime.key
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
import androidx.compose.ui.layout.ContentScale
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
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.metadata.cloudMetadataPresentation
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.localmusic.ManagedDownloadActiveRow
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionGroup
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.SongOverflowSurface
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteAuthBinding
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteSubmitResult
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage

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
    capacityState: CloudCapacityState = CloudCapacityState.Idle,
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
    uploadTasks: List<CloudUploadTask> = emptyList(),
    onUploads: () -> Unit = {},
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
                        subtitle = cloudCapacityHeaderSubtitle(sessionState, capacityState),
                        onBack = onBack,
                        onSearch = if (sessionState == AccountSessionState.LoggedIn) onSearch else null,
                    )
                }
                item("cloud-header-gap") { Spacer(Modifier.height(KcpSpacing.md)) }
                item("cloud-capacity") { CloudCapacityCard(capacityState, onRetry) }
                item("cloud-capacity-gap") { Spacer(Modifier.height(KcpSpacing.sm)) }
                if (uploadTasks.any {
                        it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded &&
                            it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled
                    }
                ) {
                    item("cloud-upload-status") {
                        CloudUploadStatusSurface(uploadTasks = uploadTasks, onOpen = onUploads)
                    }
                    item("cloud-upload-status-gap") { Spacer(Modifier.height(KcpSpacing.sm)) }
                }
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
            title = "从私人音乐云盘移除？",
            message = "确定将《" + confirmation.displayName.ifBlank { "此云盘项目" } +
                "》从当前账号的私人音乐云盘移除吗？此操作不会删除设备上的本地音乐文件。",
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
            title = "从私人音乐云盘移除？",
            message = "确定将《" + confirmation.displayName.ifBlank { "此云盘项目" } +
                "》从当前账号的私人音乐云盘移除吗？此操作不会删除设备上的本地音乐文件。",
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
    onSubmit: (List<CloudUploadCandidate>) -> CloudUploadAdmissionResult,
    onAdmitted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val picker = pickerStateOwner.pickerState
    var submissionError by remember { mutableStateOf<String?>(null) }
    BackHandler {
        pickerStateOwner.cancelUploadPicker()
        onCancel()
    }
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            CloudHeader("选择歌曲上传", "选择真实本地音频并加入上传队列", onBack = {
                pickerStateOwner.cancelUploadPicker()
                onCancel()
            }, onSearch = null, backContentDescription = "返回云盘")
            Spacer(Modifier.height(KcpSpacing.md))
            if (sessionState == AccountSessionState.LoggedOut) {
                CloudLoggedOutGate(onLogin, Modifier.weight(1f))
                return@Column
            }
            if (picker == null) {
                CloudCenteredMessage("没有可上传候选", "请返回云盘后重新选择本地歌曲。", Modifier.weight(1f))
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
                onConfirm = {
                    submissionError = null
                    when (val result = onSubmit(picker.selectedCandidates)) {
                        is CloudUploadAdmissionResult.Admitted -> {
                            pickerStateOwner.cancelUploadPicker()
                            onAdmitted()
                        }
                        is CloudUploadAdmissionResult.Rejected -> submissionError = result.message
                    }
                },
            )
            submissionError?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.fillMaxWidth().padding(top = KcpSpacing.xs),
                )
            }
        }
    }
}

@Composable
fun CloudUploadManagerScreen(
    tasks: List<CloudUploadTask>,
    onBack: () -> Unit,
    onCancel: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onRetry: (String) -> Unit,
    onRecheck: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visibleTasks = tasks.filterNot {
        it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded
    }
    val active = visibleTasks.count { !it.terminal }
    val completed = tasks.count { it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded }
    val confirming = visibleTasks.count {
        it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Ambiguous
    }
    val failed = visibleTasks.count {
        it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed
    }
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            CloudHeader(
                "上传管理",
                "上传中 $active · 已完成 $completed · 待确认 $confirming · 失败 $failed",
                onBack,
                null,
                "返回私人音乐云盘",
            )
            Spacer(Modifier.height(KcpSpacing.sm))
            if (visibleTasks.isEmpty()) {
                CloudCenteredMessage("暂无上传任务", "从云盘页面选择本地歌曲后，任务会显示在这里。", Modifier.weight(1f))
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    items(visibleTasks, key = CloudUploadTask::taskId) { task ->
                        CloudUploadTaskRow(task, onCancel, onDismiss, onRetry, onRecheck)
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudUploadStatusSurface(uploadTasks: List<CloudUploadTask>, onOpen: () -> Unit) {
    val attention = uploadTasks.filter {
        it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded &&
            it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled
    }
    if (attention.isEmpty()) return
    val active = attention.count { !it.terminal }
    val title = if (active > 0) "正在上传 $active 首歌曲" else "有 " + attention.size + " 个上传任务需要处理"
    KcpGlassSurface(
        GlassLevel.Level1,
        RoundedCornerShape(KcpRadii.lg),
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                Text("点击查看上传任务", color = KcpTheme.colors.textSecondary)
            }
            Text("›", color = KcpTheme.colors.textSecondary, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun CloudUploadTaskRow(
    task: CloudUploadTask,
    onCancel: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onRetry: (String) -> Unit,
    onRecheck: (String) -> Unit,
) {
    val fraction = task.totalBytes?.takeIf { it > 0L }?.let {
        (task.bytesUploaded.toDouble() / it.toDouble()).coerceIn(0.0, 1.0).toFloat()
    }
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.lg), Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CloudArtwork(task.asset.displayName)
                Spacer(Modifier.width(KcpSpacing.md))
                Column(Modifier.weight(1f)) {
                    Text(task.asset.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(
                        listOf(task.asset.artist, task.asset.extension.uppercase()).filter(String::isNotBlank).joinToString(" · "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
                Text(cloudUploadTaskStatus(task), color = KcpTheme.colors.textSecondary, style = MaterialTheme.typography.labelMedium)
            }
            if (fraction != null) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(
                    formatCloudBytes(task.bytesUploaded) + " / " + formatCloudBytes(requireNotNull(task.totalBytes)),
                    color = KcpTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelSmall,
                )
            } else if (!task.terminal) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                when (task.phase) {
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed -> {
                        OutlinedButton(onClick = { onDismiss(task.taskId) }) { Text("取消") }
                        Spacer(Modifier.width(KcpSpacing.sm))
                        OutlinedButton(onClick = { onRetry(task.taskId) }) { Text("重试") }
                    }
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled ->
                        OutlinedButton(onClick = { onDismiss(task.taskId) }) { Text("移除") }
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Ambiguous -> {
                        OutlinedButton(onClick = { onDismiss(task.taskId) }) { Text("移除任务") }
                        Spacer(Modifier.width(KcpSpacing.sm))
                        OutlinedButton(onClick = { onRecheck(task.taskId) }) { Text("重新检查") }
                    }
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded -> Unit
                    else -> OutlinedButton(onClick = { onCancel(task.taskId) }) { Text("取消") }
                }
            }
        }
    }
}

private fun cloudUploadTaskStatus(task: CloudUploadTask): String = task.message ?: when (task.phase) {
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Preparing -> "正在准备"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Hashing -> "正在校验文件"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Authorizing -> "正在获取上传授权"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Uploading -> "正在上传"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Finalizing -> "正在完成文件传输"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.AddingFiles,
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Reconciling,
    -> "正在同步云盘"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded -> "上传成功 · 已在云盘中确认"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed -> "上传失败 · 重试"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled -> "已取消"
    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Ambiguous -> "正在确认上传结果"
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

internal fun cloudCapacityHeaderSubtitle(
    sessionState: AccountSessionState,
    capacityState: CloudCapacityState,
): String {
    if (sessionState != AccountSessionState.LoggedIn) return "账号音乐能力"
    return when (capacityState) {
        is CloudCapacityState.Available -> {
            val snapshot = capacityState.snapshot
            "已使用 ${formatCloudBytes(requireNotNull(snapshot.usedBytes))} / ${formatCloudBytes(requireNotNull(snapshot.totalBytes))}"
        }
        is CloudCapacityState.Partial -> capacityState.snapshot.usedBytes?.let {
            "已使用 ${formatCloudBytes(it)}"
        } ?: capacityState.snapshot.totalBytes?.let {
            "总容量 ${formatCloudBytes(it)}"
        } ?: "容量信息暂不可用"
        is CloudCapacityState.Loading -> "正在读取云盘容量"
        else -> "容量信息暂不可用"
    }
}

@Composable
private fun CloudCapacityCard(
    state: CloudCapacityState,
    onRetry: () -> Unit,
) {
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(KcpSpacing.lg), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(KcpTheme.colors.accentSoft), contentAlignment = Alignment.Center) {
                Text("☁", color = KcpTheme.colors.accent, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(KcpSpacing.md))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                Text("云盘容量", color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                when (state) {
                    is CloudCapacityState.Available -> {
                        val snapshot = state.snapshot
                        val used = requireNotNull(snapshot.usedBytes)
                        val total = requireNotNull(snapshot.totalBytes)
                        Text(
                            "已使用 ${formatCloudBytes(used)} / 总容量 ${formatCloudBytes(total)}",
                            color = KcpTheme.colors.textSecondary,
                        )
                        snapshot.usageFraction?.let { fraction ->
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = KcpTheme.colors.accent,
                                trackColor = KcpTheme.colors.divider,
                            )
                        }
                        snapshot.availableBytes?.let { remaining ->
                            Text(
                                "剩余 ${formatCloudBytes(remaining)}",
                                color = KcpTheme.colors.textSecondary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    is CloudCapacityState.Partial -> {
                        state.snapshot.usedBytes?.let {
                            Text("已使用 ${formatCloudBytes(it)}", color = KcpTheme.colors.textSecondary)
                        }
                        state.snapshot.totalBytes?.let {
                            Text("总容量 ${formatCloudBytes(it)}", color = KcpTheme.colors.textSecondary)
                        }
                        Text(
                            if (state.snapshot.totalBytes == null) "总容量暂不可用" else "已使用容量暂不可用",
                            color = KcpTheme.colors.textSecondary,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    is CloudCapacityState.Loading -> {
                        Text("正在读取 Provider 容量信息", color = KcpTheme.colors.textSecondary)
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(3.dp),
                            color = KcpTheme.colors.accent,
                            trackColor = KcpTheme.colors.divider,
                        )
                    }
                    else -> {
                        Text("容量信息暂不可用", color = KcpTheme.colors.textSecondary)
                        Text(
                            "当前没有可用于展示的可信 Provider 容量数据。",
                            color = KcpTheme.colors.textSecondary,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        OutlinedButton(onClick = onRetry) { Text("重试") }
                    }
                }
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
    val metadataPresentation = cloudMetadataPresentation(item)
    val displayName = metadataPresentation.title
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
            if (song != null) {
                onSongActionRequest(
                    cloudSongActionRequest(
                        song = song,
                        anchor = anchor,
                        playbackEntry = queue.getOrNull(queueIndex),
                        onCloudDownload = downloadIntent?.let { intent -> { onDownload(intent) } },
                        onCloudRemove = if (deleteEnabled) {
                            { onDeleteRequest(item.membershipId, displayName) }
                        } else {
                            null
                        },
                    ),
                )
            } else {
                actionsOpen = true
            }
        },
        selection = selection,
        artwork = {
            CloudArtwork(
                title = displayName,
                artworkUrl = metadataPresentation.artworkUrl,
                stableIdentity = metadataPresentation.canonicalIdentityKey
                    ?: cloudMembershipPresentationKey(item.membershipId),
            )
        },
        metadata = {
            LibraryMetadataCell(metadataPresentation.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
            LibraryMetadataCell(metadataPresentation.album.orEmpty(), Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
            LibraryMetadataCell(metadataPresentation.durationLabel, Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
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
            anchor = songActionAnchor,
            downloadAvailable = downloadIntent != null,
            downloadPresentation = downloadPresentation,
            deleteEnabled = deleteEnabled,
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
    anchor: SongOverflowAnchor?,
    downloadAvailable: Boolean,
    downloadPresentation: CloudDownloadMenuPresentation,
    deleteEnabled: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    SongOverflowSurface(
        title = displayName.ifBlank { "云盘项目" },
        anchor = anchor,
        actions = listOf(
            SongAction(
                SongActionId.CloudDownloadOriginal,
                downloadPresentation.label,
                group = SongActionGroup.PersonalLibrary,
                enabled = downloadAvailable && downloadPresentation.enabled,
            ),
            SongAction(
                SongActionId.RemoveFromCloud,
                "从云盘移除",
                destructive = true,
                group = SongActionGroup.ContextRemoval,
                enabled = deleteEnabled,
            ),
        ),
        onAction = { action ->
            onDismiss()
            when (action.id) {
                SongActionId.CloudDownloadOriginal -> if (action.enabled) onDownload()
                SongActionId.RemoveFromCloud -> if (action.enabled) onDelete()
                else -> Unit
            }
        },
        onDismiss = onDismiss,
    )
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
    cloudMetadataPresentation(item).durationLabel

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
            Text(
                candidate.track.artist + " · " + cloudUploadFormatLabel(candidate) + " · " + candidate.sourceLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = KcpTheme.colors.textSecondary,
            )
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
            Text("已选择 ${picker.selectedCount} 首 · 总大小", color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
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
        }
        OutlinedButton(onClick = onCancel) { Text("取消") }
        Button(onClick = onConfirm, enabled = confirmEnabled && picker.confirmEnabled) {
            Text("上传到云盘")
        }
    }
}

private fun cloudUploadFormatLabel(candidate: CloudUploadCandidate): String = when (val track = candidate.track) {
    is com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack -> track.format
    is com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack -> track.format
}?.uppercase()?.takeIf(String::isNotBlank) ?: "音频"

@Composable
private fun CloudArtwork(
    title: String,
    artworkUrl: String? = null,
    stableIdentity: String = title,
) {
    val artworkModel = metadataArtworkModel(artworkUrl)
    val artworkIdentity = metadataArtworkIdentity(stableIdentity, artworkUrl)
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(KcpRadii.sm)).background(
            Brush.linearGradient(listOf(Color(0xFFDDF1FF), Color(0xFFDCDFFF), Color(0xFFFFE6F0))),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(metadataTitleLabel(title).take(1), color = KcpTheme.colors.accent, fontWeight = FontWeight.SemiBold)
        if (artworkModel != null) {
            key(artworkIdentity) {
                AsyncImage(
                    model = artworkModel,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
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
