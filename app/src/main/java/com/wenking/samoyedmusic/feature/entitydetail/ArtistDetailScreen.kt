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
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.components.*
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
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable(detail.id) { mutableStateOf(ArtistDetailTab.Songs) }
    var introductionExpanded by rememberSaveable(detail.id) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    KcpPage(modifier, KcpContentLane.Library) {
        DetailAtmosphere(Modifier.matchParentSize())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = KcpSpacing.xs)) {
            item("artist-header") {
                BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 184.dp)) {
                    val compact = maxWidth < 900.dp
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
                        Spacer(Modifier.width(if (compact) KcpSpacing.sm else KcpSpacing.xl))
                        EntityArtwork(detail.artworkIdentity ?: detail.id, detail.name, if (compact) 132.dp else 168.dp, circle = true)
                        Spacer(Modifier.width(if (compact) KcpSpacing.md else KcpSpacing.xl))
                        Column(Modifier.weight(1f).heightIn(min = 168.dp), verticalArrangement = Arrangement.Center) {
                            Text(detail.name, style = MaterialTheme.typography.displaySmall, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                            detail.followerLabel?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textSecondary) }
                            Text(detail.descriptor, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
                        }
                        DetailAction(
                            if (isFavorite) "已收藏" else "收藏",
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
                        LibraryListToolbar(detail.songs.size, { onPlayQueue(detail.songs, 0) }, emptyList())
                        DetailSongTableHeader()
                    }
                }
            }
            when (tab) {
                ArtistDetailTab.Songs -> {
                    itemsIndexed(detail.songs, key = { _, song -> song.id }) { index, song ->
                        val current = playerState.currentSong?.id == song.id
                        LibrarySongRow(
                            index + 1, song.title, current, current && playerState.isPlaying,
                            { dispatchCollectionSongRowPlayback(detail.songs, index, playerState, onPlayQueue, onPlayPause) },
                            { anchor ->
                                onSongActionRequest(
                                    remoteSongActionRequest(
                                        song = song,
                                        context = SongActionContext.RemoteCatalog,
                                        anchor = anchor,
                                        canDownload = true,
                                    ),
                                )
                            },
                            { EntityArtwork(song.id, song.title, LibraryDensity.songArtworkSize) },
                            onMv = FakeEntityDetailCatalog.videoForSong(song.id)?.let { video -> ({ onVideoClick(video.id) }) },
                            metadata = {
                                LibraryMetadataCell(song.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                                LibraryQualityCell(song.quality, Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
                                LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
                            },
                        )
                    }
                }
                ArtistDetailTab.Albums -> itemsIndexed(detail.albums, key = { _, album -> album.id }) { _, album ->
                    Row(Modifier.fillMaxWidth().height(76.dp).clickable { onAlbumClick(album.id) }, verticalAlignment = Alignment.CenterVertically) {
                        EntityArtwork(album.id, album.title, 56.dp)
                        Spacer(Modifier.width(KcpSpacing.md))
                        Column { Text(album.title, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold); Text(album.year, color = KcpTheme.colors.textSecondary) }
                    }
                }
                ArtistDetailTab.Videos -> itemsIndexed(detail.videos, key = { _, video -> video.id }) { _, video ->
                    Row(Modifier.fillMaxWidth().height(92.dp).clickable { onVideoClick(video.id) }, verticalAlignment = Alignment.CenterVertically) {
                        EntityArtwork(video.id, video.title, 72.dp)
                        Spacer(Modifier.width(KcpSpacing.md)); Column { Text(video.title, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold); Text("MV · ${video.album}", color = KcpTheme.colors.textSecondary) }
                    }
                }
                ArtistDetailTab.Details -> item("artist-introduction") {
                    ArtistIntroductionContent(
                        introduction = detail.introduction,
                        disclosure = detail.introductionDisclosure,
                        state = ArtistIntroductionState(introductionExpanded),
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
private fun ArtistIntroductionContent(
    introduction: String?,
    disclosure: String?,
    state: ArtistIntroductionState,
    onToggle: () -> Unit,
) {
    val availableIntroduction = introduction?.takeIf(String::isNotBlank)
    Column(
        Modifier
            .padding(vertical = KcpSpacing.xl)
            .widthIn(max = 760.dp),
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
