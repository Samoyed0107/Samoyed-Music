package com.wenking.samoyedmusic.feature.search
import androidx.compose.foundation.selection.selectable
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.selectionLabelColor


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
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
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowPresentation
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
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        Row(
            modifier = if (isPhone) {
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp)
                    .heightIn(min = 36.dp)
            } else {
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .height(36.dp)
            },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.Bottom,
        ) {
            MeasuredSelection(
                selectedCategory,
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth(),
                indicatorHeight = 2.dp,
                bottomInset = (-6).dp,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    visibleSearchResultCategories.forEach { category ->
                        ResultTabLabel(
                            category = category,
                            selected = category == selectedCategory,
                            enabled = category in enabledCategories,
                            onClick = { onCategorySelected(category) },
                            modifier = Modifier.selectionTarget(category),
                            isPhone = isPhone,
                        )
                    }
                }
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
    modifier: Modifier,
    isPhone: Boolean = false,
) {
    Column(
        modifier = if (isPhone) {
            Modifier
                .widthIn(min = 52.dp)
                .heightIn(min = 34.dp)
                .selectable(selected, enabled = enabled, role = Role.Tab, onClick = onClick)
                .padding(horizontal = 6.dp)
        } else {
            Modifier
                .width(64.dp)
                .fillMaxHeight()
                .selectable(selected, enabled = enabled, role = Role.Tab, onClick = onClick)
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        if (isPhone) {
            Text(
                category.label,
                modifier = modifier,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = if (selected) 15.sp else 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
                color = selectionLabelColor(selected, Color(0xFF00A8FF), Color(0xFF64748B)),
                maxLines = 1,
                softWrap = false,
            )
        } else {
            Text(
                category.label,
                modifier = modifier,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = selectionLabelColor(selected, Color(0xFF00A8FF), Color(0xFF64748B)),
            )
        }
        Spacer(Modifier.height(4.dp))
        Spacer(Modifier.width(14.dp).height(2.dp))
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
    // Provider search rows are already trustworthy enough to render and operate.
    // Privilege/MV/duration are optional per-row enrichment and must never gate visibility.
    val visibleSongs = results.songs

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = if (isPhone) 2.dp else 4.dp),
            contentPadding = if (isPhone) {
                PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = miniPlayerScrollClearance(CompactPageVisualPolicy.PhoneBottomContentInset),
                )
            } else {
                PaddingValues(bottom = miniPlayerScrollClearance())
            },
        ) {
            item(key = "search-results-scrollable-header") {
                Column {
                    scrollHeader?.invoke()
                    if (isPhone) {
                        SearchResultsActionRow(
                            totalCount = results.totalCount,
                            onPlayAll = onPlayAll,
                            audioPlaybackEnabled = audioPlaybackEnabled,
                            isPhone = true,
                        )
                    } else {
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
                                    isPhone = false,
                                )
                                SearchSongTableHeader()
                            }
                        }
                    }
                }
            }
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
                val renderSongRow: @Composable () -> Unit = {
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
                        isPhone = isPhone,
                    )
                }
                if (isPhone) {
                    renderSongRow()
                } else {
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
                                },
                            ),
                    ) {
                        renderSongRow()
                    }
                }
            }
            if (pagination != null && onLoadMore != null) {
                item(key = "search-songs-pagination-footer") {
                    if (isPhone) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                        ) {
                            SearchPaginationFooter(
                                pagination = pagination,
                                onLoadMore = onLoadMore,
                                // Optional row metadata must not own Provider pagination.
                                metadataAppending = false,
                                visibleLoadedCount = visibleSongs.size,
                            )
                        }
                    } else {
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
                                // Optional row metadata must not own Provider pagination.
                                metadataAppending = false,
                                visibleLoadedCount = visibleSongs.size,
                            )
                        }
                    }
                }
            }
            item(key = "search-songs-bottom-spacing") {
                Spacer(modifier = Modifier.height(if (isPhone) 0.dp else 36.dp))
            }
        }
    }
}

@Composable
private fun SearchResultsActionRow(
    totalCount: Int,
    onPlayAll: () -> Unit,
    audioPlaybackEnabled: Boolean,
    isPhone: Boolean = false,
) {
    if (isPhone) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp)
                .heightIn(min = 34.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                color = Color(0xFF64748B),
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        return
    }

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
            .heightIn(min = 30.dp)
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
            .padding(horizontal = 12.dp, vertical = 5.dp),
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
            maxLines = 1,
            softWrap = false,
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
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.70f))
            .border(
                width = 1.dp,
                color = Color(0xFFE2E8F0),
                shape = RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 12.dp, vertical = 5.dp),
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
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SearchSongTableHeader() {
    if (LocalConfiguration.current.screenWidthDp >= 600) {
        CanonicalCompactSongTableHeader()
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
    isPhone: Boolean = false,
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
        presentation = if (isPhone) LibrarySongRowPresentation.PhoneCompact else LibrarySongRowPresentation.PadTable,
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
            SearchSongArtwork(result, isPhone = isPhone)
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
private fun SearchSongArtwork(
    result: SearchSongResult,
    isPhone: Boolean = false,
) {
    var artworkLoadFailed by remember(result.song.artworkUrl) { mutableStateOf(false) }
    val artworkModel = searchSongArtworkModel(result.song.artworkUrl, artworkLoadFailed)
    val artworkSize = if (isPhone) 48.dp else 36.dp
    val shape = RoundedCornerShape(if (isPhone) 8.dp else 6.dp)
    if (artworkModel != null) {
        AsyncImage(
            model = artworkModel,
            contentDescription = null,
            modifier = Modifier
                .size(artworkSize)
                .clip(shape),
            contentScale = ContentScale.Crop,
            onError = { artworkLoadFailed = true },
        )
    } else {
        SearchResultArtwork(
            identity = result.artworkIdentity,
            modifier = Modifier
                .size(artworkSize)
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
            .padding(horizontal = 16.dp)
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
