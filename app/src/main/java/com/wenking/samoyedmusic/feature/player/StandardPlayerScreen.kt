package com.wenking.samoyedmusic.feature.player

import android.content.res.Configuration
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
    lyricsDisplayCapabilities: LyricsDisplayCapabilities = LyricsDisplayCapabilities(),
    lyricsDisplayMode: LyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit = {},
    onLyricPlay: (Long) -> Unit = onSeek,
) {
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val isPhone = configuration.smallestScreenWidthDp < 600
    if (isPhone) {
        com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativePlayerScreen(
            surface = PlayerSurface.Standard,
            playerState = playerState,
            lyricsState = lyricsState,
            lyricsDisplayCapabilities = lyricsDisplayCapabilities,
            lyricsDisplayMode = lyricsDisplayMode,
            onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
            favoriteMembership = favoriteMembership,
            isFavoriteActionEnabled = isFavoriteActionEnabled,
            onFavorite = onFavorite,
            lyricTypography = lyricTypography,
            onBack = onBack,
            onDismissPlayer = onDismissPlayer,
            onMore = onMore,
            onArtistClick = onArtistClick,
            commentsEnabled = commentsEnabled,
            onComments = onComments,
            onLyrics = onLyrics,
            onPlayPause = onPlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onRepeat = onRepeat,
            onSeek = onSeek,
            onQueue = onQueue,
            modifier = modifier,
            onLyricPlay = onLyricPlay,
        )
        return
    }

    val canonicalSong = playerState.currentSong
    val song = playerState.currentPresentation
    val metadata = playerMetadataPresentation(playerState)
    val palette = song?.let(::playerPaletteFor)

    Box(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer)
            .background(Color(0xFFEEF4FB)),
    ) {
        if (palette != null) {
            PlayerAmbientBackground(
                palette = palette,
                modifier = Modifier.fillMaxSize(),
            )
        }

        KcpPage(modifier = Modifier.safeDrawingPadding()) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                val layoutMode = playerLayoutMode(availableWidth.value)
                val isNarrow = layoutMode == PlayerLayoutMode.Stacked
                val isPortraitPad = configuration.orientation == Configuration.ORIENTATION_PORTRAIT ||
                    (maxHeight > maxWidth && configuration.orientation != Configuration.ORIENTATION_LANDSCAPE)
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
                        wide = !isNarrow,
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
                        val paneGap = if (isNarrow) KcpSpacing.md else KcpSpacing.xxl

                        PlayerMainContent(
                            song = song,
                            metadata = requireNotNull(metadata),
                            artworkSize = artworkSize,
                            lyricsState = lyricsState,
                            playbackPositionMs = playerState.currentPositionMs,
                            playbackIsPlaying = playerState.isPlaying,
                            previewLineCount = standardLyricPreviewLineCount(layoutMode, availableHeight.value),
                            lyricTypography = lyricTypography,
                            isNarrow = isNarrow,
                            onArtistClick = onArtistClick,
                            onLyrics = onLyrics,
                            onSeek = onSeek,
                            onLyricPlay = onLyricPlay,
                            paneGap = paneGap,
                            lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                            lyricsDisplayMode = lyricsDisplayMode,
                            onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )

                        StandardPlayerProgress(
                            state = playerState,
                            onSeek = onSeek,
                            stackedTimeLabels = isPortraitPad,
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
    wide: Boolean,
) {
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }
    Row(
        modifier = Modifier.fillMaxWidth().height(52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        PlayerTopAction(
            graphic = KcpIconGraphic.Back,
            contentDescription = "返回",
            onClick = onBack,
            buttonSize = if (wide) 40.dp else 52.dp,
            useDismissIcon = true,
            modifier = if (wide) Modifier.offset(x = (-28).dp) else Modifier,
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
            buttonSize = if (wide) 40.dp else 52.dp,
            modifier = Modifier.offset(x = if (wide) (-8).dp else 0.dp).onGloballyPositioned { coordinates ->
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
    playbackIsPlaying: Boolean,
    previewLineCount: Int,
    lyricTypography: PageLyricsTypographyPreference,
    isNarrow: Boolean,
    onArtistClick: (ArtistRef) -> Unit,
    onLyrics: () -> Unit,
    onSeek: (Long) -> Unit,
    onLyricPlay: (Long) -> Unit,
    paneGap: Dp,
    modifier: Modifier = Modifier,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities = LyricsDisplayCapabilities(),
    lyricsDisplayMode: LyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit = {},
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
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(paneGap),
        ) {
            PlayerIdentity(
                song = song,
                metadata = metadata,
                artworkSize = artworkSize,
                isNarrow = false,
                onArtistClick = onArtistClick,
                modifier = Modifier.weight(0.50f).padding(start = 32.dp),
            )
            PlayerLyricsBody(
                state = lyricsState,
                playbackPositionMs = playbackPositionMs,
                playbackIsPlaying = playbackIsPlaying,
                visibleLineCount = 5,
                isNarrow = false,
                lyricTypography = lyricTypography,
                onSeek = onSeek,
                onLyricPlay = onLyricPlay,
                isStandardPlayer = true,
                onOrdinaryTap = onLyrics,
                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                lyricsDisplayMode = lyricsDisplayMode,
                onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                // G04 Golden: a clean lyrics lane, no artificial vertical divider.
                modifier = Modifier.weight(0.50f).padding(start = 38.dp, top = 28.dp),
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
        verticalArrangement = if (isNarrow) Arrangement.Center else Arrangement.Top,
    ) {
        if (isNarrow) {
            StandardPlayerArtwork(
                song = song,
                size = artworkSize,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        } else {
            // Figma G04: translucent vinyl peeks out from behind the actual cover.
            // The disc is a visual layer only; it never replaces real artwork.
            Box(modifier = Modifier.width(artworkSize * 1.25f).height(artworkSize)) {
                Box(
                    modifier = Modifier
                        .offset(x = artworkSize * 0.26f, y = artworkSize * 0.035f)
                        .size(artworkSize * 0.93f)
                        .shadow(12.dp, CircleShape, ambientColor = Color(0x331AA6F2))
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0x5933BFF2), Color(0x1A1AA6F2), Color(0x47FFFFFF)),
                            ),
                        )
                        .border(1.dp, Color(0x5933BFF2), CircleShape),
                )
                StandardPlayerArtwork(song = song, size = artworkSize, cornerRadius = 8.dp)
            }
        }
        Spacer(modifier = Modifier.height(if (isNarrow) KcpSpacing.md else KcpSpacing.lg))
        if (!isNarrow) {
            Text(
                text = metadata.title,
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp),
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = standardPlayerArtistAlbumText(song, artistTarget, onArtistClick),
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                HighestKnownQualityBadge(metadata.highestKnownQuality)
                RuntimeResolvedQualityBadge(metadata.runtimeResolvedQuality)
                metadata.vipLabel?.let { vipLabel ->
                    PlayerBadge(
                        text = vipLabel,
                        background = Color(0xE5FEF08A),
                        foreground = Color(0xFF713F12),
                        border = BorderStroke(1.dp, Color(0xFFEAB308)),
                    )
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                Text(
                    text = metadata.title,
                    style = MaterialTheme.typography.titleLarge,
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
            background = Color(0xCCF0F9FF),
            foreground = Color(0xFF0284C7),
            border = BorderStroke(1.dp, Color(0xFF37B8EC)),
        )
    }
}

@Composable
private fun RuntimeResolvedQualityBadge(quality: AudioQuality?) {
    playerRuntimeResolvedQualityBadgeLabel(quality)?.let { label ->
        PlayerBadge(
            text = label,
            background = Color(0xCCF0F9FF),
            foreground = Color(0xFF0284C7),
            border = BorderStroke(1.dp, Color(0xFF37B8EC)),
        )
    }
}

@Composable
internal fun QualityBadge(quality: AudioQuality) {
    val label = playerQualityBadgeLabel(quality)
    if (label != null) {
        PlayerBadge(
            text = label,
            background = Color(0xCCF0F9FF),
            foreground = Color(0xFF0284C7),
            border = BorderStroke(1.dp, Color(0xFF37B8EC)),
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
    border: BorderStroke? = null,
) {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
        color = background,
        border = border,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
            ),
            color = foreground,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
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
                line.romanization?.let { romanization ->
                    Text(
                        text = romanization,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = if (isCurrent) 12.sp else 10.sp),
                        color = if (isCurrent) Color(0xFF00A8FF) else Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                line.translation?.let { translation ->
                    Text(
                        text = translation,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = if (isCurrent) 12.sp else 10.sp),
                        color = if (isCurrent) Color(0xFF334155) else Color(0xFF64748B),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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
    // G04 Golden cover is ~816/2560 of the full window width; the player
    // content lane removes page padding, so its ratio is slightly higher.
    val widthFraction = if (isNarrow) 0.48f else 0.36f
    val heightFraction = when {
        isNarrow && height < 720.dp -> 0.27f
        isNarrow -> 0.38f
        height < 640.dp -> 0.44f
        else -> 0.54f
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
