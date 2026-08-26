package com.kugouconcept.pad.feature.player

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpIconGraphic
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.PlaybackAccess
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun StandardPlayerScreen(
    playerState: PlayerUiState,
    favoriteState: FakeFavoriteUiState,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onLyrics: () -> Unit,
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
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                val isNarrow = availableWidth < KcpDimensions.mediumWindowWidth
                val verticalPadding = if (availableHeight < 640.dp) KcpSpacing.md else KcpSpacing.xl

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = verticalPadding),
                ) {
                    PlayerHeader(
                        onBack = onBack,
                        onMore = onMore,
                    )

                    if (song == null) {
                        EmptyPlayer(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    } else {
                        val artworkSize = calculateArtworkSize(
                            width = availableWidth,
                            height = availableHeight,
                            isNarrow = isNarrow,
                        )
                        val paneGap = if (isNarrow) KcpSpacing.md else KcpSpacing.giant

                        PlayerMainContent(
                            song = song,
                            artworkSize = artworkSize,
                            lyrics = FakeLyricsData.forSong(song.id)
                                .selectionAt(playerState.currentPositionMs),
                            isNarrow = isNarrow,
                            onLyrics = onLyrics,
                            paneGap = paneGap,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )

                        StandardPlayerProgress(
                            state = playerState,
                            modifier = Modifier.padding(top = KcpSpacing.sm),
                        )
                        Spacer(modifier = Modifier.height(if (isNarrow) KcpSpacing.xs else KcpSpacing.md))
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
private fun PlayerHeader(
    onBack: () -> Unit,
    onMore: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        PlayerTopAction(
            graphic = KcpIconGraphic.Back,
            contentDescription = "返回",
            onClick = onBack,
        )
        PlayerTopAction(
            graphic = KcpIconGraphic.More,
            contentDescription = "更多",
            onClick = onMore,
        )
    }
}

@Composable
private fun PlayerMainContent(
    song: Song,
    artworkSize: Dp,
    lyrics: LyricPreview,
    isNarrow: Boolean,
    onLyrics: () -> Unit,
    paneGap: Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(paneGap),
    ) {
        PlayerIdentity(
            song = song,
            artworkSize = artworkSize,
            isNarrow = isNarrow,
            modifier = Modifier.weight(if (isNarrow) 0.46f else 0.48f),
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight(if (isNarrow) 0.62f else 0.72f)
                .background(KcpTheme.colors.divider),
        )
        LyricPreviewPane(
            preview = lyrics,
            isNarrow = isNarrow,
            onClick = onLyrics,
            modifier = Modifier.weight(if (isNarrow) 0.54f else 0.52f),
        )
    }
}

@Composable
private fun PlayerIdentity(
    song: Song,
    artworkSize: Dp,
    isNarrow: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.Center,
    ) {
        StandardPlayerArtwork(
            song = song,
            size = artworkSize,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(modifier = Modifier.height(if (isNarrow) KcpSpacing.md else KcpSpacing.xl))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Text(
                text = song.title,
                style = if (isNarrow) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            QualityBadge(song.quality)
            if (song.playbackAccess is PlaybackAccess.VipRequired) {
                PlayerBadge(
                    text = "VIP",
                    background = Color(0xFFFFE9C8),
                    foreground = Color(0xFFB66E18),
                )
            }
        }
        Spacer(modifier = Modifier.height(KcpSpacing.xs))
        Text(
            text = listOfNotNull(song.artist, song.album).joinToString("  ·  "),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun QualityBadge(quality: AudioQuality) {
    val label = when (quality) {
        AudioQuality.Standard -> null
        AudioQuality.HighQuality -> "HQ"
        AudioQuality.SuperQuality -> "SQ"
        AudioQuality.HiRes -> "Hi-Res"
    }
    if (label != null) {
        PlayerBadge(
            text = label,
            background = KcpTheme.colors.accentSoft,
            foreground = KcpTheme.colors.accent,
        )
    }
}

@Composable
internal fun PlayerBadge(
    text: String,
    background: Color,
    foreground: Color,
) {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(KcpRadii.sm),
        color = background,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = foreground,
            modifier = Modifier.padding(horizontal = KcpSpacing.xs, vertical = KcpSpacing.xxs),
        )
    }
}

@Composable
private fun LyricPreviewPane(
    preview: LyricPreview,
    isNarrow: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clickable(
                role = Role.Button,
                onClickLabel = "打开沉浸歌词",
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                contentDescription = "歌词预览"
            }
            .padding(horizontal = if (isNarrow) KcpSpacing.sm else KcpSpacing.xl),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "歌词",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textSecondary,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(if (isNarrow) KcpSpacing.md else KcpSpacing.xxl))
        preview.lines.forEachIndexed { index, line ->
            val distance = kotlin.math.abs(index - preview.currentLineIndex)
            val isCurrent = distance == 0
            Text(
                text = line.text,
                style = if (isCurrent) {
                    KcpTheme.lyricTypography.currentLine.copy(
                        fontSize = if (isNarrow) 20.sp else 24.sp,
                        lineHeight = if (isNarrow) 28.sp else 34.sp,
                    )
                } else {
                    KcpTheme.lyricTypography.surroundingLine.copy(
                        fontSize = if (isNarrow) 14.sp else 17.sp,
                        lineHeight = if (isNarrow) 21.sp else 25.sp,
                    )
                },
                color = if (isCurrent) {
                    KcpTheme.colors.textPrimary
                } else {
                    KcpTheme.colors.textSecondary.copy(alpha = when (distance) {
                        1 -> 0.70f
                        else -> 0.42f
                    })
                },
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = if (isNarrow) KcpSpacing.xxs else KcpSpacing.xs),
            )
        }
    }
}

@Composable
private fun EmptyPlayer(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = "暂无正在播放的歌曲",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

private fun calculateArtworkSize(
    width: Dp,
    height: Dp,
    isNarrow: Boolean,
): Dp {
    val widthFraction = if (isNarrow) 0.31f else 0.34f
    val heightFraction = if (height < 640.dp) 0.44f else 0.50f
    return minOf(
        width * widthFraction,
        height * heightFraction,
        430.dp,
    ).coerceAtLeast(156.dp)
}
