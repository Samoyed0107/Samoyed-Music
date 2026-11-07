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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay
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
            .padding(top = 8.dp)
            .height(36.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 480.dp)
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
            .width(64.dp)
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
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (selected) Color(0xFF00A8FF) else Color(0xFF64748B),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .width(14.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(
                    if (selected) Color(0xFF00A8FF) else Color.Transparent,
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
    scrollHeader: (@Composable () -> Unit)? = null,
) {
    if (results.songs.isEmpty()) {
        Column(modifier = modifier.fillMaxWidth()) {
            scrollHeader?.invoke()
            SearchNoResults(
                submittedQuery = submittedQuery,
                modifier = Modifier.weight(1f),
            )
        }
        return
    }

    val rowProviderTruthState = rememberSearchSongRowProviderTruth(results)
    val rowProviderTruth = rowProviderTruthState.rows
    val visibleSongs = if (rowProviderTruthState.loading) emptyList() else results.songs.takeWhile { result ->
        rowProviderTruth.containsKey(result.song.id)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        item(key = "search-results-scrollable-header") {
            Column {
                scrollHeader?.invoke()
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                        .background(Color.White.copy(alpha = 0.70f))
                        .drawBehind {
                            val strokeWidth = 1.dp.toPx()
                            val halfStroke = strokeWidth / 2f
                            drawLine(
                                color = Color.White.copy(alpha = 0.90f),
                                start = Offset(0f, halfStroke),
                                end = Offset(size.width, halfStroke),
                                strokeWidth = strokeWidth,
                            )
                            drawLine(
                                color = Color.White.copy(alpha = 0.90f),
                                start = Offset(halfStroke, 0f),
                                end = Offset(halfStroke, size.height),
                                strokeWidth = strokeWidth,
                            )
                            drawLine(
                                color = Color.White.copy(alpha = 0.90f),
                                start = Offset(size.width - halfStroke, 0f),
                                end = Offset(size.width - halfStroke, size.height),
                                strokeWidth = strokeWidth,
                            )
                        },
                ) {
                    Column {
                        SearchResultsActionRow(
                            totalCount = results.totalCount,
                            onPlayAll = onPlayAll,
                            audioPlaybackEnabled = audioPlaybackEnabled,
                        )
                        SearchSongTableHeader()
                    }
                }
            }
        }
        if (rowProviderTruthState.loading) {
            item(key = "search-row-metadata-loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))
                        .background(Color.White.copy(alpha = 0.70f))
                        .drawBehind {
                            val strokeWidth = 1.dp.toPx()
                            val halfStroke = strokeWidth / 2f
                            drawLine(
                                color = Color.White.copy(alpha = 0.90f),
                                start = Offset(halfStroke, 0f),
                                end = Offset(halfStroke, size.height),
                                strokeWidth = strokeWidth,
                            )
                            drawLine(
                                color = Color.White.copy(alpha = 0.90f),
                                start = Offset(size.width - halfStroke, 0f),
                                end = Offset(size.width - halfStroke, size.height),
                                strokeWidth = strokeWidth,
                            )
                            drawLine(
                                color = Color.White.copy(alpha = 0.90f),
                                start = Offset(0f, size.height - halfStroke),
                                end = Offset(size.width, size.height - halfStroke),
                                strokeWidth = strokeWidth,
                            )
                        }
                        .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "正在加载歌曲详情…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF64748B),
                    )
                }
            }
        } else {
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
                val isLastRow = index == visibleSongs.lastIndex && pagination == null
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isLastRow) {
                                Modifier
                                    .clip(RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))
                                    .background(Color.White.copy(alpha = 0.70f))
                                    .drawBehind {
                                        val strokeWidth = 1.dp.toPx()
                                        val halfStroke = strokeWidth / 2f
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.90f),
                                            start = Offset(halfStroke, 0f),
                                            end = Offset(halfStroke, size.height),
                                            strokeWidth = strokeWidth,
                                        )
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.90f),
                                            start = Offset(size.width - halfStroke, 0f),
                                            end = Offset(size.width - halfStroke, size.height),
                                            strokeWidth = strokeWidth,
                                        )
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.90f),
                                            start = Offset(0f, size.height - halfStroke),
                                            end = Offset(size.width, size.height - halfStroke),
                                            strokeWidth = strokeWidth,
                                        )
                                    }
                            } else {
                                Modifier
                                    .background(Color.White.copy(alpha = 0.70f))
                                    .drawBehind {
                                        val strokeWidth = 1.dp.toPx()
                                        val halfStroke = strokeWidth / 2f
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.90f),
                                            start = Offset(halfStroke, 0f),
                                            end = Offset(halfStroke, size.height),
                                            strokeWidth = strokeWidth,
                                        )
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.90f),
                                            start = Offset(size.width - halfStroke, 0f),
                                            end = Offset(size.width - halfStroke, size.height),
                                            strokeWidth = strokeWidth,
                                        )
                                    }
                            }
                        ),
                ) {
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
            }
            if (pagination != null && onLoadMore != null) {
                item(key = "search-songs-pagination-footer") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))
                            .background(Color.White.copy(alpha = 0.70f))
                            .drawBehind {
                                val strokeWidth = 1.dp.toPx()
                                val halfStroke = strokeWidth / 2f
                                drawLine(
                                    color = Color.White.copy(alpha = 0.90f),
                                    start = Offset(halfStroke, 0f),
                                    end = Offset(halfStroke, size.height),
                                    strokeWidth = strokeWidth,
                                )
                                drawLine(
                                    color = Color.White.copy(alpha = 0.90f),
                                    start = Offset(size.width - halfStroke, 0f),
                                    end = Offset(size.width - halfStroke, size.height),
                                    strokeWidth = strokeWidth,
                                )
                                drawLine(
                                    color = Color.White.copy(alpha = 0.90f),
                                    start = Offset(0f, size.height - halfStroke),
                                    end = Offset(size.width, size.height - halfStroke),
                                    strokeWidth = strokeWidth,
                                )
                            }
                            .padding(vertical = 12.dp),
                    ) {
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
            item(key = "search-songs-bottom-spacing") {
                Spacer(modifier = Modifier.height(36.dp))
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
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        val compact = maxWidth < 820.dp
        val leftContent: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (audioPlaybackEnabled) {
                    SearchPlayAllButton(onClick = onPlayAll)
                } else {
                    PassiveResultControl(label = "仅支持查看", glyph = SearchResultGlyph.Play)
                }
                Text(
                    text = "${totalCount}首相关歌曲",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color(0xFF1E293B),
                )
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
                    .heightIn(min = 32.dp),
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
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.90f))
            .border(
                width = 1.dp,
                color = Color(0xFF00A8FF).copy(alpha = 0.35f),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "播放全部搜索结果"
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SearchResultIcon(
            glyph = SearchResultGlyph.Play,
            tint = Color(0xFF00A8FF),
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = "播放全部",
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = Color(0xFF00A8FF),
        )
    }
}

@Composable
private fun PassiveResultControl(
    label: String,
    glyph: SearchResultGlyph,
) {
    Row(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.70f))
            .border(
                width = 1.dp,
                color = Color(0xFFE2E8F0),
                shape = RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SearchResultIcon(
            glyph = glyph,
            tint = Color(0xFF94A3B8),
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = Color(0xFF94A3B8),
        )
    }
}

@Composable
private fun SearchSongTableHeader() {
    CanonicalCompactSongTableHeader()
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
        compactDisplay = CanonicalSongRowDisplay(
            artist = presentation.artist,
            highestKnownQuality = presentation.highestKnownQuality,
            vipLabel = presentation.vipLabel,
            durationLabel = presentation.durationLabel,
        ),
        onArtistClick = artistTarget?.let { verifiedArtist -> { onArtistClick(verifiedArtist) } },
        artwork = {
            SearchSongArtwork(result)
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
    val shape = RoundedCornerShape(6.dp)
    if (artworkModel != null) {
        AsyncImage(
            model = artworkModel,
            contentDescription = null,
            modifier = Modifier
                .size(36.dp)
                .clip(shape),
            contentScale = ContentScale.Crop,
            onError = { artworkLoadFailed = true },
        )
    } else {
        SearchResultArtwork(
            identity = result.artworkIdentity,
            modifier = Modifier
                .size(36.dp)
                .clip(shape),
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
    val badgeColor = if (label == "SQ") Color(0xFF0AA4EC) else Color(0xFFB08248)
    Box(
        modifier = Modifier
            .border(1.dp, badgeColor.copy(alpha = 0.62f), RoundedCornerShape(3.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
            ),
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
