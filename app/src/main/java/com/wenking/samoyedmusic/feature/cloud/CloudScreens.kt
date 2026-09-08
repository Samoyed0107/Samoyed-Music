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
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.components.CanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.account.session.AccountCapabilityGate
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityCell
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
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.playback.PlayerUiState

@Composable
fun PrivateMusicCloudScreen(
    sessionState: AccountSessionState,
    state: Stage1CloudLibraryState,
    localTracks: List<LocalDownloadTrack>,
    playerState: PlayerUiState,
    onLogin: () -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onUpload: () -> Unit,
    onUploadAll: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit = {},
    videoIdForSong: (String) -> String? = { null },
    modifier: Modifier = Modifier,
) {
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        val candidates = cloudUploadCandidates(localTracks, state.uploadedAssetIds)
        if (
            sessionState == AccountSessionState.LoggedIn &&
            state.presentation == CloudContentPresentation.Content &&
            state.uploadedMembership.isNotEmpty()
        ) {
            CloudUploadedContent(
                state = state,
                candidates = candidates,
                playerState = playerState,
                onBack = onBack,
                onSearch = onSearch,
                onUpload = onUpload,
                onUploadAll = onUploadAll,
                onPlayQueue = onPlayQueue,
                onQueueNext = onQueueNext,
                onPlayPause = onPlayPause,
                onSongActionRequest = onSongActionRequest,
                onAddToPlaylist = onAddToPlaylist,
                onVideoClick = onVideoClick,
                videoIdForSong = videoIdForSong,
                modifier = Modifier.fillMaxSize(),
            )
            return@KcpPage
        }
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            CloudHeader(
                title = "私人音乐云盘",
                subtitle = if (sessionState == AccountSessionState.LoggedIn) {
                    "${formatCloudBytes(state.capacity.usedBytes)} / ${formatCloudBytes(state.capacity.totalBytes)} · $cloudCapacityDisclosure"
                } else {
                    "账号音乐能力"
                },
                onBack = onBack,
                onSearch = if (sessionState == AccountSessionState.LoggedIn) onSearch else null,
            )
            state.lastUploadResult?.let { result ->
                CloudUploadResultBanner(result, state::clearUploadResult)
                Spacer(Modifier.height(KcpSpacing.sm))
            }
            Spacer(Modifier.height(KcpSpacing.md))
            if (sessionState == AccountSessionState.LoggedOut) {
                CloudLoggedOutGate(onLogin = onLogin, modifier = Modifier.weight(1f))
                return@Column
            }
            CloudCapacityCard(state.capacity)
            Spacer(Modifier.height(KcpSpacing.sm))
            CloudBackupRelationshipCard(
                candidateCount = candidates.size,
                eligibleCount = candidates.count { it.status.selectable },
                onUploadAll = onUploadAll,
            )
            Spacer(Modifier.height(KcpSpacing.sm))
            when (state.presentation) {
                CloudContentPresentation.Loading -> CloudLoading(Modifier.weight(1f))
                CloudContentPresentation.Empty -> CloudEmpty(onUpload, Modifier.weight(1f))
                CloudContentPresentation.Error -> CloudError(state::showContent, Modifier.weight(1f))
                CloudContentPresentation.Content -> CloudEmpty(onUpload, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun CloudSearchScreen(
    sessionState: AccountSessionState,
    state: Stage1CloudLibraryState,
    localTracks: List<LocalDownloadTrack>,
    playerState: PlayerUiState,
    onLogin: () -> Unit,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var scope by rememberSaveable { mutableStateOf(CloudSearchScope.UploadedCloud) }
    val results = cloudSearchResults(query, scope, state, localTracks)
    val uploadedQueue = results.filter(CloudSearchResult::isUploadedCloudResult).map(CloudSearchResult::song)

    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            CloudHeader("云盘搜索", "独立云盘搜索", onBack, onSearch = null, backContentDescription = "返回云盘")
            Spacer(Modifier.height(KcpSpacing.md))
            if (sessionState == AccountSessionState.LoggedOut) {
                CloudLoggedOutGate(onLogin, Modifier.weight(1f))
                return@Column
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索云盘歌曲") },
            )
            Spacer(Modifier.height(KcpSpacing.sm))
            LibrarySegmentedControl(
                items = CloudSearchScope.entries,
                selectedItem = scope,
                label = CloudSearchScope::label,
                onItemSelected = { scope = it },
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            )
            Spacer(Modifier.height(KcpSpacing.md))
            when {
                query.isBlank() -> CloudCenteredMessage("搜索你的音乐", "可在已上传云盘与本地可备份之间切换。", Modifier.weight(1f))
                results.isEmpty() -> CloudCenteredMessage("未找到匹配歌曲", "请尝试其他关键词。", Modifier.weight(1f))
                scope == CloudSearchScope.UploadedCloud -> CloudUploadedSearchResults(
                    results = results,
                    queue = uploadedQueue,
                    playerState = playerState,
                    onPlayQueue = onPlayQueue,
                    onPlayPause = onPlayPause,
                    onSongActionRequest = onSongActionRequest,
                    modifier = Modifier.weight(1f),
                )
                else -> CloudCandidateSearchResults(results, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun CloudUploadPickerScreen(
    sessionState: AccountSessionState,
    state: Stage1CloudLibraryState,
    onLogin: () -> Unit,
    onCancel: () -> Unit,
    onConfirmed: (CloudUploadResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val picker = state.pickerState
    BackHandler {
        state.cancelUploadPicker()
        onCancel()
    }
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            CloudHeader("选择歌曲上传", cloudDemoDisclosure, onBack = {
                state.cancelUploadPicker()
                onCancel()
            }, onSearch = null, backContentDescription = "返回云盘")
            Spacer(Modifier.height(KcpSpacing.md))
            if (sessionState == AccountSessionState.LoggedOut) {
                CloudLoggedOutGate(onLogin, Modifier.weight(1f))
                return@Column
            }
            if (picker == null) {
                CloudCenteredMessage("暂无待选内容", "请从云盘页重新打开上传选择器。", Modifier.weight(1f))
                return@Column
            }
            UploadPickerSummary(picker, state::toggleSelectAllEligible)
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
                            onToggle = { state.toggleUploadCandidate(candidate.sourceAssetId) },
                        )
                    }
                }
            }
            UploadPickerConfirmBar(
                picker = picker,
                onCancel = {
                    state.cancelUploadPicker()
                    onCancel()
                },
                onConfirm = { onConfirmed(state.confirmUpload()) },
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
private fun CloudCapacityCard(capacity: CloudCapacityProjection) {
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), Modifier.fillMaxWidth()) {
        Column(Modifier.padding(KcpSpacing.lg), verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(KcpTheme.colors.accentSoft), contentAlignment = Alignment.Center) {
                    Text("☁", color = KcpTheme.colors.accent, style = MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.width(KcpSpacing.md))
                Text("已使用 ", color = KcpTheme.colors.textSecondary)
                Text(formatCloudBytes(capacity.usedBytes), color = KcpTheme.colors.accent, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("共 ${formatCloudBytes(capacity.totalBytes)}", color = KcpTheme.colors.textSecondary)
            }
            LinearProgressIndicator(
                progress = { capacity.usedFraction },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(KcpRadii.pill)),
                color = KcpTheme.colors.accent,
                trackColor = KcpTheme.colors.divider,
            )
            Text(
                if (capacity.containsUnknownSizeMembership) "演示数据 · 已知大小文件计入用量，未知大小不虚构字节数" else cloudCapacityDisclosure,
                style = MaterialTheme.typography.labelMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun CloudBackupRelationshipCard(candidateCount: Int, eligibleCount: Int, onUploadAll: () -> Unit) {
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(KcpSpacing.lg), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("本地可备份", style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                Text("本地候选 $candidateCount 首 · 当前可上传 $eligibleCount 首", color = KcpTheme.colors.textSecondary)
            }
            OutlinedButton(onClick = onUploadAll, enabled = eligibleCount > 0) { Text("全部上传") }
        }
    }
}

@Composable
private fun CloudUploadedContent(
    state: Stage1CloudLibraryState,
    candidates: List<CloudUploadCandidate>,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onUpload: () -> Unit,
    onUploadAll: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    videoIdForSong: (String) -> String?,
    modifier: Modifier,
) {
    val membership = state.uploadedMembership
    val queue = membership.map(CloudSongMembership::song)
    val membershipIds = membership.map(CloudSongMembership::sourceAssetId)
    var selection by remember { mutableStateOf(CollectionSelectionState<String>()) }
    LaunchedEffect(membershipIds) {
        selection = selection.reconcile(membershipIds)
    }
    if (selection.isActive) BackHandler { selection = selection.exit() }
    val selectedSongs = membership
        .filter { it.sourceAssetId in selection.selectedIds }
        .map(CloudSongMembership::song)
    Column(modifier.padding(vertical = KcpSpacing.xs)) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            item("cloud-header") {
                CloudHeader(
                    title = "私人音乐云盘",
                    subtitle = "${formatCloudBytes(state.capacity.usedBytes)} / ${formatCloudBytes(state.capacity.totalBytes)} · $cloudCapacityDisclosure",
                    onBack = onBack,
                    onSearch = onSearch,
                )
                Spacer(Modifier.height(KcpSpacing.md))
            }
            state.lastUploadResult?.let { result ->
                item("upload-result") {
                    CloudUploadResultBanner(result, state::clearUploadResult)
                    Spacer(Modifier.height(KcpSpacing.sm))
                }
            }
            item("cloud-capacity") {
                CloudCapacityCard(state.capacity)
                Spacer(Modifier.height(KcpSpacing.sm))
                CloudBackupRelationshipCard(
                    candidateCount = candidates.size,
                    eligibleCount = candidates.count { it.status.selectable },
                    onUploadAll = onUploadAll,
                )
                Spacer(Modifier.height(KcpSpacing.sm))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("已上传云盘", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(cloudDemoDisclosure, style = MaterialTheme.typography.labelLarge, color = KcpTheme.colors.accent)
                }
            }
            stickyHeader("cloud-toolbar") {
                Column(Modifier.background(KcpTheme.colors.background)) {
                    if (selection.isActive) {
                        LibrarySelectionHeader(
                            selectedCount = selection.selectedCount,
                            allSelected = selection.isAllSelected(membershipIds),
                            onToggleAll = {
                                selection = if (selection.isAllSelected(membershipIds)) selection.deselectAll()
                                else selection.selectAll(membershipIds)
                            },
                            onDone = { selection = selection.exit() },
                        )
                    } else {
                        LibraryListToolbar(
                            songCount = membership.size,
                            onPlayAll = { onPlayQueue(queue, 0) },
                            actions = listOf(
                                LibraryToolbarAction("上传", LibraryIconGraphic.Download, onUpload),
                                LibraryToolbarAction("多选", LibraryIconGraphic.Manage, onClick = { selection = selection.enter() }),
                            ),
                            playAllContentDescription = "播放全部云盘歌曲",
                        )
                    }
                    CanonicalCollectionSongTableHeader()
                }
            }
                itemsIndexed(membership, key = { _, item -> item.sourceAssetId }) { index, item ->
                    val song = item.song
                    LibrarySongRow(
                        rowNumber = index + 1,
                        title = song.title,
                        isCurrentSong = playerState.currentSong?.id == song.id,
                        isPlaying = playerState.currentSong?.id == song.id && playerState.isPlaying,
                        onRowPlayback = {
                            dispatchCollectionSongRowPlayback(queue, index, playerState, onPlayQueue, onPlayPause)
                        },
                        onOverflow = { onSongActionRequest(cloudSongActionRequest(song, it)) },
                        selection = selection.takeIf { it.isActive }?.let {
                            LibrarySongRowSelection(
                                selected = item.sourceAssetId in it.selectedIds,
                                onToggle = { selection = selection.toggle(item.sourceAssetId) },
                            )
                        },
                        artwork = { CloudArtwork(song.title) },
                        onMv = videoIdForSong(song.id)?.let { videoId -> ({ onVideoClick(videoId) }) },
                        metadata = {
                            LibraryMetadataCell(song.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                            LibraryQualityCell(song.quality, Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
                            LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
                        },
                    )
                }
        }
        if (selection.isActive) {
            LibrarySelectionActionBar(
                policy = CollectionSelectionPolicies.cloud,
                selectedCount = selection.selectedCount,
                onAction = { action ->
                    when (action) {
                        CollectionSelectionActionId.PlayNext -> onQueueNext(selectedSongs)
                        CollectionSelectionActionId.AddTo -> PlaylistAddRequest.of(selectedSongs)?.let(onAddToPlaylist)
                        else -> Unit
                    }
                    selection = selection.exit()
                },
            )
        }
    }
}

@Composable
private fun CloudUploadedSearchResults(
    results: List<CloudSearchResult>,
    queue: List<Song>,
    playerState: PlayerUiState,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    modifier: Modifier,
) {
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = KcpSpacing.sm)) {
            item { CloudSongTableHeader() }
            itemsIndexed(results, key = { _, result -> result.sourceAssetId }) { index, result ->
                val song = result.song
                LibrarySongRow(
                    rowNumber = index + 1,
                    title = song.title,
                    isCurrentSong = playerState.currentSong?.id == song.id,
                    isPlaying = playerState.isPlaying,
                    onRowPlayback = { dispatchCollectionSongRowPlayback(queue, index, playerState, onPlayQueue, onPlayPause) },
                    onOverflow = { onSongActionRequest(cloudSongActionRequest(song, it)) },
                    artwork = { CloudArtwork(song.title) },
                    metadata = {
                        LibraryMetadataCell(song.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                        LibraryQualityCell(song.quality, Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
                        LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
                    },
                )
            }
        }
    }
}

@Composable
private fun CloudSongTableHeader() {
    CanonicalCollectionSongTableHeader()
}

@Composable
private fun CloudUploadResultBanner(result: CloudUploadResult, onDismiss: () -> Unit) {
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.lg), Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "演示模式 · 本次新增 ${result.uploadedCount} 首 · 云盘当前共 ${result.totalMembershipCount} 首",
                modifier = Modifier.weight(1f),
                color = KcpTheme.colors.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onDismiss) { Text("知道了") }
        }
    }
}

@Composable
private fun CloudCandidateSearchResults(results: List<CloudSearchResult>, modifier: Modifier) {
    KcpGlassSurface(GlassLevel.Level1, RoundedCornerShape(KcpRadii.xl), modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = KcpSpacing.md)) {
            items(results, key = CloudSearchResult::sourceAssetId) { result ->
                Row(
                    Modifier.fillMaxWidth().height(68.dp).padding(horizontal = KcpSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
                ) {
                    CloudArtwork(result.song.title)
                    Column(Modifier.weight(1f)) {
                        Text(result.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Medium)
                        Text(result.song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = KcpTheme.colors.textSecondary)
                    }
                    Text(result.candidateStatus?.label.orEmpty(), color = if (result.candidateStatus?.selectable == true) KcpTheme.colors.accent else KcpTheme.colors.textSecondary)
                }
                HorizontalDivider(color = KcpTheme.colors.divider.copy(alpha = .45f))
            }
        }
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
private fun UploadPickerConfirmBar(picker: CloudUploadPickerState, onCancel: () -> Unit, onConfirm: () -> Unit) {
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
            Text("确认后只更新云盘演示数据，不代表真实服务器上传", color = KcpTheme.colors.textSecondary, style = MaterialTheme.typography.labelMedium)
        }
        OutlinedButton(onClick = onCancel) { Text("取消") }
        Button(onClick = onConfirm, enabled = picker.confirmEnabled) { Text("确认上传") }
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
            Text("正在加载云盘演示数据…", color = KcpTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun CloudEmpty(onUpload: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        LibraryEmptyState("云盘暂无歌曲", "可从本地音乐候选中选择歌曲上传。")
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
