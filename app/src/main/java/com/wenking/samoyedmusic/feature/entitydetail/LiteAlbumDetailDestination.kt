package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadBatchResult
import kotlinx.coroutines.launch

@Composable
internal fun LiteAlbumDetailDestination(
    albumId: LiteAlbumId,
    onBack: () -> Unit,
    playerState: PlayerUiState,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onDownloadsAdmitted: suspend (Collection<LiteAlbumDownloadCandidate>) -> LiteAlbumDownloadBatchResult,
    modifier: Modifier = Modifier,
    stateOwner: LiteAlbumStateOwner = viewModel(),
) {
    LaunchedEffect(albumId) {
        stateOwner.ensureAlbum(albumId)
    }

    when (val state = stateOwner.state) {
        LiteAlbumState.Idle,
        is LiteAlbumState.Loading -> LiteAlbumStatus("正在加载专辑…", onBack, modifier)

        is LiteAlbumState.Content -> LiteAlbumReadOnlyPresentation(
            detail = state.detail,
            members = state.members,
            songListAvailable = true,
            onBack = onBack,
            modifier = modifier,
            playerState = playerState,
            onPlayQueueEntries = onPlayQueueEntries,
            onPlayPause = onPlayPause,
            onDownloadsAdmitted = onDownloadsAdmitted,
        )

        is LiteAlbumState.DetailOnly -> LiteAlbumReadOnlyPresentation(
            detail = state.detail,
            members = emptyList(),
            songListAvailable = false,
            onBack = onBack,
            modifier = modifier,
            playerState = playerState,
            onPlayQueueEntries = onPlayQueueEntries,
            onPlayPause = onPlayPause,
            onDownloadsAdmitted = onDownloadsAdmitted,
        )

        is LiteAlbumState.Unavailable -> LiteAlbumStatus(
            message = "当前 Lite 专辑资料暂不可用。",
            onBack = onBack,
            modifier = modifier,
            actionLabel = "重试",
            onAction = { stateOwner.retry(albumId) },
        )

        is LiteAlbumState.Error -> LiteAlbumStatus(
            message = "Lite 专辑资料加载失败。",
            onBack = onBack,
            modifier = modifier,
            actionLabel = "重试",
            onAction = { stateOwner.retry(albumId) },
        )
    }
}

@Composable
private fun LiteAlbumReadOnlyPresentation(
    detail: LiteAlbumDetail,
    members: List<LiteAlbumSongMember>,
    songListAvailable: Boolean,
    onBack: () -> Unit,
    modifier: Modifier,
    playerState: PlayerUiState,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onDownloadsAdmitted: suspend (Collection<LiteAlbumDownloadCandidate>) -> LiteAlbumDownloadBatchResult,
) {
    val queue = remember(detail, members) { liteAlbumPlaybackQueue(detail, members) }
    val playAt: (Int) -> Unit = { index ->
        if (index in queue.indices) {
            if (playerState.currentOccurrence?.sourceContext == queue[index].sourceContext) onPlayPause()
            else onPlayQueueEntries(queue, index)
        }
    }
    var notice by remember(detail.albumId) { mutableStateOf<String?>(null) }
    val downloadCandidates = remember(detail, members) { members.mapNotNull { liteAlbumDownloadCandidate(detail, it) } }
    var downloadSelection by remember(detail.albumId) { mutableStateOf<List<LiteAlbumDownloadCandidate>?>(null) }
    val scope = rememberCoroutineScope()
    downloadSelection?.let { selected ->
        LiteAlbumDownloadConfirmation(selected, onConfirm = { confirmed ->
            downloadSelection = null
            scope.launch {
                val result = onDownloadsAdmitted(confirmed)
                notice = "已加入下载 ${result.managed.newlyAdmittedCount} 首；已有 ${result.managed.alreadyDownloadedCount + result.managed.alreadyManagedCount} 首" +
                    "；需 VIP ${result.vipRequiredCount} 首；需登录 ${result.authRequiredCount} 首" +
                    "；不可用 ${result.unavailableCount} 首；失败 ${result.managed.admissionFailedCount} 首" +
                    "；未就绪 ${result.managed.notReadyCount} 首"
            }
        }, onDismiss = { downloadSelection = null })
    }
    val title = detail.name?.takeIf(String::isNotBlank) ?: "专辑"
    val artist = buildList {
        detail.authorName?.takeIf(String::isNotBlank)?.let(::add)
        detail.authors.orEmpty().mapNotNull { it.name?.takeIf(String::isNotBlank) }.forEach(::add)
    }.distinct().joinToString(" / ")
    val metadata = buildList {
        detail.publishDate?.takeIf(String::isNotBlank)?.let(::add)
        if (songListAvailable) add("${members.size}首歌")
        detail.language?.takeIf(String::isNotBlank)?.let(::add)
        detail.type?.takeIf(String::isNotBlank)?.let(::add)
    }.joinToString("  |  ")
    val artworkUrl = com.wenking.samoyedmusic.feature.entitydetail.remote.normalizeKugouArtistArtwork(
        detail.sizableCover,
    ) ?: com.wenking.samoyedmusic.feature.entitydetail.remote.normalizeKugouArtistArtwork(detail.cover)

    SharedAlbumPresentation(
        modifier = modifier,
        identity = "lite-album-" + detail.albumId.value,
        title = title,
        artist = artist,
        metadata = metadata,
        artworkUrl = artworkUrl,
        onBack = onBack,
        headerActions = liteAlbumHeaderActions(onShare = { notice = "分享面板准备就绪" }, onPlayAll = if (queue.isNotEmpty()) ({ playAt(0) }) else null,
            onDownload = if (downloadCandidates.isNotEmpty()) ({ downloadSelection = downloadCandidates }) else null),
        headerNotice = notice,
        songCount = members.size,
        songListAvailable = songListAvailable,
        songListUnavailableNotice = "专辑资料已验证；歌曲列表当前不可用。",
        playAllEnabled = queue.isNotEmpty(),
        onPlayAll = { playAt(0) },
        rows = {
                    itemsIndexed(
                        items = members,
                        key = { _, member -> "${member.nativeAudioId}:${member.nativeAlbumAudioId}" },
                    ) { index, member ->
                        com.wenking.samoyedmusic.feature.library.components.LibrarySongRow(
                            rowNumber = index + 1,
                            title = member.title,
                            isCurrentSong = playerState.currentOccurrence?.sourceContext == queue.getOrNull(index)?.sourceContext,
                            isPlaying = playerState.isPlaying && playerState.currentOccurrence?.sourceContext == queue.getOrNull(index)?.sourceContext,
                            onRowPlayback = { playAt(index) },
                            onOverflow = liteAlbumDownloadCandidate(detail, member)?.let { candidate ->
                                { downloadSelection = listOf(candidate) }
                            },
                            playbackEnabled = index in queue.indices,
                            dimTitleWhenPlaybackUnavailable = false,
                            artwork = {
                                EntityArtwork(
                                    identity = "lite-audio-${member.nativeAudioId}",
                                    label = member.title,
                                    size = LibraryDensity.songArtworkSize,
                                )
                            },
                            metadata = {
                                LibraryMetadataCell(
                                    member.artist.orEmpty(),
                                    Modifier.weight(com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics.artistWeight),
                                )
                                Spacer(Modifier.weight(com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics.qualityWeight))
                                LibraryMetadataCell(
                                    formatLibraryDuration(member.durationMs),
                                    Modifier.weight(com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics.durationWeight),
                                )
                            },
                        )
                    }
        },
    )
}

internal fun liteAlbumHeaderActions(onPlayAll: (() -> Unit)? = null, onDownload: (() -> Unit)? = null, onShare: () -> Unit): List<SharedAlbumAction> =
    listOf(
        SharedAlbumAction("播放全部", LibraryIconGraphic.Play, onClick = onPlayAll, emphasized = true),
        SharedAlbumAction("下载", LibraryIconGraphic.Download, onClick = onDownload),
        SharedAlbumAction("分享", LibraryIconGraphic.Share, onClick = onShare),
        SharedAlbumAction("收藏", LibraryIconGraphic.EmptyCollection, onClick = null),
    )

@Composable
private fun LiteAlbumStatus(
    message: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    KcpPage(modifier) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(message, color = KcpTheme.colors.textSecondary)
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
            TextButton(onClick = onBack) { Text("返回") }
        }
    }
}
