package com.kugouconcept.pad.feature.entitydetail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.*
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.*
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun AlbumDetailScreen(
    detail: AlbumDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var favorite by rememberSaveable(detail.id) { mutableStateOf(true) }
    var notice by remember { mutableStateOf<String?>(null) }
    KcpPage(modifier, KcpContentLane.Library) {
        DetailAtmosphere(Modifier.matchParentSize())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = KcpSpacing.xs)) {
            item("album-header") {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val compact = maxWidth < 980.dp
                    Row(Modifier.fillMaxWidth().heightIn(min = 210.dp), verticalAlignment = Alignment.CenterVertically) {
                        LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
                        Spacer(Modifier.width(if (compact) KcpSpacing.sm else KcpSpacing.xl))
                        EntityArtwork(detail.id, detail.title, if (compact) 148.dp else 184.dp)
                        Spacer(Modifier.width(if (compact) KcpSpacing.md else KcpSpacing.xxl))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
                            Text(detail.title, style = MaterialTheme.typography.displaySmall, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                            Text("${detail.artist}  ›", style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Medium)
                            Text("${detail.year}  |  ${detail.songs.size}首歌  |  ${detail.genre}", style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
                                DetailAction("播放全部", LibraryIconGraphic.Play, { onPlayQueue(detail.songs, 0) }, true)
                                DetailAction("下载", LibraryIconGraphic.Download, { notice = "已选择整张专辑下载（Stage 1 Fake）" })
                                DetailAction("分享", LibraryIconGraphic.Share, { notice = "分享面板准备就绪（Stage 1 Fake）" })
                                DetailAction(if (favorite) "已收藏" else "收藏", LibraryIconGraphic.EmptyCollection, { favorite = !favorite })
                            }
                            DetailNotice(notice)
                        }
                        LibraryCircleAction(LibraryIconGraphic.More, "专辑更多操作", { notice = "专辑更多操作为 Stage 1 Fake 状态" }, glass = false)
                    }
                }
            }
            item("album-columns") { DetailSongTableHeader(showAlbum = false) }
            itemsIndexed(detail.songs, key = { _, song -> song.id }) { index, song ->
                val current = playerState.currentSong?.id == song.id
                LibrarySongRow(
                    rowNumber = index + 1,
                    title = song.title,
                    isCurrentSong = current,
                    isPlaying = current && playerState.isPlaying,
                    onRowPlayback = { dispatchCollectionSongRowPlayback(detail.songs, index, playerState, onPlayQueue, onPlayPause) },
                    onOverflow = { onSongOverflow(song) },
                    artwork = {},
                    onMv = FakeEntityDetailCatalog.videoForSong(song.id)?.let { video -> ({ onVideoClick(video.id) }) },
                    metadata = {
                        LibraryMetadataCell(song.artist, Modifier.weight(1.2f))
                        LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.weight(.72f))
                    },
                )
            }
        }
    }
}
