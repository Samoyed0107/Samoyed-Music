package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityVipCell
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.feature.library.components.LibrarySongTableHeader
import com.wenking.samoyedmusic.feature.library.components.LibraryTableHeaderCell
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest

@Composable
internal fun SearchResultTabs(
    selectedCategory: SearchResultCategory,
    enabledCategories: Set<SearchResultCategory>,
    onCategorySelected: (SearchResultCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.md)
            .height(52.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Bottom,
        ) {
            visibleSearchResultCategories.forEach { category ->
                ResultTabLabel(
                    category = category,
                    selected = category == selectedCategory,
                    enabled = category in enabledCategories,
                    onClick = { onCategorySelected(category) },
                )
            }
        }
    }
}

@Composable
private fun ResultTabLabel(
    category: SearchResultCategory,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(72.dp)
            .fillMaxHeight()
            .then(
                if (enabled) {
                    Modifier.clickable(role = Role.Tab, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(
            text = category.label,
            style = MaterialTheme.typography.titleMedium,
            color = if (selected) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(2.dp)
                .background(
                    if (selected) KcpTheme.colors.accent.copy(alpha = 0.82f) else Color.Transparent,
                    RoundedCornerShape(KcpRadii.pill),
                ),
        )
    }
}

@Composable
internal fun SearchResultsSongs(
    submittedQuery: String,
    results: SearchSongResults,
    routedResults: RoutedSearchSongResults? = null,
    providerActionsEnabled: Boolean = true,
    songActionsEnabled: Boolean = providerActionsEnabled,
    audioPlaybackEnabled: Boolean = providerActionsEnabled,
    playerState: PlayerUiState,
    onPlayAll: () -> Unit,
    onPlayResult: (Int) -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    onMvResult: ((SearchVideoResult) -> Unit)? = null,
    pagination: SearchPaginationState? = null,
    onLoadMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (results.songs.isEmpty()) {
        SearchNoResults(
            submittedQuery = submittedQuery,
            modifier = modifier,
        )
        return
    }

    val rowProviderTruthState = rememberSearchSongRowProviderTruth(results)
    val rowProviderTruth = rowProviderTruthState.rows

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.md),
    ) {
        SearchResultsActionRow(
            totalCount = results.totalCount,
            onPlayAll = onPlayAll,
            audioPlaybackEnabled = audioPlaybackEnabled,
        )
        Spacer(modifier = Modifier.height(KcpSpacing.sm))
        SearchSongTableHeader()
        if (rowProviderTruthState.loading) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "正在加载歌曲详情…",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        } else {
            val visibleSongs = results.songs.takeWhile { result ->
                rowProviderTruth.containsKey(result.song.id)
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(
                    items = visibleSongs,
                    key = { index, result ->
                        routedResults?.songs?.getOrNull(index)?.qualifiedRowKey ?: result.id
                    },
                ) { index, result ->
                    val isCurrentSong = isSearchResultCurrentSong(
                        currentSongId = playerState.currentSong?.id,
                        resultSongId = result.song.id,
                        routedResult = routedResults?.songs?.getOrNull(index),
                    )
                    val artistTarget = remoteArtistTargetFor(result).takeIf {
                        routedResults?.routeBinding?.let(::searchArtistDetailActionsEnabled) == true
                    }
                    SearchSongRow(
                        rowNumber = index + 1,
                        result = result,
                        routedResult = routedResults?.songs?.getOrNull(index),
                        isCurrentSong = isCurrentSong,
                        isPlaying = isCurrentSong && playerState.isPlaying,
                        onPlayPause = { onPlayResult(index) },
                        onOverflow = if (songActionsEnabled) {
                            { anchor ->
                                onSongActionRequest(
                                    remoteSongActionRequest(
                                        song = result.song,
                                        context = SongActionContext.Search,
                                        anchor = anchor,
                                    ),
                                )
                            }
                        } else {
                            null
                        },
                        onMv = rowProviderTruth[result.song.id]?.mvTarget
                            ?.takeIf { it.video != null && onMvResult != null }
                            ?.let { target ->
                                {
                                    onMvResult?.invoke(
                                        SearchVideoResult(
                                            video = requireNotNull(target.video),
                                            relatedSongRef = target.songRef,
                                        ),
                                    )
                                }
                            },
                        artistTarget = artistTarget,
                        onArtistClick = onArtistClick,
                        playbackEnabled = audioPlaybackEnabled,
                        providerTruth = rowProviderTruth[result.song.id],
                    )
                }
                if (pagination != null && onLoadMore != null) {
                    item(key = "search-songs-pagination-footer") {
                        SearchPaginationFooter(
                            pagination = pagination,
                            onLoadMore = onLoadMore,
                            metadataAppending = searchPaginationMetadataPending(
                                visibleLoadedCount = visibleSongs.size,
                                resultCount = results.songs.size,
                                appending = rowProviderTruthState.appending,
                            ),
                            visibleLoadedCount = visibleSongs.size,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultsActionRow(
    totalCount: Int,
    onPlayAll: () -> Unit,
    audioPlaybackEnabled: Boolean,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compact = maxWidth < 820.dp
        val leftContent: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                Text(
                    text = "共 $totalCount 首",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
                if (audioPlaybackEnabled) {
                    SearchPlayAllButton(onClick = onPlayAll)
                } else {
                    PassiveResultControl(label = "仅支持查看", glyph = SearchResultGlyph.Play)
                }
            }
        }
        val rightContent: @Composable () -> Unit = {
        }

        if (compact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    leftContent()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    rightContent()
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = KcpDimensions.minimumTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leftContent()
                Spacer(modifier = Modifier.weight(1f))
                rightContent()
            }
        }
    }
}

@Composable
private fun SearchPlayAllButton(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(KcpTheme.colors.glassStrong.copy(alpha = 0.88f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "播放已加载搜索结果"
            }
            .padding(horizontal = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        SearchResultIcon(
            glyph = SearchResultGlyph.Play,
            tint = KcpTheme.colors.textPrimary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "播放已加载歌曲",
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun PassiveResultControl(
    label: String,
    glyph: SearchResultGlyph,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.pill),
        modifier = Modifier.height(KcpDimensions.minimumTouchTarget),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            SearchResultIcon(
                glyph = glyph,
                tint = KcpTheme.colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun SearchSongTableHeader() {
    LibrarySongTableHeader {
        LibraryTableHeaderCell(text = "#", modifier = Modifier.width(LibraryDensity.indexColumnWidth))
        LibraryTableHeaderCell(text = "歌曲", modifier = Modifier.weight(2.2f))
        LibraryTableHeaderCell(text = "歌手", modifier = Modifier.weight(1.2f))
        LibraryTableHeaderCell(text = "音质", modifier = Modifier.weight(0.72f))
        LibraryTableHeaderCell(text = "时长", modifier = Modifier.weight(0.72f))
        LibraryTableHeaderCell(text = "操作", modifier = Modifier.width(LibraryDensity.actionsColumnWidth))
    }
}

@Composable
private fun SearchSongRow(
    rowNumber: Int,
    result: SearchSongResult,
    routedResult: RoutedSearchSongResult?,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onOverflow: ((SongOverflowAnchor?) -> Unit)?,
    onMv: (() -> Unit)?,
    artistTarget: ArtistRef?,
    onArtistClick: (ArtistRef) -> Unit,
    playbackEnabled: Boolean,
    providerTruth: SearchSongRowProviderTruth?,
) {
    val truthfulSong = result.song.copy(
        quality = providerTruth?.highestKnownQuality ?: com.wenking.samoyedmusic.core.model.AudioQuality.Unknown,
        playbackAccess = providerTruth?.playbackAccess ?: com.wenking.samoyedmusic.core.model.PlaybackAccess.Unresolved,
    )
    val presentation = songMetadataPresentation(
        truthfulSong,
        qualityEvidence = MetadataQualityEvidence.CatalogWithoutDefaultStandard,
    )
    LibrarySongRow(
        rowNumber = rowNumber,
        title = debugSearchFavoriteIdentityTitle(presentation.title, routedResult),
        isCurrentSong = isCurrentSong,
        isPlaying = isPlaying,
        onRowPlayback = onPlayPause,
        onOverflow = onOverflow,
        onMv = onMv,
        playbackEnabled = playbackEnabled,
        artwork = {
            SearchSongArtwork(result)
        },
        metadata = {
            SearchArtistMetadataCell(
                artist = result.song.artist,
                artistTarget = artistTarget,
                onArtistClick = onArtistClick,
                modifier = Modifier.weight(1.2f),
            )
            LibraryQualityVipCell(
                quality = presentation.highestKnownQuality,
                vipLabel = presentation.vipLabel,
                modifier = Modifier.weight(0.72f),
                showStandard = false,
            )
            LibraryMetadataCell(presentation.durationLabel, Modifier.weight(0.72f))
        },
    )
}

internal fun debugSearchFavoriteIdentityTitle(
    title: String,
    routedResult: RoutedSearchSongResult?,
): String {
    val routed = routedResult ?: return title
    if (routed.routeBinding.actualBackend != KugouBackend.LITE) return title
    val nativeIdentity = routed.remoteBinding.nativeIdentity
    if (nativeIdentity.role != KugouNativeIdentityRole.MIX_SONG_ID) return title
    return if (LiteHashIdentityCorrelationDiagnostics.hasFavoriteIdentity(nativeIdentity.value)) {
        "$title 〔Fav-ID〕"
    } else {
        title
    }
}

@Composable
private fun SearchSongArtwork(result: SearchSongResult) {
    var artworkLoadFailed by remember(result.song.artworkUrl) { mutableStateOf(false) }
    val artworkModel = searchSongArtworkModel(result.song.artworkUrl, artworkLoadFailed)
    if (artworkModel != null) {
        AsyncImage(
            model = artworkModel,
            contentDescription = null,
            modifier = Modifier
                .size(LibraryDensity.songArtworkSize)
                .clip(RoundedCornerShape(9.dp)),
            contentScale = ContentScale.Crop,
            onError = { artworkLoadFailed = true },
        )
    } else {
        SearchResultArtwork(
            identity = result.artworkIdentity,
            modifier = Modifier.size(LibraryDensity.songArtworkSize),
        )
    }
}

internal fun searchSongArtworkModel(
    artworkUrl: String?,
    loadFailed: Boolean = false,
): String? {
    if (loadFailed) return null
    return metadataArtworkModel(artworkUrl)
}

@Composable
private fun SearchArtistMetadataCell(
    artist: String,
    artistTarget: ArtistRef?,
    onArtistClick: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = metadataArtistLabel(artist),
        modifier = modifier
            .padding(horizontal = KcpSpacing.xs)
            .then(
                if (artistTarget != null) {
                    Modifier
                        .clip(RoundedCornerShape(KcpRadii.sm))
                        .clickable(role = Role.Button) { onArtistClick(artistTarget) }
                        .semantics {
                            role = Role.Button
                            contentDescription = "打开歌手${artistTarget.name}"
                        }
                        .padding(vertical = KcpSpacing.xxs)
                } else {
                    Modifier
                },
            ),
        style = MaterialTheme.typography.bodyMedium,
        color = if (artistTarget != null) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SearchQualityBadge(label: String) {
    val badgeColor = if (label == "SQ") Color(0xFF708567) else Color(0xFFB08248)
    Box(
        modifier = Modifier
            .border(1.dp, badgeColor.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = badgeColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchNoResults(
    submittedQuery: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.giant),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Text(
                text = "未找到相关歌曲",
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "没有找到与“$submittedQuery”匹配的歌曲",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}
