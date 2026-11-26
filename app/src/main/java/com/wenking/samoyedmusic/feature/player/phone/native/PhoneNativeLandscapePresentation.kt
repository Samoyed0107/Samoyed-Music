package com.wenking.samoyedmusic.feature.player.phone.nativeui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PlayerSurface
import com.wenking.samoyedmusic.feature.player.StableKaraokeText
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.player.presentationMessage
import com.wenking.samoyedmusic.feature.player.rememberKaraokeFramePosition
import com.wenking.samoyedmusic.feature.player.withPageLyricsTypography
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.roundToInt

/**
 * Stage C — PHONE-E: Single Authoritative Native Player Landscape Screen.
 * Authoritative Figma Frame: 1259:6207 (852x393).
 *
 * Implements:
 * 1. Single authoritative landscape artboard for both Standard and Immersive entry points.
 * 2. Left side: 280x280 (or height-constrained) Artwork Cover with dual drop shadows.
 * 3. Right column:
 *    - Track info: Title 18sp Bold (#111827), Artist 13sp Medium (#64748B) with Back/More actions.
 *    - Lyrics section: 3-line centered preview with mutual exclusion 音/译 capsule.
 *    - Progress bar: 20dp row with 01:23 / 04:30 timestamps, cyan active track, and glowing thumb.
 *    - Integrated transport controls: Favorite (40dp), Previous (44dp), Play/Pause (58dp glowing),
 *      Next (44dp), Queue (40dp).
 * 4. Height-constrained safeguards: Ensures no controls are clipped or hidden on <=393dp displays.
 */
@Composable
fun PhoneNativeLandscapePresentation(
    playerState: PlayerUiState,
    lyricsState: PlayerLyricsLoadState,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities,
    lyricsDisplayMode: LyricsDisplayMode,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit,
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
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onLyricPlay: (Long) -> Unit = onSeek,
    surface: PlayerSurface = PlayerSurface.ImmersiveLyrics,
) {
    val song = playerState.currentPresentation
    val canonicalSong = playerState.currentSong
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }

    PhoneNativeBackground(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            val availableWidth = maxWidth
            val availableHeight = maxHeight
            val maxCoverFromHeight = (availableHeight.value - 24f).coerceAtLeast(140f)
            val maxCoverFromWidth = (availableWidth.value * 0.34f).coerceAtLeast(140f)
            val coverSize = minOf(280f, maxCoverFromHeight, maxCoverFromWidth).dp
            val horizontalGap = if (availableWidth < 720.dp) 20.dp else 28.dp

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 64.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(horizontalGap),
            ) {
                // 1. Left Artwork Cover (Figma 1259:6208)
                Box(
                    modifier = Modifier.fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    PhoneNativeArtwork(
                        song = song,
                        size = coverSize,
                        cornerRadius = 20.dp,
                    )
                }

                // 2. Right Content Column (Figma 1259:6210)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // 2.1 Track Info Header (kept clear of top-right More chrome)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 48.dp),
                    ) {
                        Text(
                            text = metadataTitleLabel(song?.title),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                            ),
                            color = PhoneNativeTokens.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val artistRef = song?.artistRef
                        Text(
                            text = metadataArtistLabel(song?.artist),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                            ),
                            color = PhoneNativeTokens.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (artistRef != null) {
                                Modifier.clickable(role = Role.Button, onClickLabel = "查看歌手") {
                                    onArtistClick(artistRef)
                                }
                            } else {
                                Modifier
                            },
                        )
                    }

                    // 2.2 Lyrics Preview Section with Mutual Exclusion Capsule (Figma 1259:6288)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            PhoneLandscapeLyricsPreview(
                                lyricsState = lyricsState,
                                playbackPositionMs = playerState.currentPositionMs,
                                playbackIsPlaying = playerState.isPlaying,
                                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                                lyricsDisplayMode = lyricsDisplayMode,
                                lyricTypography = lyricTypography,
                                onSeek = onLyricPlay,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (lyricsDisplayCapabilities.translation || lyricsDisplayCapabilities.romanization) {
                            Spacer(modifier = Modifier.width(12.dp))
                            PhoneNativeLyricsControlCapsule(
                                capabilities = lyricsDisplayCapabilities,
                                currentMode = lyricsDisplayMode,
                                onToggle = onToggleLyricsDisplayMode,
                            )
                        }
                    }

                    // 2.3 Progress Bar Row (Figma 1259:6299) — remains inline landscape layout
                    PhoneNativeProgressBar(
                        state = playerState,
                        onSeek = onSeek,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // 2.4 Transport Controls Row with Favorite & Queue (Figma 1259:6312)
                    PhoneLandscapeTransportRow(
                        state = playerState,
                        canonicalSong = canonicalSong,
                        favoriteMembership = favoriteMembership,
                        isFavoriteActionEnabled = isFavoriteActionEnabled,
                        onFavorite = onFavorite,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onQueue = onQueue,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Independent Top-Level Chrome Row: Back at Top-Left, More at Top-Right, same center Y
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhoneLandscapeTopButton(
                    onClick = onBack,
                    contentDescription = "返回",
                ) {
                    if (surface == PlayerSurface.Standard) {
                        Icon(
                            painter = painterResource(R.drawable.ic_native_back_dismiss),
                            contentDescription = null,
                            tint = PhoneNativeTokens.IconForeground,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Canvas(modifier = Modifier.size(18.dp)) {
                            val w = size.width
                            val h = size.height
                            val stroke = 2.4.dp.toPx()
                            drawLine(
                                color = PhoneNativeTokens.IconForeground,
                                start = Offset(w * 0.65f, h * 0.20f),
                                end = Offset(w * 0.35f, h * 0.50f),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = PhoneNativeTokens.IconForeground,
                                start = Offset(w * 0.35f, h * 0.50f),
                                end = Offset(w * 0.65f, h * 0.80f),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }

                PhoneLandscapeTopButton(
                    onClick = { moreAnchor?.let(onMore) },
                    contentDescription = "更多",
                    modifier = Modifier.onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInWindow()
                        moreAnchor = SongOverflowAnchor(
                            bounds.left.roundToInt(),
                            bounds.top.roundToInt(),
                            bounds.right.roundToInt(),
                            bounds.bottom.roundToInt(),
                        )
                    },
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_native_more),
                        contentDescription = null,
                        tint = PhoneNativeTokens.IconForeground,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneLandscapeTopButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .size(44.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = interactionSource,
            translucentOverlay = true,
            modifier = Modifier.size(38.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/**
 * 3-Line Centered Lyric Preview for Landscape Mode.
 */
@Composable
private fun PhoneLandscapeLyricsPreview(
    lyricsState: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    playbackIsPlaying: Boolean,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities,
    lyricsDisplayMode: LyricsDisplayMode,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val content = (lyricsState as? PlayerLyricsLoadState.Content)?.lyrics
    when (content) {
        is LyricsContent.Timed -> {
            val framePosition = rememberKaraokeFramePosition(playbackPositionMs, playbackIsPlaying, content)
            val currentLineIndex = content.currentLineIndex(playbackPositionMs)
            val previousLine = content.lines.getOrNull(currentLineIndex - 1)
            val currentLine = content.lines.getOrNull(currentLineIndex)
            val nextLine = content.lines.getOrNull(currentLineIndex + 1)

            val showPhonetic = lyricsDisplayMode == LyricsDisplayMode.ROMANIZATION && lyricsDisplayCapabilities.romanization
            val showTranslation = lyricsDisplayMode == LyricsDisplayMode.TRANSLATION && lyricsDisplayCapabilities.translation

            Column(
                modifier = modifier,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // Line - 1
                Text(
                    text = previousLine?.text ?: " ",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal,
                    ),
                    color = PhoneNativeTokens.TextInactiveLyric,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = previousLine != null) {
                            previousLine?.let { onSeek(it.startPositionMs) }
                        },
                )

                Spacer(modifier = Modifier.height(4.dp))

                // Current Line (Active)
                if (currentLine != null) {
                    val activeStyle = KcpTheme.lyricTypography.currentLine.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold,
                    ).withPageLyricsTypography(lyricTypography)

                    if (currentLine.words.isNotEmpty()) {
                        StableKaraokeText(
                            words = currentLine.words,
                            lineStartMs = currentLine.startPositionMs,
                            framePosition = framePosition,
                            activeColor = PhoneNativeTokens.AccentCyan,
                            inactiveColor = Color(0xFF8A9CAD),
                            textStyle = activeStyle,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            text = currentLine.text,
                            style = activeStyle,
                            color = PhoneNativeTokens.AccentCyan,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (showPhonetic) {
                        currentLine.romanization?.let { romanization ->
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = romanization,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Normal,
                                ),
                                color = PhoneNativeTokens.AccentCyan.copy(alpha = 0.9f),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    if (showTranslation) {
                        currentLine.translation?.let { translation ->
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = translation,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Normal,
                                ),
                                color = PhoneNativeTokens.TextSecondary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                } else {
                    Text(
                        text = "暂无歌词",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = PhoneNativeTokens.TextInactiveLyric,
                        textAlign = TextAlign.Center,
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Line + 1
                Text(
                    text = nextLine?.text ?: " ",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal,
                    ),
                    color = PhoneNativeTokens.TextInactiveLyric,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = nextLine != null) {
                            nextLine?.let { onSeek(it.startPositionMs) }
                        },
                )
            }
        }
        is LyricsContent.PlainText -> {
            Text(
                text = content.lines.firstOrNull() ?: "纯文本歌词",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = PhoneNativeTokens.TextSecondary,
                textAlign = TextAlign.Center,
                modifier = modifier,
            )
        }
        else -> {
            val message = lyricsState.presentationMessage() ?: "暂无歌词"
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = PhoneNativeTokens.TextInactiveLyric,
                textAlign = TextAlign.Center,
                modifier = modifier,
            )
        }
    }
}

/**
 * Landscape Integrated 5-Control Transport Row (Figma 1259:6312).
 * Contains: Favorite (40dp), Previous (44dp), Play/Pause (58dp glowing), Next (44dp), Queue (40dp).
 */
@Composable
private fun PhoneLandscapeTransportRow(
    state: PlayerUiState,
    canonicalSong: Song?,
    favoriteMembership: (Song) -> AccountFavoriteMembership,
    isFavoriteActionEnabled: (Song) -> Boolean,
    onFavorite: (Song) -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPlaying = state.isPlaying
    val membership = canonicalSong?.let(favoriteMembership) ?: AccountFavoriteMembership.Unknown
    val favoriteEnabled = canonicalSong?.let(isFavoriteActionEnabled) == true
    val isFavorite = membership == AccountFavoriteMembership.Favorite ||
        membership == AccountFavoriteMembership.PendingFavorite

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceAround,
    ) {
        // 1. Favorite (40dp) - static ON/OFF state (no favorite animation)
        val favInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = favInteraction,
            translucentOverlay = true,
            modifier = Modifier
                .size(40.dp)
                .alpha(if (favoriteEnabled) 1f else 0.38f),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = { canonicalSong?.let(onFavorite) },
                enabled = favoriteEnabled,
                interactionSource = favInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = if (isFavorite) "取消收藏" else "收藏"
                        selected = isFavorite
                    },
            ) {
                Icon(
                    painter = painterResource(
                        if (isFavorite) R.drawable.ic_native_favorite_filled else R.drawable.ic_native_favorite_outline,
                    ),
                    contentDescription = null,
                    tint = if (isFavorite) PhoneNativeTokens.FavoritePink else PhoneNativeTokens.IconForeground,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // 2. Previous (44dp)
        val prevInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.PlayerSecondaryCircle,
            interactionSource = prevInteraction,
            translucentOverlay = true,
            modifier = Modifier
                .size(44.dp)
                .alpha(if (state.hasPrevious) 1f else 0.4f),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onPrevious,
                enabled = state.hasPrevious,
                interactionSource = prevInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "上一首" },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_native_previous),
                    contentDescription = null,
                    tint = PhoneNativeTokens.IconForeground,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 3. Play / Pause (58dp glowing)
        val playInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.PlayerPrimaryCircle,
            interactionSource = playInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(58.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onPlayPause,
                interactionSource = playInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = if (isPlaying) "暂停" else "播放" },
            ) {
                Icon(
                    painter = painterResource(
                        if (isPlaying) R.drawable.ic_native_pause else R.drawable.ic_native_play,
                    ),
                    contentDescription = null,
                    tint = PhoneNativeTokens.IconForeground,
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        // 4. Next (44dp)
        val nextInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.PlayerSecondaryCircle,
            interactionSource = nextInteraction,
            translucentOverlay = true,
            modifier = Modifier
                .size(44.dp)
                .alpha(if (state.hasNext) 1f else 0.4f),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onNext,
                enabled = state.hasNext,
                interactionSource = nextInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "下一首" },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_native_next),
                    contentDescription = null,
                    tint = PhoneNativeTokens.IconForeground,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 5. Queue (40dp)
        val queueInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = queueInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onQueue,
                interactionSource = queueInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "播放队列" },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_native_queue),
                    contentDescription = null,
                    tint = PhoneNativeTokens.IconForeground,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
