package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongTruthForSongs
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest

enum class ArtistDetailTab(val label: String) { Songs("歌曲"), Albums("专辑"), Videos("视频"), Details("详情") }

internal const val ArtistIntroductionCollapsedMaxLines = 3

data class ArtistIntroductionState(
    val isExpanded: Boolean = false,
) {
    val actionLabel: String
        get() = if (isExpanded) "收起" else "展开"

    fun toggle(hasIntroduction: Boolean): ArtistIntroductionState =
        if (hasIntroduction) copy(isExpanded = !isExpanded) else this
}

@Composable
fun ArtistDetailScreen(
    detail: ArtistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAlbumClick: (String) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    isFavorite: Boolean,
    onFavoriteToggle: (() -> Unit)?,
    favoriteStatusLabel: String? = null,
    modifier: Modifier = Modifier,
    songTotal: Int = detail.songs.size,
    songsHasMore: Boolean = false,
    songsLoadingMore: Boolean = false,
    songLoadMoreError: RemoteDataError? = null,
    albumTotal: Int = detail.albums.size,
    albumsHasMore: Boolean = false,
    albumsLoadingMore: Boolean = false,
    albumLoadMoreError: RemoteDataError? = null,
    playAllStatus: ArtistPlayAllStatus = ArtistPlayAllStatus.Idle,
    useNeutralDetailsArtworkFallback: Boolean = false,
    onPlayAllRequest: (() -> Unit)? = null,
    onLoadMoreSongs: (() -> Unit)? = null,
    onLoadMoreAlbums: (() -> Unit)? = null,
) {
    var tab by rememberSaveable(detail.id) { mutableStateOf(ArtistDetailTab.Songs) }
    var introductionExpanded by rememberSaveable(detail.id) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val providerTruthState = rememberProviderSongTruthForSongs(detail.songs)
    KcpPage(modifier, KcpContentLane.Library) {
        DetailAtmosphere(Modifier.matchParentSize())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = KcpSpacing.xs)) {
            item("artist-header") {
                BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 184.dp)) {
                    val compact = maxWidth < 900.dp
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
                        Spacer(Modifier.width(if (compact) KcpSpacing.sm else KcpSpacing.xl))
                        EntityArtwork(
                            detail.artworkIdentity ?: detail.id,
                            detail.name,
                            if (compact) 132.dp else 168.dp,
                            circle = true,
                            artworkUrl = detail.artworkUrl,
                        )
                        Spacer(Modifier.width(if (compact) KcpSpacing.md else KcpSpacing.xl))
                        Column(Modifier.weight(1f).heightIn(min = 168.dp), verticalArrangement = Arrangement.Center) {
                            Text(detail.name, style = MaterialTheme.typography.displaySmall, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                            (detail.followerLabel ?: detail.followerCount?.let { "$it 粉丝" })?.let {
                                Text(it, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textSecondary)
                            }
                            detail.descriptor?.takeIf(String::isNotBlank)?.let {
                                Text(it, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
                            }
                        }
                        DetailAction(
                            favoriteStatusLabel ?: if (isFavorite) "已收藏" else "收藏",
                            LibraryIconGraphic.EmptyCollection,
                            onFavoriteToggle,
                            emphasized = isFavorite,
                        )
                        LibraryCircleAction(LibraryIconGraphic.More, "歌手更多操作", { notice = "暂无更多可用操作" }, glass = false)
                    }
                }
                DetailNotice(notice)
            }
            stickyHeader("artist-tabs") {
                Column(Modifier.fillMaxWidth().background(KcpTheme.colors.background)) {
                    LibraryCategoryTabs(ArtistDetailTab.entries, tab, ArtistDetailTab::label, { tab = it }, Modifier.fillMaxWidth())
                    if (tab == ArtistDetailTab.Songs) {
                        val playAllPreparing = playAllStatus is ArtistPlayAllStatus.Preparing
                        val playAllFailed = playAllStatus is ArtistPlayAllStatus.Error
                        LibraryListToolbar(
                            songCount = songTotal,
                            onPlayAll = {
                                if (onPlayAllRequest != null) onPlayAllRequest()
                                else if (detail.songs.isNotEmpty()) onPlayQueue(detail.songs, 0)
                            },
                            actions = emptyList(),
                            playAllContentDescription = if (playAllPreparing) "正在准备完整歌曲列表" else "播放全部歌曲",
                            playAllEnabled = songTotal > 0 && !playAllPreparing && !songsLoadingMore,
                            playAllLabel = when {
                                playAllPreparing -> "准备中"
                                playAllFailed -> "重试播放全部"
                                else -> "播放全部"
                            },
                        )
                        when (playAllStatus) {
                            ArtistPlayAllStatus.Idle -> Unit
                            ArtistPlayAllStatus.Preparing -> Text(
                                "正在准备完整歌曲列表，完成后开始播放。",
                                color = KcpTheme.colors.textSecondary,
                                style = MaterialTheme.typography.labelLarge,
                            )
                            is ArtistPlayAllStatus.Error -> Text(
                                "完整歌曲列表加载失败，未开始播放。",
                                color = KcpTheme.colors.textSecondary,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        DetailSongTableHeader()
                    }
                }
            }
            when (tab) {
                ArtistDetailTab.Songs -> {
                    if (providerTruthState.loading) {
                        item("artist-provider-metadata-loading") {
                            Text(
                                "正在加载歌曲详情…",
                                modifier = Modifier.fillMaxWidth().padding(KcpSpacing.md),
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    } else {
                    itemsIndexed(detail.songs, key = { index, song -> "${song.id}#$index" }) { index, song ->
                        val current = playerState.currentSong?.id == song.id
                        val providerTruth = providerTruthState.rows[song.id]
                        val truthfulSong = song.copy(
                            quality = providerTruth?.highestKnownQuality ?: song.quality,
                            playbackAccess = providerTruth?.playbackAccess ?: song.playbackAccess,
                        )
                        val presentation = songMetadataPresentation(
                            truthfulSong,
                            MetadataQualityEvidence.CatalogWithoutDefaultStandard,
                        )
                        LibrarySongRow(
                            index + 1, presentation.title, current, current && playerState.isPlaying,
                            { dispatchCollectionSongRowPlayback(detail.songs, index, playerState, onPlayQueue, onPlayPause) },
                            { anchor ->
                                onSongActionRequest(
                                    remoteSongActionRequest(
                                        song = song,
                                        context = SongActionContext.RemoteCatalog,
                                        anchor = anchor,
                                    ),
                                )
                            },
                            { EntityArtwork(song.id, presentation.title, LibraryDensity.songArtworkSize) },
                            onMv = providerTruth?.mvTarget
                                ?.takeIf { it.video != null && onRemoteVideoClick != null }
                                ?.let { target -> { onRemoteVideoClick?.invoke(target) } },
                            compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                                artist = presentation.artist,
                                highestKnownQuality = presentation.highestKnownQuality,
                                vipLabel = presentation.vipLabel,
                                durationLabel = presentation.durationLabel,
                            ),
                            metadata = {
                                LibraryMetadataCell(presentation.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                                LibraryQualityVipCell(
                                    quality = presentation.highestKnownQuality,
                                    vipLabel = presentation.vipLabel,
                                    modifier = Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                    showStandard = false,
                                )
                                LibraryMetadataCell(
                                    presentation.durationLabel,
                                    Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                                )
                            },
                        )
                    }
                    }
                    if (songsHasMore || songLoadMoreError != null) {
                        item("artist-songs-pagination") {
                            ArtistPaginationFooter(
                                loading = songsLoadingMore,
                                error = songLoadMoreError,
                                onLoadMore = onLoadMoreSongs,
                                noun = "歌曲",
                            )
                        }
                    }
                }
                ArtistDetailTab.Albums -> {
                    itemsIndexed(detail.albums, key = { _, album -> album.id }) { _, album ->
                        Row(Modifier.fillMaxWidth().height(76.dp).clickable { onAlbumClick(album.id) }, verticalAlignment = Alignment.CenterVertically) {
                            EntityArtwork(album.id, album.title, 56.dp, artworkUrl = album.artworkUrl)
                            Spacer(Modifier.width(KcpSpacing.md))
                            Column {
                                Text(album.title, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                                album.year?.takeIf(String::isNotBlank)?.let { Text(it, color = KcpTheme.colors.textSecondary) }
                            }
                        }
                    }
                    if (albumsHasMore || albumLoadMoreError != null) {
                        item("artist-albums-pagination") {
                            ArtistPaginationFooter(
                                loading = albumsLoadingMore,
                                error = albumLoadMoreError,
                                onLoadMore = onLoadMoreAlbums,
                                noun = "专辑",
                            )
                        }
                    }
                }
                ArtistDetailTab.Videos -> {
                    if (detail.videosDeferred) {
                        item("artist-videos-deferred") {
                            Text(
                                "歌手视频当前暂不可用。",
                                modifier = Modifier.padding(vertical = KcpSpacing.xl),
                                style = MaterialTheme.typography.bodyLarge,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    } else {
                        itemsIndexed(detail.videos, key = { _, video -> video.id }) { _, video ->
                            Row(Modifier.fillMaxWidth().height(92.dp).clickable { onVideoClick(video.id) }, verticalAlignment = Alignment.CenterVertically) {
                                EntityArtwork(video.id, video.title, 72.dp)
                                Spacer(Modifier.width(KcpSpacing.md)); Column { Text(video.title, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold); Text("MV · ${video.album}", color = KcpTheme.colors.textSecondary) }
                            }
                        }
                    }
                }
                ArtistDetailTab.Details -> item("artist-introduction") {
                    ArtistDetailsTabContent(
                        detail = detail,
                        state = ArtistIntroductionState(introductionExpanded),
                        neutralArtworkFallback = useNeutralDetailsArtworkFallback,
                        onToggle = {
                            introductionExpanded = ArtistIntroductionState(introductionExpanded)
                                .toggle(!detail.introduction.isNullOrBlank())
                                .isExpanded
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistDetailsTabContent(
    detail: ArtistDetail,
    state: ArtistIntroductionState,
    neutralArtworkFallback: Boolean,
    onToggle: () -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(vertical = KcpSpacing.xl),
    ) {
        val twoColumn = maxWidth >= 720.dp
        val stackedArtworkSize = minOf(maxWidth, 360.dp)
        val artwork: @Composable (Dp) -> Unit = { size ->
            EntityArtwork(
                identity = detail.artworkIdentity ?: detail.id,
                label = detail.name,
                size = size,
                artworkUrl = detail.artworkUrl,
                neutralFallback = neutralArtworkFallback,
            )
        }
        val introduction: @Composable (Modifier) -> Unit = { contentModifier ->
            ArtistIntroductionContent(
                introduction = detail.introduction,
                disclosure = detail.introductionDisclosure,
                state = state,
                onToggle = onToggle,
                modifier = contentModifier,
            )
        }

        if (twoColumn) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xl),
                verticalAlignment = Alignment.Top,
            ) {
                BoxWithConstraints(Modifier.weight(0.38f)) {
                    artwork(maxWidth)
                }
                introduction(Modifier.weight(0.62f))
            }
        } else {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
            ) {
                artwork(stackedArtworkSize)
                introduction(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ArtistPaginationFooter(
    loading: Boolean,
    error: RemoteDataError?,
    onLoadMore: (() -> Unit)?,
    noun: String,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = KcpSpacing.md),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error != null) {
            Text("更多${noun}加载失败。", color = KcpTheme.colors.textSecondary)
            Spacer(Modifier.width(KcpSpacing.sm))
        }
        TextButton(onClick = { onLoadMore?.invoke() }, enabled = !loading && onLoadMore != null) {
            Text(if (loading) "加载中…" else if (error != null) "重试" else "加载更多${noun}")
        }
    }
}

@Composable
private fun ArtistIntroductionContent(
    introduction: String?,
    disclosure: String?,
    state: ArtistIntroductionState,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val availableIntroduction = introduction?.takeIf(String::isNotBlank)
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "歌手介绍",
                style = MaterialTheme.typography.titleLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            disclosure?.takeIf(String::isNotBlank)?.let { label ->
                Spacer(Modifier.width(KcpSpacing.sm))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.textSecondary.copy(alpha = .68f),
                )
            }
        }
        Text(
            text = availableIntroduction ?: "暂无歌手介绍",
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
            maxLines = if (state.isExpanded) Int.MAX_VALUE else ArtistIntroductionCollapsedMaxLines,
            overflow = if (state.isExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
        if (availableIntroduction != null) {
            TextButton(onClick = onToggle) {
                Text(state.actionLabel)
            }
        }
    }
}
