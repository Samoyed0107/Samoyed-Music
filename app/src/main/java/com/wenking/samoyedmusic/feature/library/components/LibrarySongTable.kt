package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import kotlin.math.roundToInt

data class LibrarySongRowSelection(
    val selected: Boolean,
    val onToggle: () -> Unit,
)

/** Shared visual fields, separate from Provider capabilities and playback authority. */
data class CanonicalSongRowDisplay(
    val artist: String?,
    val highestKnownQuality: AudioQuality = AudioQuality.Unknown,
    val vipLabel: String? = null,
    val durationLabel: String? = null,
)

enum class CanonicalCollectionSongField {
    IndexOrPlayState,
    SongIdentity,
    Artist,
    Quality,
    Duration,
    Mv,
    Overflow,
}

object CanonicalSongColumnMetrics {
    val indexWidth = 36.dp
    const val titleWeight = 2.4f
    const val artistWeight = 1.2f
    const val qualityWeight = .72f
    const val durationWeight = .72f
    val actionWidth = 80.dp
}

fun songIndexColumnWidthForTotal(totalCount: Int): Dp {
    val digitCount = totalCount.coerceAtLeast(1).toString().length
    val extraDigits = (digitCount - 2).coerceAtLeast(0)
    return CanonicalSongColumnMetrics.indexWidth + (extraDigits * 8).dp
}

enum class CanonicalSongColumnMode { Narrow, Expanded }

data class CanonicalSongColumnPolicy(
    val mode: CanonicalSongColumnMode,
    val showArtistColumn: Boolean,
    val showQualityColumn: Boolean,
    val showDurationColumn: Boolean,
) {
    val showQualityInTitle: Boolean get() = !showQualityColumn
}

val canonicalExpandedSongColumnPolicy = CanonicalSongColumnPolicy(
    mode = CanonicalSongColumnMode.Expanded,
    showArtistColumn = true,
    showQualityColumn = true,
    showDurationColumn = true,
)

fun canonicalResponsiveSongColumnPolicy(widthDp: Float): CanonicalSongColumnPolicy =
    if (widthDp >= 720f) {
        canonicalExpandedSongColumnPolicy
    } else {
        CanonicalSongColumnPolicy(
            mode = CanonicalSongColumnMode.Narrow,
            showArtistColumn = true,
            showQualityColumn = false,
            showDurationColumn = true,
        )
    }

/** Semantic field policy shared by ordinary collection-song surfaces. */
fun canonicalCollectionSongFields(hasMv: Boolean): List<CanonicalCollectionSongField> = buildList {
    add(CanonicalCollectionSongField.IndexOrPlayState)
    add(CanonicalCollectionSongField.SongIdentity)
    add(CanonicalCollectionSongField.Artist)
    add(CanonicalCollectionSongField.Quality)
    add(CanonicalCollectionSongField.Duration)
    if (hasMv) add(CanonicalCollectionSongField.Mv)
    add(CanonicalCollectionSongField.Overflow)
}

enum class LibrarySongRowPresentation {
    PadTable,
    PhoneCompact,
}

// Keep one shared visual policy for all song collections; Pad keeps its table.
@Composable
fun responsiveLibrarySongRowPresentation(): LibrarySongRowPresentation =
    if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) {
        LibrarySongRowPresentation.PhoneCompact
    } else {
        LibrarySongRowPresentation.PadTable
    }

enum class LibrarySongRowTarget {
    Body,
    Mv,
    Overflow,
}

data class LibrarySongRowCallbacks(
    val onPlayback: () -> Unit,
    val onSelectionToggle: (() -> Unit)? = null,
    val onMv: (() -> Unit)? = null,
    val onOverflow: () -> Unit,
)

/** Pure dispatch boundary used by the composable and row-grammar contract tests. */
fun dispatchLibrarySongRowTarget(
    target: LibrarySongRowTarget,
    selectionMode: Boolean,
    callbacks: LibrarySongRowCallbacks,
) {
    when (target) {
        LibrarySongRowTarget.Body -> if (selectionMode) {
            callbacks.onSelectionToggle?.invoke()
        } else {
            callbacks.onPlayback()
        }

        LibrarySongRowTarget.Mv -> if (!selectionMode) callbacks.onMv?.invoke()
        LibrarySongRowTarget.Overflow -> if (!selectionMode) callbacks.onOverflow()
    }
}

/** v1.4 reserves accent blue for indicators/search matches, not current-song titles. */
fun librarySongTitleUsesAccent(@Suppress("UNUSED_PARAMETER") isCurrentSong: Boolean): Boolean = false

@Composable
fun LibrarySongTableHeader(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun CanonicalCollectionSongTableHeader(
    modifier: Modifier = Modifier,
    indexWidth: Dp = CanonicalSongColumnMetrics.indexWidth,
) {
    ResponsiveCanonicalCollectionSongTableHeader(
        policy = canonicalExpandedSongColumnPolicy,
        modifier = modifier,
        indexWidth = indexWidth,
    )
}

@Composable
fun ResponsiveCanonicalCollectionSongTableHeader(
    policy: CanonicalSongColumnPolicy,
    modifier: Modifier = Modifier,
    indexWidth: Dp = CanonicalSongColumnMetrics.indexWidth,
) {
    LibrarySongTableHeader(modifier) {
        LibraryTableHeaderCell("#", Modifier.width(indexWidth), textAlign = TextAlign.Center)
        LibraryTableHeaderCell("歌曲", Modifier.weight(CanonicalSongColumnMetrics.titleWeight))
        if (policy.showArtistColumn) {
            LibraryTableHeaderCell("歌手", Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
        }
        if (policy.showQualityColumn) {
            LibraryTableHeaderCell("音质", Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
        }
        if (policy.showDurationColumn) {
            LibraryTableHeaderCell("时长", Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
        }
        LibraryTableHeaderCell("操作", Modifier.width(CanonicalSongColumnMetrics.actionWidth), textAlign = TextAlign.Center)
    }
}

@Composable
fun CanonicalCompactSongTableHeader(
    modifier: Modifier = Modifier,
    indexWidth: Dp = CanonicalSongColumnMetrics.indexWidth,
) {
    LibrarySongTableHeader(modifier) {
        LibraryTableHeaderCell("#", Modifier.width(indexWidth), textAlign = TextAlign.Center)
        LibraryTableHeaderCell("歌曲", Modifier.weight(CanonicalSongColumnMetrics.titleWeight))
        LibraryTableHeaderCell("时长", Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
        LibraryTableHeaderCell("操作", Modifier.width(CanonicalSongColumnMetrics.actionWidth), textAlign = TextAlign.Center)
    }
}

@Composable
fun RowScope.LibraryTableHeaderCell(
    text: String,
    modifier: Modifier,
    textAlign: TextAlign = TextAlign.Start,
) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.labelMedium.copy(
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 14.sp,
        ),
        color = Color(0xFF94A3B8),
        maxLines = 1,
        textAlign = textAlign,
    )
}

@Composable
fun RowScope.LibraryMetadataCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun RowScope.LibraryQualityCell(
    quality: AudioQuality,
    modifier: Modifier,
    showStandard: Boolean = true,
) {
    Box(
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        contentAlignment = Alignment.CenterStart,
    ) {
        LibraryQualityBadge(quality = quality, showStandard = showStandard)
    }
}

@Composable
fun RowScope.LibraryQualityVipCell(
    quality: AudioQuality,
    vipLabel: String?,
    modifier: Modifier,
    showStandard: Boolean = true,
) {
    Row(
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        LibraryQualityBadge(quality = quality, showStandard = showStandard)
        vipLabel?.takeIf(String::isNotBlank)?.let { LibraryVipBadge(it) }
    }
}

@Composable
private fun LibraryEqualizerWaveform(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = Color(0xFF0AA4EC),
    centered: Boolean = false,
) {
    Row(
        modifier = modifier.height(if (centered) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = if (centered) Alignment.CenterVertically else Alignment.Bottom,
    ) {
        val barWidth = if (centered) 2.dp else 2.5.dp
        val centerHeight = if (centered) 12.dp else 13.dp
        val centerTint = if (centered) tint else Color(0xFF00A8F5)
        Box(
            modifier = Modifier
                .width(barWidth)
                .height(7.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(tint),
        )
        Box(
            modifier = Modifier
                .width(barWidth)
                .height(centerHeight)
                .clip(RoundedCornerShape(1.dp))
                .background(centerTint),
        )
        Box(
            modifier = Modifier
                .width(barWidth)
                .height(9.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(tint),
        )
    }
}

@Composable
fun LibrarySongRow(
    rowNumber: Int,
    title: String,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    onRowPlayback: () -> Unit,
    onOverflow: ((SongOverflowAnchor?) -> Unit)?,
    artwork: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onMv: (() -> Unit)? = null,
    selection: LibrarySongRowSelection? = null,
    titleMatchRanges: List<IntRange> = emptyList(),
    titleWeight: Float = 2.2f,
    titleContent: (@Composable RowScope.() -> Unit)? = null,
    titleTrailing: @Composable RowScope.() -> Unit = {},
    metadata: @Composable RowScope.() -> Unit = {},
    indexWidth: Dp = CanonicalSongColumnMetrics.indexWidth,
    playbackEnabled: Boolean = true,
    dimTitleWhenPlaybackUnavailable: Boolean = true,
    compactDisplay: CanonicalSongRowDisplay? = null,
    onArtistClick: (() -> Unit)? = null,
    presentation: LibrarySongRowPresentation = LibrarySongRowPresentation.PadTable,
) {
    if (presentation == LibrarySongRowPresentation.PhoneCompact) {
        PhoneCompactLibrarySongRow(
            title = title,
            isCurrentSong = isCurrentSong,
            isPlaying = isPlaying,
            onRowPlayback = onRowPlayback,
            onOverflow = onOverflow,
            artwork = artwork,
            modifier = modifier,
            onMv = onMv,
            selection = selection,
            titleMatchRanges = titleMatchRanges,
            playbackEnabled = playbackEnabled,
            dimTitleWhenPlaybackUnavailable = dimTitleWhenPlaybackUnavailable,
            compactDisplay = compactDisplay,
            onArtistClick = onArtistClick,
        )
        return
    }
    val callbacks = LibrarySongRowCallbacks(
        onPlayback = onRowPlayback,
        onSelectionToggle = selection?.onToggle,
        onMv = onMv,
        onOverflow = {},
    )
    val playbackDescription = when {
        !playbackEnabled -> "$title 不可播放"
        isCurrentSong && isPlaying -> "暂停$title"
        isCurrentSong -> "继续播放$title"
        else -> "播放$title"
    }
    val rowShape = RoundedCornerShape(8.dp)
    val rowBackground by animateColorAsState(
        targetValue = when {
            selection?.selected == true -> KcpTheme.colors.accentSoft.copy(alpha = 0.38f)
            selection == null && isCurrentSong -> Color(0xFFF0F9FF).copy(alpha = 0.95f)
            else -> Color.Transparent
        },
        animationSpec = tween(150),
        label = "songRowBackground",
    )
    val currentTitleColor by animateColorAsState(
        targetValue = when {
            selection?.selected == true -> Color(0xFF164E69)
            isCurrentSong -> Color(0xFF1B4057)
            else -> KcpTheme.colors.textPrimary
        },
        animationSpec = tween(150),
        label = "songRowTitle",
    )
    val paddedIndex = rowNumber.toString().padStart(2, '0')

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (compactDisplay != null) Modifier.heightIn(min = 52.dp)
                    else Modifier.heightIn(min = 52.dp)
                )
                .clip(rowShape)
                .background(rowBackground)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        enabled = selection != null || playbackEnabled,
                        role = Role.Button,
                    ) {
                        dispatchLibrarySongRowTarget(
                            target = LibrarySongRowTarget.Body,
                            selectionMode = selection != null,
                            callbacks = callbacks,
                        )
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = if (selection != null) {
                            "${if (selection.selected) "取消选择" else "选择"}$title"
                        } else {
                            playbackDescription
                        }
                        if (selection != null) selected = selection.selected
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(indexWidth)
                        .padding(horizontal = KcpSpacing.xs),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selection != null) {
                        LibrarySelectionMark(
                            selected = selection.selected,
                            modifier = Modifier.size(18.dp),
                        )
                    } else if (isCurrentSong) {
                        LibraryEqualizerWaveform(
                            isPlaying = isPlaying,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Text(
                            text = paddedIndex,
                            modifier = Modifier.fillMaxWidth(),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Normal,
                            ),
                            color = Color(0xFF94A3B8),
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(titleWeight)
                        .padding(horizontal = KcpSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    artwork()
                    if (compactDisplay != null) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LibraryHighlightedMatchText(
                                    text = title,
                                    matchRanges = titleMatchRanges,
                                    modifier = Modifier.weight(1f, fill = false),
                                    color = if (!playbackEnabled && dimTitleWhenPlaybackUnavailable) {
                                        KcpTheme.colors.textSecondary
                                    } else currentTitleColor,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 17.sp,
                                    ),
                                    fontWeight = if (isCurrentSong) FontWeight.Bold else FontWeight.SemiBold,
                                )
                                LibraryQualityBadge(compactDisplay.highestKnownQuality, showStandard = false)
                                compactDisplay.vipLabel?.takeIf(String::isNotBlank)?.let { LibraryVipBadge(it) }
                            }
                            compactDisplay.artist?.takeIf(String::isNotBlank)?.let { artist ->
                                Text(
                                    text = artist,
                                    modifier = Modifier.then(
                                        onArtistClick?.let { action ->
                                            Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .clickable(role = Role.Button, onClick = action)
                                                .semantics {
                                                    role = Role.Button
                                                    contentDescription = "打开歌手$artist"
                                                }
                                        } ?: Modifier
                                    ),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                    ),
                                    color = if (onArtistClick != null) Color(0xFF00A8FF)
                                        else Color(0xFF64748B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                        ) {
                            if (titleContent != null) {
                                titleContent()
                            } else {
                                LibraryHighlightedMatchText(
                                    text = title,
                                    matchRanges = titleMatchRanges,
                                    modifier = Modifier.weight(1f, fill = false),
                                    color = when {
                                        !playbackEnabled && dimTitleWhenPlaybackUnavailable -> KcpTheme.colors.textSecondary
                                        librarySongTitleUsesAccent(isCurrentSong) -> KcpTheme.colors.accent
                                        else -> currentTitleColor
                                    },
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 17.sp,
                                    ),
                                    fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                                )
                            }
                            titleTrailing()
                        }
                    }
                }
                if (compactDisplay != null) {
                    val durationColor = if (isCurrentSong) Color(0xFF0AA4EC) else Color(0xFF64748B)
                    Text(
                        text = compactDisplay.durationLabel?.takeIf(String::isNotBlank) ?: "—",
                        modifier = Modifier
                            .weight(CanonicalSongColumnMetrics.durationWeight)
                            .padding(horizontal = KcpSpacing.xs),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = if (isCurrentSong) FontWeight.Medium else FontWeight.Normal,
                        ),
                        color = durationColor,
                        maxLines = 1,
                    )
                } else {
                    metadata()
                }
            }
            if (selection == null) {
                LibraryRowActions(
                    title = title,
                    onMv = onMv,
                    onMvClick = {
                        dispatchLibrarySongRowTarget(LibrarySongRowTarget.Mv, false, callbacks)
                    },
                    onOverflow = onOverflow?.let { overflow ->
                        { anchor ->
                            dispatchLibrarySongRowTarget(
                                LibrarySongRowTarget.Overflow,
                                false,
                                callbacks.copy(onOverflow = { overflow(anchor) }),
                            )
                        }
                    },
                )
            } else {
                Box(Modifier.width(CanonicalSongColumnMetrics.actionWidth))
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = indexWidth + 16.dp, end = 16.dp),
            color = Color(0xFFE2E8F0).copy(alpha = 0.5f),
            thickness = 0.5.dp,
        )
    }
}

@Composable
private fun PhoneCompactLibrarySongRow(
    title: String,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    onRowPlayback: () -> Unit,
    onOverflow: ((SongOverflowAnchor?) -> Unit)?,
    artwork: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onMv: (() -> Unit)? = null,
    selection: LibrarySongRowSelection? = null,
    titleMatchRanges: List<IntRange> = emptyList(),
    playbackEnabled: Boolean = true,
    dimTitleWhenPlaybackUnavailable: Boolean = true,
    compactDisplay: CanonicalSongRowDisplay? = null,
    onArtistClick: (() -> Unit)? = null,
) {
    val callbacks = LibrarySongRowCallbacks(
        onPlayback = onRowPlayback,
        onSelectionToggle = selection?.onToggle,
        onMv = onMv,
        onOverflow = {},
    )
    val playbackDescription = when {
        !playbackEnabled -> "$title 不可播放"
        isCurrentSong && isPlaying -> "暂停$title"
        isCurrentSong -> "继续播放$title"
        else -> "播放$title"
    }
    val rowShape = RoundedCornerShape(12.dp)
    val rowBackground by animateColorAsState(
        targetValue = when {
            selection?.selected == true -> KcpTheme.colors.accentSoft.copy(alpha = 0.38f)
            selection == null && isCurrentSong -> Color(0xFFF0F9FF).copy(alpha = 0.95f)
            else -> Color.Transparent
        },
        animationSpec = tween(150),
        label = "phoneSongRowBackground",
    )
    val titleColor by animateColorAsState(
        targetValue = when {
            !playbackEnabled && dimTitleWhenPlaybackUnavailable -> KcpTheme.colors.textSecondary
            selection?.selected == true -> Color(0xFF164E69)
            selection == null && isCurrentSong -> Color(0xFF00A8FF)
            else -> Color(0xFF0F172A)
        },
        animationSpec = tween(150),
        label = "phoneSongRowTitle",
    )
    val showPlayingBorder = selection == null && isCurrentSong
    val showOverflowAction = selection == null && onOverflow != null
    val qualityLabel = compactDisplay?.let {
        libraryQualityBadgeLabel(it.highestKnownQuality, showStandard = false)
    }
    val vipLabel = compactDisplay?.vipLabel?.takeIf(String::isNotBlank)
    val artistLabel = compactDisplay?.artist?.takeIf(String::isNotBlank)
    val hasSubtitleRow = qualityLabel != null || vipLabel != null || artistLabel != null
    var overflowAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .clip(rowShape)
                .background(rowBackground)
                .then(
                    if (showPlayingBorder) {
                        Modifier.border(
                            width = 1.dp,
                            color = Color(0xFFBAE5FF).copy(alpha = 0.40f),
                            shape = rowShape,
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(
                    start = 8.dp,
                    end = if (showOverflowAction) 4.dp else 8.dp,
                    top = 5.dp,
                    bottom = 5.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(
                        enabled = selection != null || playbackEnabled,
                        role = Role.Button,
                    ) {
                        dispatchLibrarySongRowTarget(
                            target = LibrarySongRowTarget.Body,
                            selectionMode = selection != null,
                            callbacks = callbacks,
                        )
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = if (selection != null) {
                            "${if (selection.selected) "取消选择" else "选择"}$title"
                        } else {
                            playbackDescription
                        }
                        if (selection != null) selected = selection.selected
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (selection != null) {
                    LibrarySelectionMark(
                        selected = selection.selected,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    artwork()
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LibraryHighlightedMatchText(
                            text = title,
                            matchRanges = titleMatchRanges,
                            modifier = Modifier.weight(1f, fill = false),
                            color = titleColor,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 19.sp,
                            ),
                            fontWeight = FontWeight.Bold,
                        )
                        if (isCurrentSong && selection == null) {
                            LibraryEqualizerWaveform(
                                isPlaying = isPlaying,
                                tint = Color(0xFF00A8FF),
                                centered = true,
                                modifier = Modifier.size(width = 14.dp, height = 12.dp),
                            )
                        }
                    }
                    if (hasSubtitleRow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (qualityLabel != null) {
                                LibraryQualityBadge(
                                    quality = compactDisplay?.highestKnownQuality ?: AudioQuality.Unknown,
                                    showStandard = false,
                                    compactPhoneStyle = true,
                                )
                            }
                            if (vipLabel != null) {
                                LibraryVipBadge(
                                    label = vipLabel,
                                    compactPhoneStyle = true,
                                )
                            }
                            if (artistLabel != null) {
                                Text(
                                    text = artistLabel,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .then(
                                            onArtistClick?.let { action ->
                                                Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .clickable(role = Role.Button, onClick = action)
                                                    .semantics {
                                                        role = Role.Button
                                                        contentDescription = "打开歌手$artistLabel"
                                                    }
                                            } ?: Modifier
                                        ),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                    ),
                                    color = if (onArtistClick != null) Color(0xFF00A8FF) else Color(0xFF64748B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            if (showOverflowAction) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .onGloballyPositioned { coordinates ->
                            val bounds = coordinates.boundsInWindow()
                            overflowAnchor = SongOverflowAnchor(
                                left = bounds.left.roundToInt(),
                                top = bounds.top.roundToInt(),
                                right = bounds.right.roundToInt(),
                                bottom = bounds.bottom.roundToInt(),
                            )
                        }
                        .clickable(role = Role.Button) {
                            dispatchLibrarySongRowTarget(
                                target = LibrarySongRowTarget.Overflow,
                                selectionMode = false,
                                callbacks = callbacks.copy(onOverflow = { onOverflow?.invoke(overflowAnchor) }),
                            )
                        }
                        .semantics {
                            role = Role.Button
                            contentDescription = "${title}的更多操作"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.More,
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun LibraryQualityBadge(
    quality: AudioQuality,
    modifier: Modifier = Modifier,
    showStandard: Boolean = true,
    compactPhoneStyle: Boolean = false,
) {
    val label = libraryQualityBadgeLabel(quality, showStandard) ?: return
    val (bgColor, strokeColor, textColor) = when (quality) {
        AudioQuality.SuperQuality -> Triple(Color(0xCCEAF8FF), Color(0xFF0AA4EC), Color(0xFF0AA4EC))
        AudioQuality.HiRes -> Triple(Color(0xBFFEF3C7), Color(0xFFD97706), Color(0xFFB45309))
        AudioQuality.HighQuality -> if (compactPhoneStyle) {
            Triple(Color(0xCCF0F9FF), Color(0xFF37B8EC), Color(0xFF0284C7))
        } else {
            Triple(Color(0xCCECFDF5), Color(0xFF059669), Color(0xFF047857))
        }
        AudioQuality.Standard -> Triple(Color(0xCCF1F5F9), Color(0xFF94A3B8), Color(0xFF64748B))
        AudioQuality.Unknown -> return
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(bgColor)
            .border(if (compactPhoneStyle) 1.dp else 0.75.dp, strokeColor, RoundedCornerShape(3.dp))
            .padding(horizontal = if (compactPhoneStyle) 4.dp else 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = if (compactPhoneStyle) 10.sp else 9.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = if (compactPhoneStyle) 12.sp else 11.sp,
            ),
            color = textColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun LibraryVipBadge(
    label: String,
    modifier: Modifier = Modifier,
    compactPhoneStyle: Boolean = false,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0xE5FEF08A))
            .border(if (compactPhoneStyle) 1.dp else 0.75.dp, Color(0xFFEAB308), RoundedCornerShape(3.dp))
            .padding(horizontal = if (compactPhoneStyle) 4.dp else 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = if (compactPhoneStyle) 10.sp else 9.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = if (compactPhoneStyle) 12.sp else 11.sp,
            ),
            color = Color(0xFF713F12),
            maxLines = 1,
            softWrap = false,
        )
    }
}

internal fun libraryQualityBadgeLabel(
    quality: AudioQuality,
    showStandard: Boolean = true,
): String? = when (quality) {
    AudioQuality.Standard -> if (showStandard) "标准" else null
    AudioQuality.HighQuality -> "HQ"
    AudioQuality.SuperQuality -> "SQ"
    AudioQuality.HiRes -> "Hi-Res"
    AudioQuality.Unknown -> null
}

@Composable
fun LibraryRowActions(
    title: String,
    onMv: (() -> Unit)?,
    onMvClick: () -> Unit,
    onOverflow: ((SongOverflowAnchor?) -> Unit)?,
) {
    var overflowAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }
    Row(
        modifier = Modifier.width(CanonicalSongColumnMetrics.actionWidth),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        if (onMv != null) {
            LibraryMvAction(
                contentDescription = "播放${title}的MV",
                onClick = onMvClick,
            )
        } else {
            Spacer(modifier = Modifier.size(28.dp, 18.dp))
        }
        if (onOverflow != null) {
            LibraryRowAction(
                graphic = LibraryIconGraphic.More,
                contentDescription = "${title}的更多操作",
                modifier = Modifier.onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow()
                    overflowAnchor = SongOverflowAnchor(
                        left = bounds.left.roundToInt(),
                        top = bounds.top.roundToInt(),
                        right = bounds.right.roundToInt(),
                        bottom = bounds.bottom.roundToInt(),
                    )
                },
                onClick = { onOverflow(overflowAnchor) },
            )
        }
    }
}

@Composable
private fun LibraryMvAction(
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 28.dp, height = 18.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0x0A0AA4EC))
            .border(0.75.dp, Color(0x590AA4EC), RoundedCornerShape(3.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "MV",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 10.sp,
            ),
            color = Color(0xFF0AA4EC),
        )
    }
}

@Composable
private fun LibraryRowAction(
    graphic: LibraryIconGraphic,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(
            graphic = graphic,
            tint = KcpTheme.colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}
