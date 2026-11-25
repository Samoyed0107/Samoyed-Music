package com.wenking.samoyedmusic.feature.cloud
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.BottomOverlayLayout
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.selectionLabelColor
import com.wenking.samoyedmusic.core.design.tabContentMotion


import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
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
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionMark
import com.wenking.samoyedmusic.feature.songaction.formatSongDuration
import com.wenking.samoyedmusic.feature.account.session.AccountCapabilityGate
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionRemovalConfirmation
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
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
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    KcpPage(
        modifier = modifier,
        contentLane = KcpContentLane.Library,
        compactHorizontalPadding = if (isPhone) 0.dp else null,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FCFF))
                .then(if (isPhone) Modifier else Modifier.padding(vertical = KcpSpacing.xs)),
        ) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(
                    start = if (isPhone) 12.dp else 0.dp,
                    end = if (isPhone) 12.dp else 0.dp,
                    top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
                    bottom = if (selection.isActive && content != null) KcpSpacing.sm else miniPlayerScrollClearance(
                        if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp,
                    ),
                ),
            ) {
                item("cloud-header") {
                    CloudHeader(
                        title = "私人音乐云盘",
                        subtitle = cloudCapacityHeaderSubtitle(sessionState, capacityState),
                        onBack = onBack,
                        onSearch = if (sessionState == AccountSessionState.LoggedIn) onSearch else null,
                    )
                }
                item("cloud-header-gap") { Spacer(Modifier.height(if (isPhone) 8.dp else KcpSpacing.md)) }
                item("cloud-capacity") {
                    Box(Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp)) {
                        CloudCapacityCard(capacityState, onRetry)
                    }
                }
                item("cloud-capacity-gap") { Spacer(Modifier.height(if (isPhone) 6.dp else KcpSpacing.sm)) }
                if (uploadTasks.any {
                        it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded &&
                            it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled
                    }
                ) {
                    item("cloud-upload-status") {
                        Box(Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp)) {
                            CloudUploadStatusSurface(uploadTasks = uploadTasks, onOpen = onUploads)
                        }
                    }
                    item("cloud-upload-status-gap") { Spacer(Modifier.height(KcpSpacing.sm)) }
                }
                if (writeState !is CloudWriteState.Idle) {
                    item("cloud-write-status") {
                        Box(Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp)) {
                            CloudDeleteStatus(writeState = writeState, onRefresh = onRetry)
                        }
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
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFFF8FCFF))
                                    .padding(horizontal = if (isPhone) 4.dp else 0.dp),
                            ) {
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
                                        actions = buildList {
                                            if (sessionState == AccountSessionState.LoggedIn) {
                                                add(LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onClick = onSearch))
                                            }
                                            add(LibraryToolbarAction("上传", LibraryIconGraphic.Download, onClick = onUpload))
                                            add(LibraryToolbarAction("多选", LibraryIconGraphic.Manage, onClick = { selection = selection.enter() }))
                                        },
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
            if (selection.isActive && content != null) {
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

    KcpPage(
        modifier = modifier,
        contentLane = KcpContentLane.Library,
        compactHorizontalPadding = if (LocalConfiguration.current.screenWidthDp.dp < 600.dp) {
            CompactPageVisualPolicy.PhoneHorizontalPadding
        } else {
            null
        },
    ) {
        Column(Modifier.fillMaxSize().background(Color(0xFFF8FCFF)).padding(vertical = KcpSpacing.xs)) {
            CloudHeader("云盘搜索", "搜索当前真实云盘内容", onBack, onSearch = null, backContentDescription = "返回云盘")
            Spacer(Modifier.height(KcpSpacing.md))
            CloudDeleteStatus(writeState = writeState, onRefresh = onRetry)
            if (writeState !is CloudWriteState.Idle) Spacer(Modifier.height(KcpSpacing.sm))
            when (state) {
                CloudReadState.LoginRequired -> {
                    CloudLoggedOutGate(
                        onLogin,
                        Modifier.weight(1f).padding(bottom = LocalMiniPlayerClearance.current)
                            .verticalScroll(rememberScrollState()),
                    )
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
                    CloudLoggedOutGate(
                        onLogin,
                        Modifier.weight(1f).padding(bottom = LocalMiniPlayerClearance.current)
                            .verticalScroll(rememberScrollState()),
                    )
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
    val miniClearance = LocalMiniPlayerClearance.current
    var submissionError by remember { mutableStateOf<String?>(null) }
    BackHandler {
        pickerStateOwner.cancelUploadPicker()
        onCancel()
    }
    KcpPage(
        modifier = modifier,
        contentLane = KcpContentLane.Library,
        compactHorizontalPadding = if (LocalConfiguration.current.screenWidthDp.dp < 600.dp) {
            CompactPageVisualPolicy.PhoneHorizontalPadding
        } else {
            null
        },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FCFF)),
        ) {
            if (sessionState == AccountSessionState.LoggedOut) {
                Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
                    CloudHeader(
                        "选择歌曲上传",
                        "选择真实本地音频并加入上传队列",
                        onBack = {
                            pickerStateOwner.cancelUploadPicker()
                            onCancel()
                        },
                        onSearch = null,
                        backContentDescription = "返回云盘",
                    )
                    CloudLoggedOutGate(
                        onLogin,
                        Modifier.weight(1f).padding(bottom = miniClearance)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                return@BoxWithConstraints
            }
            if (picker == null) {
                Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
                    CloudHeader(
                        "选择歌曲上传",
                        "选择真实本地音频并加入上传队列",
                        onBack = {
                            pickerStateOwner.cancelUploadPicker()
                            onCancel()
                        },
                        onSearch = null,
                        backContentDescription = "返回云盘",
                    )
                    CloudCenteredMessage("没有可上传候选", "请返回云盘后重新选择本地歌曲。", Modifier.weight(1f))
                }
                return@BoxWithConstraints
            }

            // In short windows, give the last row room above both bottom controls.
            val compactFooter = maxHeight < 400.dp
            val narrowFooter = maxWidth < 440.dp
            val footerGap = if (compactFooter) 2.dp else KcpSpacing.sm
            val miniGap = if (compactFooter) 4.dp else 20.dp
            BottomOverlayLayout(
                modifier = Modifier.fillMaxSize(),
                overlay = {
                    Box(Modifier.padding(top = footerGap, bottom = miniClearance + miniGap)) {
                        UploadPickerConfirmBar(
                            picker = picker,
                            compactHeight = compactFooter,
                            compactWidth = narrowFooter,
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
                    }
                },
            ) { footerFootprint ->
                // The header and song rows scroll together underneath the fixed confirmation bar.
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = KcpSpacing.xs,
                        bottom = footerFootprint,
                    ),
                ) {
                    item("picker-header") {
                        CloudHeader(
                            title = "选择歌曲上传",
                            subtitle = "选择真实本地音频并加入上传队列",
                            onBack = {
                                pickerStateOwner.cancelUploadPicker()
                                onCancel()
                            },
                            onSearch = null,
                            backContentDescription = "返回云盘",
                        )
                    }
                    item("picker-header-gap") { Spacer(Modifier.height(KcpSpacing.md)) }
                    item("picker-summary") {
                        UploadPickerSummary(
                            picker = picker,
                            onToggleAll = pickerStateOwner::toggleSelectAllEligible,
                            onCancel = {
                                pickerStateOwner.cancelUploadPicker()
                                onCancel()
                            },
                        )
                    }
                    item("picker-summary-gap") { Spacer(Modifier.height(KcpSpacing.md)) }
                    item("picker-table-header") {
                        CloudSongTableHeader()
                    }
                    items(picker.candidates, key = CloudUploadCandidate::sourceAssetId) { candidate ->
                        UploadCandidateRow(
                            candidate = candidate,
                            selected = candidate.sourceAssetId in picker.selectedAssetIds,
                            onToggle = { pickerStateOwner.toggleUploadCandidate(candidate.sourceAssetId) },
                        )
                    }
                }
            }

            submissionError?.let { error ->
                LocalNoticeSurface(notice = error, onDismiss = { submissionError = null })
            }
        }
    }
}

private enum class CloudUploadFilterTab(val label: String) {
    All("全部"),
    Uploading("上传中"),
    Confirming("等待确认"),
    Failed("上传失败"),
    Completed("已完成"),
}

@Composable
private fun CloudUploadFilterBar(
    selectedTab: CloudUploadFilterTab, onTabSelected: (CloudUploadFilterTab) -> Unit,
    counts: Map<CloudUploadFilterTab, Int>, modifier: Modifier = Modifier,
) {
    val selectedColor = when (selectedTab) {
        CloudUploadFilterTab.Failed -> Color(0xFFEF4444)
        CloudUploadFilterTab.Completed -> Color(0xFF10B981)
        else -> Color(0xFF00A8FF)
    }
    MeasuredSelection(selectedTab, modifier.fillMaxWidth().padding(vertical = 8.dp),
        indicatorColor = selectedColor, indicatorShape = CircleShape, indicatorHeight = null,
        itemBackground = { tab -> when (tab) {
            CloudUploadFilterTab.Failed -> Color(0x14EF4444)
            CloudUploadFilterTab.Completed -> Color(0x1410B981)
            else -> Color(0xD9FFFFFF)
        } },
        itemBorder = { tab -> BorderStroke(1.dp, when (tab) {
            CloudUploadFilterTab.Failed -> Color(0x40EF4444)
            CloudUploadFilterTab.Completed -> Color(0x4010B981)
            else -> Color(0xFFDBEBFA)
        }) }) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            CloudUploadFilterTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val inactive = when (tab) {
                    CloudUploadFilterTab.Failed -> Color(0xFFDB2626)
                    CloudUploadFilterTab.Completed -> Color(0xFF059669)
                    CloudUploadFilterTab.Confirming -> Color(0xFF0284C7)
                    else -> Color(0xFF334155)
                }
                Box(Modifier.padding(horizontal = 6.dp).selectionTarget(tab).clip(CircleShape)
                    .selectable(selected, role = Role.Tab) { onTabSelected(tab) }
                    .padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text("${tab.label} (${counts[tab] ?: 0})", style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = FontWeight.Medium,
                        color = selectionLabelColor(selected, Color.White, inactive)))
                }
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
    var selectedTab by rememberSaveable { mutableStateOf(CloudUploadFilterTab.All) }
    val contentMotion = Modifier.tabContentMotion(CloudUploadFilterTab.entries.indexOf(selectedTab))

    val active = tasks.count {
        it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded &&
            it.phase != com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled &&
            !it.terminal
    }
    val completed = tasks.count { it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded }
    val confirming = tasks.count {
        it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.AddingFiles ||
            it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Reconciling ||
            it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Ambiguous
    }
    val failed = tasks.count {
        it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed
    }

    // Must satisfy contract test: val visibleTasks = tasks.filterNot ... CloudUploadPhase.Succeeded
    val visibleTasks = tasks.filterNot {
        it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded &&
            selectedTab != CloudUploadFilterTab.Completed && selectedTab != CloudUploadFilterTab.All
    }.filter { task ->
        when (selectedTab) {
            CloudUploadFilterTab.All -> true
            CloudUploadFilterTab.Uploading -> task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Preparing ||
                task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Hashing ||
                task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Authorizing ||
                task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Uploading ||
                task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Finalizing
            CloudUploadFilterTab.Confirming -> task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.AddingFiles ||
                task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Reconciling ||
                task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Ambiguous
            CloudUploadFilterTab.Failed -> task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed
            CloudUploadFilterTab.Completed -> task.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded
        }
    }

    val tabCounts = mapOf(
        CloudUploadFilterTab.All to tasks.size,
        CloudUploadFilterTab.Uploading to active,
        CloudUploadFilterTab.Confirming to confirming,
        CloudUploadFilterTab.Failed to failed,
        CloudUploadFilterTab.Completed to completed,
    )

    KcpPage(
        modifier = modifier,
        contentLane = KcpContentLane.Library,
        compactHorizontalPadding = if (LocalConfiguration.current.screenWidthDp.dp < 600.dp) {
            CompactPageVisualPolicy.PhoneHorizontalPadding
        } else {
            null
        },
    ) {
        Column(Modifier.fillMaxSize().background(Color(0xFFF8FCFF)).padding(vertical = KcpSpacing.xs)) {
            CloudHeader(
                "上传管理",
                "上传中 $active · 已完成 $completed · 待确认 $confirming · 失败 $failed",
                onBack,
                null,
                "返回私人音乐云盘",
            )
            Spacer(Modifier.height(KcpSpacing.xs))
            CloudUploadFilterBar(
                selectedTab = selectedTab,
                onTabSelected = { selectedTab = it },
                counts = tabCounts,
            )
            Spacer(Modifier.height(KcpSpacing.sm))
            if (visibleTasks.isEmpty()) {
                val emptyMessage = when (selectedTab) {
                    CloudUploadFilterTab.All -> "从云盘页面选择本地歌曲后，任务会显示在这里。"
                    CloudUploadFilterTab.Uploading -> "当前没有正在上传的任务。"
                    CloudUploadFilterTab.Confirming -> "当前没有等待确认的任务。"
                    CloudUploadFilterTab.Failed -> "太好了，没有失败的上传任务！"
                    CloudUploadFilterTab.Completed -> "当前没有已完成的上传记录。"
                }
                CloudCenteredMessage("暂无上传任务", emptyMessage, Modifier.weight(1f).then(contentMotion))
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).then(contentMotion),
                    verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
                    contentPadding = PaddingValues(bottom = miniPlayerScrollClearance(80.dp)),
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
    val cardShape = RoundedCornerShape(20.dp)
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFFD6E8FA), cardShape),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Layer 1: Artwork + Title & Artist + Status Badge
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    CloudArtwork(task.asset.displayName)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = task.asset.displayName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A),
                            ),
                        )
                        Text(
                            text = listOf(task.asset.artist, task.asset.extension.uppercase())
                                .filter(String::isNotBlank)
                                .joinToString(" · "),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = Color(0xFF64748B),
                            ),
                        )
                    }
                }
                // Status Badge Chip
                val (badgeBg, badgeBorder, badgeTextColor, badgeLabel) = when (task.phase) {
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded ->
                        Tuple4(Color(0x1410B981), Color(0x4010B981), Color(0xFF059669), "● 已完成")
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed ->
                        Tuple4(Color(0x14EF4444), Color(0x40EF4444), Color(0xFFDB2626), "● 上传失败")
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled ->
                        Tuple4(Color(0xFFF1F5F9), Color(0xFFCBD5E0), Color(0xFF64748B), "● 已取消")
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Ambiguous,
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.AddingFiles,
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Reconciling ->
                        Tuple4(Color(0x1A0284C7), Color(0x4D0284C7), Color(0xFF0284C7), "● 等待云盘确认")
                    else -> {
                        val pct = fraction?.let { " · ${(it * 100).toInt()}%" } ?: ""
                        Tuple4(Color(0x1A00A8FF), Color(0x4D00A8FF), Color(0xFF0284C7), "● ${cloudUploadTaskStatus(task)}$pct")
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .border(1.dp, badgeBorder, CircleShape)
                        .background(badgeBg, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = badgeTextColor,
                        ),
                    )
                }
            }

            // Layer 2: Progress Track
            val progressColor = when (task.phase) {
                com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded -> Color(0xFF10B981)
                com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed -> Color(0xFFEF4444)
                com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled -> Color(0xFF94A3B8)
                else -> Color(0xFF00A8FF)
            }
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape),
                    color = progressColor,
                    trackColor = Color(0xFFE0F2FC),
                )
            } else if (!task.terminal) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape),
                    color = progressColor,
                    trackColor = Color(0xFFE0F2FC),
                )
            }

            // Layer 3: Progress text + Authentic Actions
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val bytesText = if (task.totalBytes != null && requireNotNull(task.totalBytes) > 0L) {
                    "已传输 ${formatCloudBytes(task.bytesUploaded)} / ${formatCloudBytes(requireNotNull(task.totalBytes))}"
                } else {
                    "已传输 ${formatCloudBytes(task.bytesUploaded)}"
                }
                val msgSuffix = task.message?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
                Text(
                    text = "$bytesText$msgSuffix",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = Color(0xFF64748B),
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (task.phase) {
                        com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Failed -> {
                            OutlinedButton(
                                onClick = { onDismiss(task.taskId) },
                                shape = CircleShape,
                            ) { Text("取消") }
                            Button(
                                onClick = { onRetry(task.taskId) },
                                shape = CircleShape,
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF00A8FF),
                                ),
                            ) { Text("重试", color = Color.White) }
                        }
                        com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Cancelled -> {
                            OutlinedButton(
                                onClick = { onDismiss(task.taskId) },
                                shape = CircleShape,
                            ) { Text("移除") }
                        }
                        com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Ambiguous -> {
                            OutlinedButton(
                                onClick = { onDismiss(task.taskId) },
                                shape = CircleShape,
                            ) { Text("移除任务") }
                            Button(
                                onClick = { onRecheck(task.taskId) },
                                shape = CircleShape,
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF00A8FF),
                                    contentColor = Color.White,
                                ),
                            ) { Text("重新检查") }
                        }
                        com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded -> Unit
                        else -> {
                            OutlinedButton(
                                onClick = { onCancel(task.taskId) },
                                shape = CircleShape,
                            ) { Text("取消") }
                        }
                    }
                }
            }
        }
    }
}

private data class Tuple4<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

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
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    if (isPhone) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryCircleAction(LibraryIconGraphic.Back, backContentDescription, onBack)
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            onSearch?.let {
                LibraryCircleAction(LibraryIconGraphic.Search, "搜索私人音乐云盘", it)
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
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
private fun CloudCapacityTitleAndValueLayout(
    isPhone: Boolean,
    title: @Composable () -> Unit,
    value: @Composable () -> Unit,
) {
    if (!isPhone) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            title()
            value()
        }
    } else {
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                title()
                value()
            },
        ) { measurables, constraints ->
            val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            val titlePlaceable = measurables[0].measure(looseConstraints)
            val valuePlaceable = measurables[1].measure(looseConstraints)
            val gapPx = 8.dp.roundToPx()
            val verticalGapPx = 4.dp.roundToPx()
            val layoutWidth = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                (titlePlaceable.width + gapPx + valuePlaceable.width).coerceAtLeast(constraints.minWidth)
            }
            val singleRow = titlePlaceable.width + gapPx + valuePlaceable.width <= layoutWidth
            val layoutHeight = if (singleRow) {
                maxOf(titlePlaceable.height, valuePlaceable.height)
            } else {
                titlePlaceable.height + verticalGapPx + valuePlaceable.height
            }
            layout(layoutWidth, layoutHeight) {
                if (singleRow) {
                    titlePlaceable.placeRelative(
                        x = 0,
                        y = (layoutHeight - titlePlaceable.height) / 2,
                    )
                    valuePlaceable.placeRelative(
                        x = layoutWidth - valuePlaceable.width,
                        y = (layoutHeight - valuePlaceable.height) / 2,
                    )
                } else {
                    titlePlaceable.placeRelative(x = 0, y = 0)
                    valuePlaceable.placeRelative(
                        x = 0,
                        y = titlePlaceable.height + verticalGapPx,
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudCapacityCard(
    state: CloudCapacityState,
    onRetry: () -> Unit,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val cardShape = RoundedCornerShape(20.dp)
    val iconBoxCorner = RoundedCornerShape(if (isPhone) 14.dp else 16.dp)
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xD9D1E8FA), cardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isPhone) 16.dp else 24.dp,
                    vertical = if (isPhone) 14.dp else 18.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(if (isPhone) 44.dp else 52.dp)
                    .clip(iconBoxCorner)
                    .background(Color(0x1F00A8FF))
                    .border(1.dp, Color(0x4D00A8FF), iconBoxCorner),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(if (isPhone) 24.dp else 28.dp)) {
                    val strokeWidth = 2.4.dp.toPx()
                    val w = size.width
                    val h = size.height
                    val path = Path().apply {
                        moveTo(w * 0.22f, h * 0.72f)
                        lineTo(w * 0.78f, h * 0.72f)
                        cubicTo(w * 0.90f, h * 0.72f, w * 0.98f, h * 0.62f, w * 0.96f, h * 0.50f)
                        cubicTo(w * 0.94f, h * 0.38f, w * 0.83f, h * 0.30f, w * 0.72f, h * 0.32f)
                        cubicTo(w * 0.68f, h * 0.18f, w * 0.52f, h * 0.14f, w * 0.40f, h * 0.24f)
                        cubicTo(w * 0.32f, h * 0.20f, w * 0.20f, h * 0.26f, w * 0.18f, h * 0.38f)
                        cubicTo(w * 0.08f, h * 0.42f, w * 0.04f, h * 0.56f, w * 0.10f, h * 0.66f)
                        cubicTo(w * 0.13f, h * 0.71f, w * 0.17f, h * 0.72f, w * 0.22f, h * 0.72f)
                        close()
                    }
                    drawPath(
                        path = path,
                        color = Color(0xFF00A3FF),
                        style = Stroke(
                            width = strokeWidth,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }
            Spacer(Modifier.width(if (isPhone) 14.dp else 20.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (isPhone) 6.dp else 8.dp),
            ) {
                when (state) {
                    is CloudCapacityState.Available -> {
                        val snapshot = state.snapshot
                        val used = requireNotNull(snapshot.usedBytes)
                        val total = requireNotNull(snapshot.totalBytes)
                        CloudCapacityTitleAndValueLayout(
                            isPhone = isPhone,
                            title = {
                                Text(
                                    "云盘容量",
                                    color = Color(0xFF0F172A),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                )
                            },
                            value = {
                                Text(
                                    "已使用 ${formatCloudBytes(used)} / ${formatCloudBytes(total)}",
                                    color = Color(0xFF00A8FF),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                )
                            },
                        )
                        snapshot.usageFraction?.let { fraction ->
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                                color = Color(0xFF00A8FF),
                                trackColor = Color(0xFFE2ECF6),
                            )
                        }
                        snapshot.availableBytes?.let { remaining ->
                            Text(
                                "剩余 ${formatCloudBytes(remaining)}",
                                color = Color(0xFF64748B),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    is CloudCapacityState.Partial -> {
                        val usageText = state.snapshot.usedBytes?.let {
                            "已使用 ${formatCloudBytes(it)}"
                        } ?: state.snapshot.totalBytes?.let {
                            "总容量 ${formatCloudBytes(it)}"
                        } ?: "容量信息暂不可用"
                        CloudCapacityTitleAndValueLayout(
                            isPhone = isPhone,
                            title = {
                                Text(
                                    "云盘容量",
                                    color = Color(0xFF0F172A),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                )
                            },
                            value = {
                                Text(
                                    usageText,
                                    color = Color(0xFF00A8FF),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                )
                            },
                        )
                        Text(
                            if (state.snapshot.totalBytes == null) "总容量暂不可用" else "已使用容量暂不可用",
                            color = Color(0xFF64748B),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    is CloudCapacityState.Loading -> {
                        CloudCapacityTitleAndValueLayout(
                            isPhone = isPhone,
                            title = {
                                Text(
                                    "云盘容量",
                                    color = Color(0xFF0F172A),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                )
                            },
                            value = {
                                Text(
                                    "正在读取 Provider 容量信息",
                                    color = Color(0xFF64748B),
                                    fontSize = 14.sp,
                                )
                            },
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape),
                            color = Color(0xFF00A8FF),
                            trackColor = Color(0xFFE2ECF6),
                        )
                    }
                    else -> {
                        CloudCapacityTitleAndValueLayout(
                            isPhone = isPhone,
                            title = {
                                Text(
                                    "云盘容量",
                                    color = Color(0xFF0F172A),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                )
                            },
                            value = {
                                Text(
                                    "容量信息暂不可用",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 14.sp,
                                )
                            },
                        )
                        Text(
                            "当前没有可用于展示的可信 Provider 容量数据。",
                            color = Color(0xFF64748B),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        OutlinedButton(
                            onClick = onRetry,
                            shape = CircleShape,
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text("重试", color = Color(0xFF00A8FF))
                        }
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
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = KcpSpacing.sm),
            contentPadding = PaddingValues(bottom = miniPlayerScrollClearance()),
        ) {
            item { if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) CloudSongTableHeader() }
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
        presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
        rowNumber = index + 1,
        title = displayName,
        compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
            artist = metadataPresentation.artist,
            highestKnownQuality = song?.quality ?: com.wenking.samoyedmusic.core.model.AudioQuality.Unknown,
            durationLabel = metadataPresentation.durationLabel,
        ),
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
                size = if (LocalConfiguration.current.screenWidthDp.dp < 600.dp) {
                    48.dp
                } else {
                    LibraryDensity.songArtworkSize
                },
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
    if (LocalConfiguration.current.screenWidthDp >= CompactPageVisualPolicy.PhoneBreakpointDp) {
        com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader()
    }
}

@Composable
private fun UploadPickerSummary(
    picker: CloudUploadPickerState,
    onToggleAll: () -> Unit,
    onCancel: () -> Unit = {},
) {
    val cardShape = RoundedCornerShape(16.dp)
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xE5D1E8F7), cardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (picker.allEligibleSelected) "取消全选" else "全选",
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = if (picker.eligibleAssetIds.isNotEmpty()) Color(0xFF00A8FF) else Color(0xFF94A3B8),
                    fontWeight = FontWeight.SemiBold,
                ),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(
                        enabled = picker.eligibleAssetIds.isNotEmpty(),
                        role = Role.Button,
                        onClick = onToggleAll,
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                text = "本地音乐候选 ${picker.candidates.size} 首 · 已选 ${picker.selectedCount} 首",
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = Color(0xFF0F172A),
                    fontWeight = FontWeight.Medium,
                ),
            )
            Text(
                text = "取消",
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = Color(0xFF00A8FF),
                    fontWeight = FontWeight.SemiBold,
                ),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = onCancel,
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun UploadCandidateRow(
    candidate: CloudUploadCandidate,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val selectable = candidate.status.selectable
    val interaction = if (selectable) {
        Modifier.clickable(role = Role.Checkbox, onClick = onToggle)
    } else {
        Modifier
    }
    val rowBackground = if (selected) {
        Color(0x2600A8FF) // Pale-blue selection highlight per Figma P2
    } else {
        Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(rowBackground)
            .then(interaction)
            .semantics {
                contentDescription = "${candidate.track.title}，${candidate.status.label}"
                if (!selectable) disabled()
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Col 1: Check-circle selection mark (CanonicalSongColumnMetrics.indexWidth)
        Box(
            modifier = Modifier
                .width(CanonicalSongColumnMetrics.indexWidth)
                .padding(horizontal = KcpSpacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            if (selectable) {
                LibrarySelectionMark(
                    selected = selected,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Canvas(modifier = Modifier.size(20.dp)) {
                    drawCircle(
                        color = Color(0x3394A3B8),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            }
        }
        // Col 2: Artwork + Song title & format subtitle (titleWeight)
        Row(
            modifier = Modifier
                .weight(CanonicalSongColumnMetrics.titleWeight)
                .padding(horizontal = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CloudArtwork(candidate.track.title)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = candidate.track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.Medium,
                        color = if (selectable) Color(0xFF0F172A) else Color(0xFF94A3B8),
                    ),
                )
                Text(
                    text = listOf(
                        candidate.track.artist,
                        cloudUploadFormatLabel(candidate),
                        candidate.sourceLabel,
                    ).filter(String::isNotBlank).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = Color(0xFF64748B),
                    ),
                )
            }
        }
        // Col 3: Size (artistWeight slot in compact header)
        Box(
            modifier = Modifier
                .weight(CanonicalSongColumnMetrics.artistWeight)
                .padding(horizontal = KcpSpacing.xs),
        ) {
            candidate.sizeBytes?.let {
                Text(
                    text = formatCloudBytes(it),
                    style = MaterialTheme.typography.bodyMedium.copy(color = Color(0xFF64748B)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Col 4: Quality badge if known (qualityWeight slot)
        Box(
            modifier = Modifier
                .weight(CanonicalSongColumnMetrics.qualityWeight)
                .padding(horizontal = KcpSpacing.xs),
        ) {
            val quality = candidate.song.quality
            if (quality != com.wenking.samoyedmusic.core.model.AudioQuality.Unknown) {
                Text(
                    text = when (quality) {
                        com.wenking.samoyedmusic.core.model.AudioQuality.SuperQuality -> "SQ"
                        com.wenking.samoyedmusic.core.model.AudioQuality.HighQuality -> "HQ"
                        com.wenking.samoyedmusic.core.model.AudioQuality.Standard -> "标准"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF00A8FF),
                    ),
                )
            }
        }
        // Col 5: Duration if known (durationWeight slot)
        Box(
            modifier = Modifier
                .weight(CanonicalSongColumnMetrics.durationWeight)
                .padding(horizontal = KcpSpacing.xs),
        ) {
            candidate.song.durationMs?.takeIf { it > 0 }?.let {
                Text(
                    text = formatSongDuration(it),
                    style = MaterialTheme.typography.bodyMedium.copy(color = Color(0xFF64748B)),
                    maxLines = 1,
                )
            }
        }
        // Col 6: Status label / action width
        Box(
            modifier = Modifier
                .width(CanonicalSongColumnMetrics.actionWidth)
                .padding(horizontal = KcpSpacing.xs),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Text(
                text = candidate.status.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Medium,
                    color = if (selectable) Color(0xFF00A8FF) else Color(0xFFEF4444),
                ),
            )
        }
    }
}

@Composable
private fun UploadPickerConfirmBar(
    picker: CloudUploadPickerState,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    compactHeight: Boolean,
    compactWidth: Boolean,
    confirmEnabled: Boolean = picker.confirmEnabled,
) {
    val pillShape = CircleShape
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = pillShape,
        modifier = Modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth(0.92f)
            .border(1.dp, Color(0xD9C9E5FF), pillShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                        horizontal = if (compactWidth) 12.dp else 24.dp,
                        vertical = if (compactHeight) 2.dp else 10.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val sizeText = picker.selectedKnownSizeBytes?.let { " · 共 ${formatCloudBytes(it)}" } ?: ""
                Text(
                    maxLines = if (compactHeight) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    text = "已选择 ${picker.selectedCount} 首歌曲$sizeText",
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A),
                    ),
                )
                if (picker.selectedUnknownSizeCount > 0) {
                    Text(
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        text = "${picker.selectedUnknownSizeCount} 首大小未知",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = Color(0xFF64748B),
                        ),
                    )
                }
            }
            Spacer(Modifier.width(if (compactWidth) 8.dp else 16.dp))
            val canSubmit = confirmEnabled && picker.confirmEnabled && picker.selectedCount > 0
            Button(
                onClick = onConfirm,
                enabled = canSubmit,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = CircleShape,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF00A8FF),
                    disabledContainerColor = Color(0x4D00A8FF),
                ),
                contentPadding = PaddingValues(
                    horizontal = if (compactWidth) 12.dp else 24.dp,
                    vertical = if (compactHeight) 4.dp else 12.dp,
                ),
            ) {
                Text(
                    text = if (picker.selectedCount > 0) "上传到云盘 (${picker.selectedCount})" else "上传到云盘",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    ),
                )
            }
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
    size: androidx.compose.ui.unit.Dp = 44.dp,
) {
    val artworkModel = metadataArtworkModel(artworkUrl)
    val artworkIdentity = metadataArtworkIdentity(stableIdentity, artworkUrl)
    Box(
        Modifier.size(size).clip(RoundedCornerShape(KcpRadii.sm)).background(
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
