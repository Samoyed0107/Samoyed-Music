package com.kugouconcept.pad.feature.listeningrank

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.account.session.AccountCapabilityGate
import com.kugouconcept.pad.feature.account.session.AccountSessionState
import com.kugouconcept.pad.feature.account.session.LoginRequest
import com.kugouconcept.pad.feature.library.components.LibraryCircleAction
import com.kugouconcept.pad.feature.library.components.LibraryDensity
import com.kugouconcept.pad.feature.library.components.LibraryIconGraphic
import com.kugouconcept.pad.feature.library.components.LibraryMetadataCell
import com.kugouconcept.pad.feature.library.components.LibraryQualityBadge
import com.kugouconcept.pad.feature.library.components.LibrarySegmentedControl
import com.kugouconcept.pad.feature.library.components.LibrarySongRow
import com.kugouconcept.pad.feature.library.components.LibrarySongTableHeader
import com.kugouconcept.pad.feature.library.components.LibraryTableHeaderCell
import com.kugouconcept.pad.feature.library.components.dispatchCollectionSongRowPlayback
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.remoteSongActionRequest
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun ListeningRankScreen(
    sessionState: AccountSessionState,
    state: Stage1ListeningRankState,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onLoginRequested: (LoginRequest) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = KcpSpacing.md),
        ) {
            ListeningRankHeader(
                onBack = onBack,
                showDemoDisclosure = sessionState == AccountSessionState.LoggedIn,
            )
            Spacer(modifier = Modifier.height(KcpSpacing.lg))

            when (val access = resolveListeningRankAccess(sessionState)) {
                ListeningRankAccess.Available -> ListeningRankContent(
                    state = state,
                    playerState = playerState,
                    onPlayQueue = onPlayQueue,
                    onPlayPause = onPlayPause,
                    onSongActionRequest = onSongActionRequest,
                    modifier = Modifier.weight(1f),
                )

                is ListeningRankAccess.LoginRequired -> Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AccountCapabilityGate(
                        title = "登录后查看我的听歌排行",
                        message = "听歌排行是账号关联的音乐统计，不是本设备最近播放。",
                        onLogin = { onLoginRequested(access.request) },
                        modifier = Modifier.widthIn(max = 620.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ListeningRankHeader(
    onBack: () -> Unit,
    showDemoDisclosure: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        LibraryCircleAction(
            graphic = LibraryIconGraphic.Back,
            contentDescription = "返回我的",
            onClick = onBack,
        )
        Text(
            text = "我的听歌排行",
            style = MaterialTheme.typography.headlineSmall,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        if (showDemoDisclosure) DemoDisclosureChip()
    }
}

@Composable
private fun ListeningRankContent(
    state: Stage1ListeningRankState,
    playerState: PlayerUiState,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = state.visibleEntries
    val queue = listeningRankQueue(entries)
    Column(modifier = modifier.fillMaxWidth()) {
        LibrarySegmentedControl(
            items = ListeningRankPeriod.entries,
            selectedItem = state.selectedPeriod,
            label = ListeningRankPeriod::label,
            onItemSelected = state::selectPeriod,
            modifier = Modifier.width(320.dp),
        )
        Spacer(modifier = Modifier.height(KcpSpacing.md))
        ListeningRankSummaryCard(state.selectedPeriod, entries)
        Spacer(modifier = Modifier.height(KcpSpacing.md))
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val showArtist = maxWidth >= 720.dp
            Column(modifier = Modifier.fillMaxSize()) {
                LibrarySongTableHeader {
                    LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
                    LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
                    if (showArtist) LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
                    LibraryTableHeaderCell("播放次数", Modifier.weight(.8f))
                    LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = KcpSpacing.xs),
                ) {
                    itemsIndexed(entries, key = { _, entry -> entry.song.id }) { index, entry ->
                        val current = playerState.currentSong?.id == entry.song.id
                        LibrarySongRow(
                            rowNumber = entry.rank,
                            title = entry.song.title,
                            isCurrentSong = current,
                            isPlaying = current && playerState.isPlaying,
                            onRowPlayback = {
                                dispatchCollectionSongRowPlayback(
                                    collectionQueue = queue,
                                    selectedIndex = index,
                                    playerState = playerState,
                                    onPlayQueue = onPlayQueue,
                                    onToggleCurrentSong = onPlayPause,
                                )
                            },
                            onOverflow = { anchor ->
                                onSongActionRequest(
                                    remoteSongActionRequest(
                                        song = entry.song,
                                        context = SongActionContext.RemoteCatalog,
                                        anchor = anchor,
                                        canDownload = true,
                                    ),
                                )
                            },
                            artwork = { ListeningRankArtwork(entry.song.id) },
                            titleTrailing = {
                                LibraryQualityBadge(entry.song.quality, showStandard = false)
                            },
                            metadata = {
                                if (showArtist) {
                                    LibraryMetadataCell(entry.song.artist, Modifier.weight(1.2f))
                                }
                                LibraryMetadataCell("${entry.listenCount}次", Modifier.weight(.8f))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningRankSummaryCard(
    period: ListeningRankPeriod,
    entries: List<ListeningRankEntry>,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xl),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xl),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = period.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "账号关联的听歌统计",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            Text(
                text = "${entries.size}首不同歌曲",
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
            )
            Text(
                text = entries.firstOrNull()?.let { "最常听 · ${it.song.title}" } ?: "暂无统计",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun DemoDisclosureChip() {
    Text(
        text = Stage1ListeningRankData.demoDisclosure,
        modifier = Modifier
            .background(KcpTheme.colors.accentSoft, RoundedCornerShape(KcpRadii.pill))
            .padding(horizontal = KcpSpacing.sm, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = KcpTheme.colors.accent,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun ListeningRankArtwork(identity: String) {
    val seed = identity.hashCode() and Int.MAX_VALUE
    val palettes = listOf(
        listOf(Color(0xFF7E9FC1), Color(0xFFD6E8EF)),
        listOf(Color(0xFFB88982), Color(0xFFF2D7C8)),
        listOf(Color(0xFF879F8B), Color(0xFFE1E3C4)),
        listOf(Color(0xFF8F86AE), Color(0xFFE6DDF0)),
    )
    Box(
        modifier = Modifier
            .size(40.dp)
            .background(Brush.linearGradient(palettes[seed % palettes.size]), RoundedCornerShape(KcpRadii.sm)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = .58f),
                radius = size.minDimension * .18f,
                center = Offset(size.width * .68f, size.height * .34f),
            )
            drawCircle(
                color = Color.White.copy(alpha = .34f),
                radius = size.minDimension * .28f,
                center = Offset(size.width * .30f, size.height * .78f),
            )
        }
    }
}
