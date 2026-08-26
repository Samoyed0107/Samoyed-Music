package com.kugouconcept.pad.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpIconGraphic
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.playback.PlayerUiState
import kotlin.math.abs

@Composable
fun ImmersiveLyricsScreen(
    playerState: PlayerUiState,
    favoriteState: FakeFavoriteUiState,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val song = playerState.currentSong
    val palette = song?.let(::playerPaletteFor)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(KcpTheme.colors.background),
    ) {
        if (palette != null) {
            PlayerAmbientBackground(
                palette = palette,
                modifier = Modifier.fillMaxSize(),
            )
        }

        KcpPage {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isNarrow = maxWidth < KcpDimensions.mediumWindowWidth
                val isCompactHeight = maxHeight < 640.dp
                val verticalPadding = if (isCompactHeight) KcpSpacing.sm else KcpSpacing.xl

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = verticalPadding),
                ) {
                    ImmersiveLyricsHeader(
                        song = song,
                        isCompact = isNarrow || isCompactHeight,
                        onBack = onBack,
                        onMore = onMore,
                    )

                    if (song == null) {
                        EmptyImmersiveLyrics(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    } else {
                        val lyricSelection = FakeLyricsData.forSong(song.id)
                            .selectionAt(playerState.currentPositionMs)

                        ImmersiveLyricBody(
                            selection = lyricSelection,
                            visibleLineCount = if (isNarrow || isCompactHeight) 5 else 7,
                            isNarrow = isNarrow,
                            isCompactHeight = isCompactHeight,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )

                        StandardPlayerProgress(state = playerState)
                        Spacer(
                            modifier = Modifier.height(
                                if (isCompactHeight) KcpSpacing.xxs else KcpSpacing.md,
                            ),
                        )
                        StandardPlayerControls(
                            state = playerState,
                            isFavorite = favoriteState.isFavorite(song.id),
                            onRepeat = onRepeat,
                            onPrevious = onPrevious,
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            onFavorite = { favoriteState.toggle(song.id) },
                            onQueue = onQueue,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImmersiveLyricsHeader(
    song: Song?,
    isCompact: Boolean,
    onBack: () -> Unit,
    onMore: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerTopAction(
            graphic = KcpIconGraphic.Back,
            contentDescription = "返回标准播放器",
            onClick = onBack,
        )

        if (song != null) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = if (isCompact) KcpSpacing.md else KcpSpacing.xxl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StandardPlayerArtwork(
                    song = song,
                    size = if (isCompact) 48.dp else 64.dp,
                )
                Spacer(modifier = Modifier.size(if (isCompact) KcpSpacing.sm else KcpSpacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                    ) {
                        Text(
                            text = song.title,
                            style = if (isCompact) {
                                MaterialTheme.typography.titleLarge
                            } else {
                                MaterialTheme.typography.headlineMedium
                            },
                            color = KcpTheme.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        QualityBadge(song.quality)
                    }
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        PlayerTopAction(
            graphic = KcpIconGraphic.More,
            contentDescription = "更多",
            onClick = onMore,
        )
    }
}

@Composable
private fun ImmersiveLyricBody(
    selection: LyricPreview,
    visibleLineCount: Int,
    isNarrow: Boolean,
    isCompactHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val visibleIndices = lyricWindowIndices(
        totalLineCount = selection.lines.size,
        currentLineIndex = selection.currentLineIndex,
        maximumVisibleLines = visibleLineCount,
    )

    Column(
        modifier = modifier.padding(
            horizontal = if (isNarrow) KcpSpacing.sm else KcpSpacing.huge,
            vertical = if (isCompactHeight) KcpSpacing.xs else KcpSpacing.lg,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        visibleIndices.forEach { index ->
            val line = selection.lines[index]
            val distance = abs(index - selection.currentLineIndex)
            val isCurrent = distance == 0
            val lineColor = if (isCurrent) {
                KcpTheme.colors.textPrimary
            } else {
                KcpTheme.colors.textSecondary.copy(
                    alpha = when (distance) {
                        1 -> 0.72f
                        2 -> 0.50f
                        3 -> 0.34f
                        4 -> 0.24f
                        5 -> 0.17f
                        else -> 0.12f
                    },
                )
            }

            Text(
                text = line.text,
                style = if (isCurrent) {
                    KcpTheme.lyricTypography.currentLine.copy(
                        fontSize = when {
                            isNarrow -> 30.sp
                            isCompactHeight -> 36.sp
                            else -> 42.sp
                        },
                        lineHeight = when {
                            isNarrow -> 38.sp
                            isCompactHeight -> 44.sp
                            else -> 54.sp
                        },
                    )
                } else {
                    KcpTheme.lyricTypography.surroundingLine.copy(
                        fontSize = when {
                            isNarrow -> 17.sp
                            isCompactHeight -> 19.sp
                            else -> 22.sp
                        },
                        lineHeight = when {
                            isNarrow -> 23.sp
                            isCompactHeight -> 26.sp
                            else -> 30.sp
                        },
                    )
                },
                color = lineColor,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = if (isCurrent) KcpSpacing.xs else KcpSpacing.xxs),
            )

            line.translation?.let { translation ->
                Text(
                    text = translation,
                    style = KcpTheme.lyricTypography.translation.copy(
                        fontSize = if (isNarrow) 13.sp else 15.sp,
                        lineHeight = if (isNarrow) 18.sp else 21.sp,
                    ),
                    color = lineColor.copy(
                        alpha = lineColor.alpha * if (isCurrent) 0.64f else 0.58f,
                    ),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun EmptyImmersiveLyrics(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = "暂无正在播放的歌曲",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

internal fun lyricWindowIndices(
    totalLineCount: Int,
    currentLineIndex: Int,
    maximumVisibleLines: Int,
): IntRange {
    require(totalLineCount > 0) { "Lyrics must contain at least one line" }
    require(currentLineIndex in 0 until totalLineCount) { "Current lyric line must be in range" }
    require(maximumVisibleLines > 0) { "Visible lyric count must be positive" }

    val visibleCount = minOf(totalLineCount, maximumVisibleLines)
    val preferredStart = currentLineIndex - visibleCount / 2
    val start = preferredStart.coerceIn(0, totalLineCount - visibleCount)
    return start until start + visibleCount
}
