package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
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
    val indexWidth = LibraryDensity.indexColumnWidth
    const val titleWeight = 2.2f
    const val artistWeight = 1.2f
    const val qualityWeight = .72f
    const val durationWeight = .72f
    val actionWidth = LibraryDensity.actionsColumnWidth
}

fun songIndexColumnWidthForTotal(totalCount: Int): Dp {
    val digitCount = totalCount.coerceAtLeast(1).toString().length
    val extraDigits = (digitCount - 2).coerceAtLeast(0)
    return LibraryDensity.indexColumnWidth + (extraDigits * 10).dp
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
            .height(LibraryDensity.tableHeaderHeight)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.50f))
            .padding(horizontal = KcpSpacing.xs),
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
        LibraryTableHeaderCell("#", Modifier.width(indexWidth))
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
        LibraryTableHeaderCell("操作", Modifier.width(CanonicalSongColumnMetrics.actionWidth))
    }
}

@Composable
fun RowScope.LibraryTableHeaderCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.labelLarge,
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
    )
}

@Composable
fun RowScope.LibraryMetadataCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.bodyMedium,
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
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(LibraryDensity.songRowHeight)
                .clip(RoundedCornerShape(KcpRadii.sm))
                .background(
                    when {
                        selection?.selected == true -> KcpTheme.colors.accentSoft.copy(alpha = 0.38f)
                        selection == null && isCurrentSong -> KcpTheme.colors.accentSoft.copy(alpha = 0.46f)
                        else -> Color.Transparent
                    },
                )
                .padding(horizontal = KcpSpacing.xs),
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
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    if (selection != null) {
                        LibrarySelectionMark(
                            selected = selection.selected,
                            modifier = Modifier.size(20.dp),
                        )
                    } else if (isCurrentSong) {
                        LibraryIcon(
                            graphic = LibraryIconGraphic.Equalizer,
                            tint = KcpTheme.colors.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Text(
                            text = rowNumber.toString(),
                            modifier = Modifier.fillMaxWidth(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = KcpTheme.colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.End,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(titleWeight)
                        .padding(horizontal = KcpSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    artwork()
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
                                    else -> KcpTheme.colors.textPrimary
                                },
                                fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                        titleTrailing()
                    }
                }
                metadata()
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
                Box(Modifier.width(LibraryDensity.actionsColumnWidth))
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = indexWidth + KcpSpacing.xs),
            color = KcpTheme.colors.divider.copy(alpha = 0.45f),
            thickness = 0.5.dp,
        )
    }
}

@Composable
fun LibraryQualityBadge(
    quality: AudioQuality,
    modifier: Modifier = Modifier,
    showStandard: Boolean = true,
) {
    val label = libraryQualityBadgeLabel(quality, showStandard) ?: return
    val color = when (quality) {
        AudioQuality.Standard -> Color(0xFF6D8093)
        AudioQuality.HighQuality -> Color(0xFF4D9277)
        AudioQuality.SuperQuality -> Color(0xFFB08248)
        AudioQuality.HiRes -> Color(0xFF7564A8)
        AudioQuality.Unknown -> return
    }
    Box(
        modifier = modifier
            .border(1.dp, color.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
fun LibraryVipBadge(
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .border(1.dp, Color(0xFFB66E18).copy(alpha = 0.62f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFB66E18),
            maxLines = 1,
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
        modifier = Modifier.width(LibraryDensity.actionsColumnWidth),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        if (onMv != null) {
            LibraryMvAction(
                contentDescription = "播放${title}的MV",
                onClick = onMvClick,
            )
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
            .size(KcpDimensions.minimumTouchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "MV",
            style = MaterialTheme.typography.labelMedium,
            color = KcpTheme.colors.accent,
            fontWeight = FontWeight.SemiBold,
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
            .size(KcpDimensions.minimumTouchTarget)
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
            modifier = Modifier.size(20.dp),
        )
    }
}
