package com.wenking.samoyedmusic.feature.player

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataAlbumLabel
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.roundToInt

@Composable
fun StandardPlayerScreen(
    playerState: PlayerUiState,
    lyricsState: PlayerLyricsLoadState,
    favoriteMembership: (Song) -> AccountFavoriteMembership,
    isFavoriteActionEnabled: (Song) -> Boolean,
    onFavorite: (Song) -> Unit,
    lyricTypography: PageLyricsTypographyPreference,
    onBack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    commentsEnabled: Boolean,
    onComments: () -> Unit,
    onLyrics: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canonicalSong = playerState.currentSong
    val song = playerState.currentPresentation
    val metadata = playerMetadataPresentation(playerState)
    val palette = song?.let(::playerPaletteFor)

    Box(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer)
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
                val layoutMode = playerLayoutMode(availableWidth.value)
                val isNarrow = layoutMode == PlayerLayoutMode.Stacked
                val isCompactHeight = availableHeight < 720.dp
                val verticalPadding = if (availableHeight < 640.dp) KcpSpacing.md else KcpSpacing.xl

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = verticalPadding),
                ) {
                    PlayerHeader(
                        onBack = onBack,
                        onDismissPlayer = onDismissPlayer,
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
                            metadata = requireNotNull(metadata),
                            artworkSize = artworkSize,
                            lyricsState = lyricsState,
                            playbackPositionMs = playerState.currentPositionMs,
                            previewLineCount = standardLyricPreviewLineCount(layoutMode, availableHeight.value),
                            lyricTypography = lyricTypography,
                            isNarrow = isNarrow,
                            onArtistClick = onArtistClick,
                            onLyrics = onLyrics,
                            onSeek = onSeek,
                            paneGap = paneGap,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )

                        StandardPlayerProgress(
                            state = playerState,
                            onSeek = onSeek,
                            modifier = Modifier.padding(top = KcpSpacing.sm),
                        )
                        Spacer(modifier = Modifier.height(if (isNarrow) KcpSpacing.xs else KcpSpacing.md))
                        PlayerPrimaryAndSecondaryControls(
                            state = playerState,
                            favoriteMembership = canonicalSong?.let(favoriteMembership) ?: AccountFavoriteMembership.Unknown,
                            favoriteEnabled = canonicalSong?.let(isFavoriteActionEnabled) == true,
                            commentsEnabled = commentsEnabled,
                            onRepeat = onRepeat,
                            onPrevious = onPrevious,
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            onFavorite = { canonicalSong?.let(onFavorite) },
                            onQueue = onQueue,
                            onComments = onComments,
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
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
) {
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }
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
        SafePlayerDismissHandle(
            onDismiss = onDismissPlayer,
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 320.dp),
        )
        PlayerTopAction(
            graphic = KcpIconGraphic.More,
            contentDescription = "更多",
            onClick = { moreAnchor?.let(onMore) },
            modifier = Modifier.onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                moreAnchor = SongOverflowAnchor(
                    left = bounds.left.roundToInt(),
                    top = bounds.top.roundToInt(),
                    right = bounds.right.roundToInt(),
                    bottom = bounds.bottom.roundToInt(),
                )
            },
        )
    }
}

@Composable
private fun PlayerMainContent(
    song: PlaybackPresentation,
    metadata: PlayerMetadataPresentation,
    artworkSize: Dp,
    lyricsState: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    previewLineCount: Int,
    lyricTypography: PageLyricsTypographyPreference,
    isNarrow: Boolean,
    onArtistClick: (ArtistRef) -> Unit,
    onLyrics: () -> Unit,
    onSeek: (Long) -> Unit,
    paneGap: Dp,
    modifier: Modifier = Modifier,
) {
    if (isNarrow) {
        Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            PlayerIdentity(
                song = song,
                metadata = metadata,
                artworkSize = artworkSize,
                isNarrow = true,
                onArtistClick = onArtistClick,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(KcpSpacing.md))
            val content = (lyricsState as? PlayerLyricsLoadState.Content)?.lyrics
            if (content != null) {
                LyricPreviewPane(
                    preview = content.standardPreview(playbackPositionMs, previewLineCount),
                    lyricTypography = lyricTypography,
                    isNarrow = true,
                    onClick = onLyrics,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LyricStatusPane(
                    message = checkNotNull(standardLyricsPresentationMessage(lyricsState)),
                    lyricTypography = lyricTypography,
                    onClick = onLyrics,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    } else {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(paneGap),
        ) {
            PlayerIdentity(
                song = song,
                metadata = metadata,
                artworkSize = artworkSize,
                isNarrow = false,
                onArtistClick = onArtistClick,
                modifier = Modifier.weight(0.48f),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight(0.72f)
                    .background(KcpTheme.colors.divider),
            )
            PlayerLyricsBody(
                state = lyricsState,
                playbackPositionMs = playbackPositionMs,
                visibleLineCount = 5,
                isNarrow = false,
                lyricTypography = lyricTypography,
                onSeek = onSeek,
                isStandardPlayer = true,
                onOrdinaryTap = onLyrics,
                modifier = Modifier.weight(0.52f),
            )
        }
    }
}

internal fun standardLyricsPresentationMessage(state: PlayerLyricsLoadState): String? = state.presentationMessage()

@Composable
private fun LyricStatusPane(
    message: String,
    lyricTypography: PageLyricsTypographyPreference,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clickable(role = Role.Button, onClickLabel = "打开沉浸歌词", onClick = onClick)
            .padding(horizontal = KcpSpacing.sm),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = KcpTheme.lyricTypography.surroundingLine
                .copy(fontSize = 16.sp)
                .withPageLyricsTypography(lyricTypography),
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun PlayerIdentity(
    song: PlaybackPresentation,
    metadata: PlayerMetadataPresentation,
    artworkSize: Dp,
    isNarrow: Boolean,
    onArtistClick: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val artistTarget = standardPlayerArtistTarget(song)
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
                text = metadata.title,
                style = if (isNarrow) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            HighestKnownQualityBadge(metadata.highestKnownQuality)
            RuntimeResolvedQualityBadge(metadata.runtimeResolvedQuality)
            metadata.vipLabel?.let { vipLabel ->
                PlayerBadge(
                    text = vipLabel,
                    background = Color(0xFFFFE9C8),
                    foreground = Color(0xFFB66E18),
                )
            }
        }
        Spacer(modifier = Modifier.height(KcpSpacing.xs))
        Text(
            text = standardPlayerArtistAlbumText(song, artistTarget, onArtistClick),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun standardPlayerArtistAlbumText(
    song: PlaybackPresentation,
    artistTarget: ArtistRef?,
    onArtistClick: (ArtistRef) -> Unit,
) = buildAnnotatedString {
    if (artistTarget != null) {
        withLink(
            LinkAnnotation.Clickable(
                tag = "standard_player_artist",
                styles = null,
                linkInteractionListener = { onArtistClick(artistTarget) },
            ),
        ) {
            append(metadataArtistLabel(song.artist))
        }
    } else {
        append(metadataArtistLabel(song.artist))
    }
    metadataAlbumLabel(song.album)?.let { album ->
        append("  ·  ")
        append(album)
    }
}

internal fun standardPlayerArtistTarget(song: PlaybackPresentation): ArtistRef? {
    val artistRef = song.artistRef ?: return null
    val catalogRef = RemoteCatalogRef.parseCanonicalId(artistRef.id) ?: return null
    return artistRef.takeIf {
        catalogRef.provider == RemoteCatalogProvider.Kugou &&
            catalogRef.entityKind == RemoteCatalogEntityKind.Artist
    }
}

@Composable
private fun HighestKnownQualityBadge(quality: AudioQuality) {
    playerHighestKnownQualityBadgeLabel(quality)?.let { label ->
        PlayerBadge(
            text = label,
            background = KcpTheme.colors.accentSoft,
            foreground = KcpTheme.colors.accent,
        )
    }
}

@Composable
private fun RuntimeResolvedQualityBadge(quality: AudioQuality?) {
    playerRuntimeResolvedQualityBadgeLabel(quality)?.let { label ->
        PlayerBadge(
            text = label,
            background = KcpTheme.colors.glassStrong,
            foreground = KcpTheme.colors.textPrimary,
        )
    }
}

@Composable
internal fun QualityBadge(quality: AudioQuality) {
    val label = playerQualityBadgeLabel(quality)
    if (label != null) {
        PlayerBadge(
            text = label,
            background = KcpTheme.colors.accentSoft,
            foreground = KcpTheme.colors.accent,
        )
    }
}

internal fun playerQualityBadgeLabel(quality: AudioQuality): String? = when (quality) {
    AudioQuality.Standard -> null
    AudioQuality.HighQuality -> "HQ"
    AudioQuality.SuperQuality -> "SQ"
    AudioQuality.HiRes -> "Hi-Res"
    AudioQuality.Unknown -> null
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
    preview: LyricPresentation,
    lyricTypography: PageLyricsTypographyPreference,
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
        if (preview.lines.isEmpty()) {
            Text(
                text = "暂无歌词",
                style = KcpTheme.lyricTypography.surroundingLine
                    .copy(fontSize = if (isNarrow) 16.sp else 18.sp)
                    .withPageLyricsTypography(lyricTypography),
                color = KcpTheme.colors.textSecondary,
            )
        } else {
            preview.lines.forEachIndexed { index, line ->
                val currentIndex = preview.currentLineIndex
                val distance = currentIndex?.let { kotlin.math.abs(index - it) }
                val isCurrent = distance == 0
                Text(
                    text = line.text,
                    style = (if (isCurrent) {
                        KcpTheme.lyricTypography.currentLine.copy(
                            fontSize = if (isNarrow) 20.sp else 24.sp,
                            lineHeight = if (isNarrow) 28.sp else 34.sp,
                        )
                    } else {
                        KcpTheme.lyricTypography.surroundingLine.copy(
                            fontSize = if (isNarrow) 14.sp else 17.sp,
                            lineHeight = if (isNarrow) 21.sp else 25.sp,
                        )
                    }).withPageLyricsTypography(lyricTypography),
                    color = if (isCurrent) {
                        KcpTheme.colors.textPrimary
                    } else {
                        KcpTheme.colors.textSecondary.copy(
                            alpha = when (distance) {
                                1 -> 0.70f
                                null -> 0.72f
                                else -> 0.42f
                            },
                        )
                    },
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = if (isNarrow) KcpSpacing.xxs else KcpSpacing.xs),
                )
            }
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
    val widthFraction = if (isNarrow) 0.48f else 0.34f
    val heightFraction = when {
        isNarrow && height < 720.dp -> 0.27f
        isNarrow -> 0.38f
        height < 640.dp -> 0.44f
        else -> 0.50f
    }
    return minOf(
        width * widthFraction,
        height * heightFraction,
        430.dp,
    ).coerceAtLeast(156.dp)
}

internal fun standardPlayerArtistTarget(song: Song): ArtistRef? = standardPlayerArtistTarget(PlaybackPresentation.from(song))
internal fun standardPlayerArtistAlbumText(song: Song, artistTarget: ArtistRef?, onArtistClick: (ArtistRef) -> Unit) =
    standardPlayerArtistAlbumText(PlaybackPresentation.from(song), artistTarget, onArtistClick)
