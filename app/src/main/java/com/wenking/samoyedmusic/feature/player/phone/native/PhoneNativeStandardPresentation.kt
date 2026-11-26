package com.wenking.samoyedmusic.feature.player.phone.nativeui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PresentedLyricLine
import com.wenking.samoyedmusic.feature.player.LyricPresentation
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.player.presentationMessage
import com.wenking.samoyedmusic.feature.player.standardPreview
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.min

/**
 * Stage A — PHONE-D: Native Portrait Standard Player Screen.
 * Authoritative Figma Frame: 1210:6101 (393x852).
 *
 * Implements:
 * - Top back / title / artist / more actions.
 * - Authoritative 280x280 cover with dual drop shadows.
 * - 3-line centered lyric preview with rock-solid anchoring (no horizontal squeeze).
 * - Right floating action stack: mutual-exclusion 音/译 capsule + 36dp favorite button.
 * - Progress bar row with 4dp track and 14dp thumb.
 * - Transport controls (Previous, 72dp Play/Pause with blue glow, Next).
 * - Bottom row: Repeat mode, comment pill affordance, queue button.
 * - Edge-to-edge safe drawing insets and smooth dismiss gesture.
 */
@Composable
fun PhoneNativeStandardPresentation(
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
    val currentFavoriteMembership = canonicalSong?.let(favoriteMembership) ?: AccountFavoriteMembership.Unknown
    val favoriteEnabled = canonicalSong?.let(isFavoriteActionEnabled) == true
    val insets = WindowInsets.safeDrawing.asPaddingValues()

    PhoneNativeBackground(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding()),
        ) {
            val availableWidth = maxWidth
            val availableHeight = maxHeight
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val isShortHeight = availableHeight < 680.dp
            val topGap = if (isShortHeight) 8.dp else 14.dp
            val artworkToLyricsGap = if (isShortHeight) 12.dp else 20.dp
            val capsuleHeightDp = when {
                lyricsDisplayCapabilities.translation && lyricsDisplayCapabilities.romanization -> 66f
                lyricsDisplayCapabilities.translation || lyricsDisplayCapabilities.romanization -> 36f
                else -> 0f
            }
            val rightStackMinHeightDp = 36f + (if (capsuleHeightDp > 0f) capsuleHeightDp + 8f else 0f) + 12f
            val estimatedLyricsHeightDp =
                (64f + if (lyricsDisplayMode != LyricsDisplayMode.ORIGINAL) 22f else 0f) * fontScale + 28f
            val lyricsMinHeightDp = maxOf(estimatedLyricsHeightDp, rightStackMinHeightDp)
            val topBarReserveDp = 52f + (fontScale - 1f).coerceAtLeast(0f) * 24f
            val bottomReserveDp = 172f + (fontScale - 1f).coerceAtLeast(0f) * 24f
            val maxArtworkFromWidth = (availableWidth.value - 48f).coerceAtLeast(112f)
            val maxArtworkFromHeight = (availableHeight.value - (topBarReserveDp + topGap.value + artworkToLyricsGap.value + lyricsMinHeightDp + bottomReserveDp)).coerceAtLeast(112f)
            val fontCapArtwork = when {
                fontScale >= 1.8f -> availableHeight.value * 0.28f
                fontScale > 1.25f -> availableHeight.value * 0.36f
                else -> 280f
            }
            val artworkDimension = minOf(280f, maxArtworkFromWidth, maxArtworkFromHeight, fontCapArtwork).dp

            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Top Header (Figma y=56)
                PhoneNativeTopBar(
                    song = song,
                    onBack = onBack,
                    onMore = onMore,
                    onArtistClick = onArtistClick,
                    useDismissIcon = true,
                )

                if (song == null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无正在播放的歌曲",
                            color = PhoneNativeTokens.TextSecondary,
                            fontSize = 14.sp,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.height(topGap))

                    // Artwork Cover (top-aligned under header to avoid excessive blank space)
                    PhoneNativeArtwork(
                        song = song,
                        size = artworkDimension,
                        cornerRadius = 20.dp,
                    )

                    Spacer(modifier = Modifier.height(artworkToLyricsGap))

                    // Flexible Lyrics Section + Bottom-Right Floating Action Stack
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .heightIn(min = lyricsMinHeightDp.dp),
                    ) {
                        // Left-Aligned 3-Line Lyrics Preview (aligned with 24dp progress track left edge)
                        PhoneNativeLyricsPreview(
                            lyricsState = lyricsState,
                            playbackPositionMs = playerState.currentPositionMs,
                            lyricsDisplayMode = lyricsDisplayMode,
                            onLyrics = onLyrics,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                                .padding(start = 24.dp, end = 64.dp, top = 4.dp, bottom = 4.dp),
                        )

                        // Bottom-Right Stack: Capsule (音/译) + Favorite Button directly above progress bar
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PhoneNativeLyricsControlCapsule(
                                capabilities = lyricsDisplayCapabilities,
                                currentMode = lyricsDisplayMode,
                                onToggle = onToggleLyricsDisplayMode,
                            )
                            PhoneNativeFavoriteButton(
                                favoriteMembership = currentFavoriteMembership,
                                enabled = favoriteEnabled,
                                onFavorite = { canonicalSong?.let(onFavorite) },
                            )
                        }
                    }

                    // Bottom Area: Stacked Progress + Transport + Actions
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PhoneNativeProgressBar(
                            state = playerState,
                            onSeek = onSeek,
                            stackedTimeLabels = true,
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        PhoneNativeTransportControls(
                            state = playerState,
                            onPrevious = onPrevious,
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                        )

                        Spacer(modifier = Modifier.height(if (isShortHeight) 4.dp else 8.dp))

                        PhoneNativeBottomActions(
                            state = playerState,
                            commentsEnabled = commentsEnabled,
                            onRepeat = onRepeat,
                            onComments = onComments,
                            onQueue = onQueue,
                        )

                        Spacer(modifier = Modifier.height(if (isShortHeight) 6.dp else 10.dp))
                    }
                }
            }
        }
    }
}

/**
 * 3-line centered lyric preview for PHONE-D Standard Player.
 * Maintains stable layout without asymmetric horizontal squeeze from waveform indicators.
 */
@Composable
internal fun PhoneNativeLyricsPreview(
    lyricsState: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    lyricsDisplayMode: LyricsDisplayMode,
    onLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val preview = remember(lyricsState, playbackPositionMs) {
        val content = (lyricsState as? PlayerLyricsLoadState.Content)?.lyrics
        when (content) {
            is LyricsContent.Timed -> content.standardPreview(playbackPositionMs, 3)
            is LyricsContent.PlainText -> {
                val lines = content.lines.take(3).mapIndexed { idx, txt ->
                    PresentedLyricLine(sourceIndex = idx, text = txt)
                }
                LyricPresentation(lines = lines, currentLineIndex = 0)
            }
            else -> null
        }
    }

    Box(
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "打开沉浸歌词",
                onClick = onLyrics,
            ),
        contentAlignment = Alignment.TopStart,
    ) {
        if (preview != null && preview.lines.isNotEmpty()) {
            val lines = preview.lines
            val currentIndex = preview.currentLineIndex ?: 0
            val prevLine = lines.getOrNull(currentIndex - 1)
            val currentLine = lines.getOrNull(currentIndex) ?: lines.first()
            val nextLine = lines.getOrNull(currentIndex + 1)

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Line 1: Previous (13sp Regular #94A3B8)
                Text(
                    text = prevLine?.text ?: " ",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = PhoneNativeTokens.TextInactiveLyric,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (prevLine != null) 1f else 0f),
                )

                // Line 2: Active Line (15sp Bold #00A8F5)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = currentLine.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = PhoneNativeTokens.TextActiveLyric,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Secondary translation/romanization subtext if enabled
                    val subtext = when (lyricsDisplayMode) {
                        LyricsDisplayMode.TRANSLATION -> currentLine.translation
                        LyricsDisplayMode.ROMANIZATION -> currentLine.romanization
                        LyricsDisplayMode.ORIGINAL -> null
                    }
                    if (!subtext.isNullOrBlank()) {
                        Text(
                            text = subtext,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            color = PhoneNativeTokens.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // Line 3: Next (13sp Regular #94A3B8)
                Text(
                    text = nextLine?.text ?: " ",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = PhoneNativeTokens.TextInactiveLyric,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (nextLine != null) 1f else 0f),
                )
            }
        } else {
            val message = lyricsState.presentationMessage() ?: "暂无歌词"
            Text(
                text = message,
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                color = PhoneNativeTokens.TextSecondary,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
