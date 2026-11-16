package com.wenking.samoyedmusic.feature.player.phone.nativeui

import com.wenking.samoyedmusic.feature.player.motion.playerMotionArtwork
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerArtworkRequest
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerArtworkObserver

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.design.SoftSeekOrbThumb
import com.wenking.samoyedmusic.core.design.SoftSeekTrack
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.formatPlayerDurationTime
import com.wenking.samoyedmusic.feature.player.formatPlayerTime
import com.wenking.samoyedmusic.feature.player.rememberPlayerSeekDraft
import com.wenking.samoyedmusic.feature.player.playerPaletteFor
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlin.math.roundToInt

/**
 * Phone Native Design Authority Color Tokens (Figma 1210:6101 / 1259:6217 / 1259:6207)
 */
object PhoneNativeTokens {
    val BackgroundBase = Color(0xFFEEF4FB)
    val BackgroundGradient1Start = Color(0x1400B2F5)
    val BackgroundGradient1Mid = Color(0x0A4DBFF2)
    val BackgroundGradient1End = Color(0x00FFFFFF)

    val BackgroundGradient2Start = Color(0x0AFFBFA6)
    val BackgroundGradient2Mid = Color(0x04FFD9CC)
    val BackgroundGradient2End = Color(0x00FFFFFF)

    val BorderLight = Color(0x99E2E8F0)
    val SurfaceWhite85 = Color(0xD9FFFFFF)
    val SurfaceWhite88 = Color(0xE0FFFFFF)
    val SurfaceWhite92 = Color(0xEBFFFFFF)
    val SurfaceWhite72 = Color(0xB8FFFFFF)

    val BorderButton = Color(0xCCE0E8F0)
    val BorderButtonAlt = Color(0xB2E0E8F0)
    val BorderCapsule = Color(0xF2FFFFFF)
    val BorderComment = Color(0xBFD9E8F2)

    val TextPrimary = Color(0xFF111827)
    val TextSecondary = Color(0xFF64748B)
    val TextMuted = Color(0xFF73859E)
    val TextInactiveLyric = Color(0xFF94A3B8)
    val TextActiveLyric = Color(0xFF00A8F5)

    val AccentCyan = Color(0xFF00B2FE)
    val AccentBlue = Color(0xFF00A8F5)
    val AccentActiveTint = Color(0x2600A8FF)

    val TrackInactive = Color(0x99D9E3ED)
    val DividerLight = Color(0x99BFD1E5)
}

/**
 * Phone Native Ambient Background Container.
 * Renders the soft icy-blue multi-gradient background with subtle atmosphere.
 */
@Composable
fun PhoneNativeBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PhoneNativeTokens.BackgroundBase)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        PhoneNativeTokens.BackgroundGradient1Start,
                        PhoneNativeTokens.BackgroundGradient1Mid,
                        PhoneNativeTokens.BackgroundGradient1End,
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(1000f, 1200f),
                ),
            )
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        PhoneNativeTokens.BackgroundGradient2Start,
                        PhoneNativeTokens.BackgroundGradient2Mid,
                        PhoneNativeTokens.BackgroundGradient2End,
                    ),
                    start = Offset(0f, 1500f),
                    end = Offset(0f, 0f),
                ),
            ),
        content = content,
    )
}

/**
 * Top Navigation Bar for Phone Native screens.
 * Contains: Back button (40dp circle), Title + Artist, More button (40dp circle).
 */
@Composable
fun PhoneNativeTopBar(
    song: PlaybackPresentation?,
    onBack: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    modifier: Modifier = Modifier,
    onArtistClick: ((ArtistRef) -> Unit)? = null,
) {
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }
    val artistRef = song?.artistRef

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Btn_Back
        val backInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = backInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onBack,
                interactionSource = backInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "返回" },
            ) {
                Canvas(modifier = Modifier.size(20.dp)) {
                    val w = size.width
                    val h = size.height
                    val strokeWidth = 2.8.dp.toPx()
                    drawLine(
                        color = PhoneNativeTokens.TextPrimary,
                        start = Offset(w * 0.65f, h * 0.20f),
                        end = Offset(w * 0.35f, h * 0.50f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = PhoneNativeTokens.TextPrimary,
                        start = Offset(w * 0.35f, h * 0.50f),
                        end = Offset(w * 0.65f, h * 0.80f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        // Title and Artist Info
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = metadataTitleLabel(song?.title ?: ""),
                style = androidx.compose.ui.text.TextStyle(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = PhoneNativeTokens.TextPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(2.dp))
            val artistName = metadataArtistLabel(song?.artist ?: "")
            if (artistRef != null && onArtistClick != null) {
                Text(
                    text = artistName,
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal,
                        color = PhoneNativeTokens.TextMuted,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { onArtistClick(artistRef) },
                    ),
                )
            } else {
                Text(
                    text = artistName,
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal,
                        color = PhoneNativeTokens.TextMuted,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }

        // Btn_More
        val moreInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = moreInteraction,
            translucentOverlay = true,
            modifier = Modifier
                .size(40.dp)
                .onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow()
                    moreAnchor = SongOverflowAnchor(
                        bounds.left.roundToInt(),
                        bounds.top.roundToInt(),
                        bounds.right.roundToInt(),
                        bounds.bottom.roundToInt(),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = { moreAnchor?.let(onMore) },
                interactionSource = moreInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "更多" },
            ) {
                Canvas(modifier = Modifier.size(24.dp)) {
                    val w = size.width
                    val h = size.height
                    val dotRadius = 1.9.dp.toPx()
                    listOf(0.24f, 0.50f, 0.76f).forEach { xFraction ->
                        drawCircle(
                            color = PhoneNativeTokens.TextSecondary,
                            radius = dotRadius,
                            center = Offset(w * xFraction, h * 0.5f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Phone Native Artwork Cover with high-fidelity dual drop shadow.
 */
@Composable
fun PhoneNativeArtwork(
    song: PlaybackPresentation?,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
) {
    val artworkModel = song?.let { metadataArtworkModel(it.artworkUrl) }
    val artworkIdentity = song?.let { metadataArtworkIdentity(it.artworkSeed, it.artworkUrl) }
    val shape = RoundedCornerShape(cornerRadius)
    val palette = song?.let(::playerPaletteFor)

    Box(
        modifier = modifier
            .size(size)
            .playerMotionArtwork(artworkIdentity.orEmpty(), cornerRadius, needsImage = artworkModel != null)
            .shadow(
                elevation = 14.dp,
                shape = shape,
                ambientColor = Color(0x290073BF),
                spotColor = Color(0x140D1A33),
            )
            .clip(shape)
            .background(
                if (palette != null) {
                    Brush.verticalGradient(listOf(palette.sky, palette.horizon, palette.water))
                } else {
                    Brush.verticalGradient(listOf(Color(0xFFAFD9FA), Color(0xFFF8D9E4), Color(0xFF9DBEEB)))
                },
            ),
    ) {
        if (palette != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val horizonY = this.size.height * 0.67f
                drawCircle(
                    color = palette.glow.copy(alpha = 0.92f),
                    radius = this.size.minDimension * 0.026f,
                    center = Offset(this.size.width * 0.50f, horizonY - this.size.height * 0.035f),
                )
            }
        }

        if (artworkModel != null) {
            key(artworkIdentity) {
                AsyncImage(
                    model = rememberPlayerArtworkRequest(artworkModel, artworkIdentity.orEmpty()),
                    onState = rememberPlayerArtworkObserver(artworkIdentity.orEmpty()),
                    contentDescription = "${metadataTitleLabel(song?.title ?: "")} 封面",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
}

/**
 * Lyrics Control Capsule (音 / 译) supporting mutual exclusion and capability-driven presence.
 */
@Composable
fun PhoneNativeLyricsControlCapsule(
    capabilities: LyricsDisplayCapabilities,
    currentMode: LyricsDisplayMode,
    onToggle: (LyricsDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showTranslation = capabilities.translation
    val showRomanization = capabilities.romanization
    if (!showTranslation && !showRomanization) return

    val bothAvailable = showTranslation && showRomanization
    val capsuleWidth = 36.dp
    val capsuleHeight = if (bothAvailable) 66.dp else 36.dp
    val shape = RoundedCornerShape(18.dp)

    SoftRaisedBox(
        shape = shape,
        level = SoftMaterialLevel.ControlPill,
        translucentOverlay = true,
        modifier = modifier.size(width = capsuleWidth, height = capsuleHeight),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (showRomanization) {
                val isRomActive = currentMode == LyricsDisplayMode.ROMANIZATION
                val segmentHeight = if (bothAvailable) 32.5.dp else 36.dp
                Box(
                    modifier = Modifier
                        .size(width = capsuleWidth, height = segmentHeight)
                        .clip(
                            if (bothAvailable) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                            else shape,
                        )
                        .background(if (isRomActive) PhoneNativeTokens.AccentActiveTint else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.ROMANIZATION) }
                        .semantics {
                            contentDescription = if (isRomActive) "取消音译歌词" else "显示音译歌词"
                            selected = isRomActive
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "音",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = if (isRomActive) PhoneNativeTokens.AccentBlue else PhoneNativeTokens.TextSecondary,
                    )
                }
            }

            if (bothAvailable) {
                Box(
                    modifier = Modifier
                        .width(20.dp)
                        .height(1.dp)
                        .background(PhoneNativeTokens.DividerLight),
                )
            }

            if (showTranslation) {
                val isTransActive = currentMode == LyricsDisplayMode.TRANSLATION
                val segmentHeight = if (bothAvailable) 32.5.dp else 36.dp
                Box(
                    modifier = Modifier
                        .size(width = capsuleWidth, height = segmentHeight)
                        .clip(
                            if (bothAvailable) RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
                            else shape,
                        )
                        .background(if (isTransActive) PhoneNativeTokens.AccentActiveTint else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.TRANSLATION) }
                        .semantics {
                            contentDescription = if (isTransActive) "取消翻译歌词" else "显示翻译歌词"
                            selected = isTransActive
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "译",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = if (isTransActive) PhoneNativeTokens.AccentBlue else PhoneNativeTokens.TextSecondary,
                    )
                }
            }
        }
    }
}

/**
 * Phone Native Favorite Button (36x36 circle with delicate border and drop shadow).
 */
@Composable
fun PhoneNativeFavoriteButton(
    favoriteMembership: AccountFavoriteMembership,
    enabled: Boolean,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isFavorite = favoriteMembership == AccountFavoriteMembership.Favorite ||
        favoriteMembership == AccountFavoriteMembership.PendingFavorite
    val heartColor = if (isFavorite) PhoneNativeTokens.AccentCyan else PhoneNativeTokens.TextPrimary

    val favoriteInteraction = remember { MutableInteractionSource() }
    SoftRaisedBox(
        shape = CircleShape,
        level = SoftMaterialLevel.ControlCircle,
        interactionSource = favoriteInteraction,
        translucentOverlay = true,
        modifier = modifier
            .size(36.dp)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(
            onClick = onFavorite,
            enabled = enabled,
            interactionSource = favoriteInteraction,
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = if (isFavorite) "取消收藏" else "收藏"
                    selected = isFavorite
                },
        ) {
            Canvas(modifier = Modifier.size(20.dp)) {
                val w = size.width
                val h = size.height
                val heart = Path().apply {
                    moveTo(w * 0.50f, h * 0.82f)
                    cubicTo(w * 0.43f, h * 0.75f, w * 0.17f, h * 0.58f, w * 0.17f, h * 0.34f)
                    cubicTo(w * 0.17f, h * 0.17f, w * 0.38f, h * 0.10f, w * 0.50f, h * 0.29f)
                    cubicTo(w * 0.62f, h * 0.10f, w * 0.83f, h * 0.17f, w * 0.83f, h * 0.34f)
                    cubicTo(w * 0.83f, h * 0.58f, w * 0.57f, h * 0.75f, w * 0.50f, h * 0.82f)
                    close()
                }
                drawPath(
                    path = heart,
                    color = heartColor,
                    style = if (isFavorite) {
                        androidx.compose.ui.graphics.drawscope.Fill
                    } else {
                        Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    },
                )
            }
        }
    }
}

/**
 * Phone Native Progress Bar with high-precision time formatting and styling.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneNativeProgressBar(
    state: PlayerUiState,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seekDraft = rememberPlayerSeekDraft(state)
    val displayPositionMs = seekDraft.displayedPositionMs(state)
    val seekInteraction = remember { MutableInteractionSource() }
    val isDragged by seekInteraction.collectIsDraggedAsState()
    val isPressed by seekInteraction.collectIsPressedAsState()
    val progressFraction = if (state.durationMs > 0L) {
        (displayPositionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    LaunchedEffect(seekInteraction) {
        seekInteraction.interactions.collect { if (it is DragInteraction.Cancel) seekDraft.cancel() }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = formatPlayerTime(displayPositionMs),
            style = androidx.compose.ui.text.TextStyle(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = PhoneNativeTokens.TextSecondary,
            ),
        )
        Slider(
            interactionSource = seekInteraction,
            value = progressFraction,
            onValueChange = { progress ->
                seekDraft.preview(state, progress)
            },
            onValueChangeFinished = { seekDraft.finish(state)?.let(onSeek) },
            enabled = state.durationMs > 0L,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = PhoneNativeTokens.AccentCyan,
                inactiveTrackColor = PhoneNativeTokens.TrackInactive,
            ),
            thumb = {
                Box(
                    modifier = Modifier.size(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SoftSeekOrbThumb(
                        pressed = isDragged || isPressed,
                        enabled = state.durationMs > 0L,
                        orbSize = 14.dp,
                        accentColor = PhoneNativeTokens.AccentCyan,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
            track = {
                SoftSeekTrack(
                    fraction = progressFraction,
                    enabled = state.durationMs > 0L,
                    trackHeight = 3.5.dp,
                    activeColor = PhoneNativeTokens.AccentCyan,
                    inactiveColor = PhoneNativeTokens.TrackInactive,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                )
            },
            modifier = Modifier
                .weight(1f)
                .height(24.dp),
        )
        Text(
            text = formatPlayerDurationTime(state.durationMs),
            style = androidx.compose.ui.text.TextStyle(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = PhoneNativeTokens.TextSecondary,
            ),
        )
    }
}

/**
 * Main Transport Controls (Previous, Play/Pause, Next) with prominent play button.
 */
@Composable
fun PhoneNativeTransportControls(
    state: PlayerUiState,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    isLandscape: Boolean = false,
) {
    val previousSize = if (isLandscape) 44.dp else 50.dp
    val playSize = if (isLandscape) 58.dp else 72.dp
    val nextSize = if (isLandscape) 44.dp else 50.dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (isLandscape) 60.dp else 76.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceAround,
    ) {
        // Previous
        val previousInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.PlayerSecondaryCircle,
            interactionSource = previousInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(previousSize),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onPrevious,
                enabled = state.hasPrevious,
                interactionSource = previousInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (state.hasPrevious) 1f else 0.4f)
                    .semantics { contentDescription = "上一首" },
            ) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    val w = size.width
                    val h = size.height
                    val strokeWidth = 2.4.dp.toPx()
                    drawLine(
                        color = PhoneNativeTokens.TextPrimary,
                        start = Offset(w * 0.24f, h * 0.22f),
                        end = Offset(w * 0.24f, h * 0.78f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                    drawPath(
                        Path().apply {
                            moveTo(w * 0.74f, h * 0.22f)
                            lineTo(w * 0.32f, h * 0.50f)
                            lineTo(w * 0.74f, h * 0.78f)
                            close()
                        },
                        color = PhoneNativeTokens.TextPrimary,
                    )
                }
            }
        }

        // Play / Pause
        val playInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.PlayerPrimaryCircle,
            interactionSource = playInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(playSize),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onPlayPause,
                interactionSource = playInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = if (state.isPlaying) "暂停" else "播放"
                        stateDescription = if (state.isPlaying) "正在播放" else "已暂停"
                    },
            ) {
                Canvas(modifier = Modifier.size(if (isLandscape) 28.dp else 34.dp)) {
                    val w = size.width
                    val h = size.height
                    if (state.isPlaying) {
                        drawRoundRect(
                            color = PhoneNativeTokens.AccentBlue,
                            topLeft = Offset(w * 0.29f, h * 0.20f),
                            size = Size(w * 0.15f, h * 0.60f),
                            cornerRadius = CornerRadius(w * 0.05f),
                        )
                        drawRoundRect(
                            color = PhoneNativeTokens.AccentBlue,
                            topLeft = Offset(w * 0.57f, h * 0.20f),
                            size = Size(w * 0.15f, h * 0.60f),
                            cornerRadius = CornerRadius(w * 0.05f),
                        )
                    } else {
                        drawPath(
                            Path().apply {
                                moveTo(w * 0.32f, h * 0.18f)
                                lineTo(w * 0.82f, h * 0.50f)
                                lineTo(w * 0.32f, h * 0.82f)
                                close()
                            },
                            color = PhoneNativeTokens.AccentBlue,
                        )
                    }
                }
            }
        }

        // Next
        val nextInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.PlayerSecondaryCircle,
            interactionSource = nextInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(nextSize),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onNext,
                enabled = state.hasNext,
                interactionSource = nextInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (state.hasNext) 1f else 0.4f)
                    .semantics { contentDescription = "下一首" },
            ) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    val w = size.width
                    val h = size.height
                    val strokeWidth = 2.4.dp.toPx()
                    drawPath(
                        Path().apply {
                            moveTo(w * 0.26f, h * 0.22f)
                            lineTo(w * 0.68f, h * 0.50f)
                            lineTo(w * 0.26f, h * 0.78f)
                            close()
                        },
                        color = PhoneNativeTokens.TextPrimary,
                    )
                    drawLine(
                        color = PhoneNativeTokens.TextPrimary,
                        start = Offset(w * 0.76f, h * 0.22f),
                        end = Offset(w * 0.76f, h * 0.78f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

/**
 * Bottom Actions Row (Repeat Mode, Comment Affordance, Queue Button).
 */
@Composable
fun PhoneNativeBottomActions(
    state: PlayerUiState,
    commentsEnabled: Boolean,
    onRepeat: () -> Unit,
    onComments: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Btn_Repeat
        val repeatInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = repeatInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(36.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onRepeat,
                interactionSource = repeatInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = "切换播放模式"
                        stateDescription = state.playbackMode.displayLabel
                    },
            ) {
                val repeatIconColor = if (state.playbackMode != PlaybackMode.Sequential) {
                    PhoneNativeTokens.AccentCyan
                } else {
                    PhoneNativeTokens.TextSecondary
                }
                Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val strokeWidth = 2.dp.toPx()

                        if (state.playbackMode == PlaybackMode.Shuffle) {
                            drawLine(repeatIconColor, Offset(w * .20f, h * .28f), Offset(w * .80f, h * .72f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * .20f, h * .72f), Offset(w * .80f, h * .28f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * .80f, h * .28f), Offset(w * .68f, h * .20f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * .80f, h * .28f), Offset(w * .71f, h * .40f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * .80f, h * .72f), Offset(w * .68f, h * .80f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * .80f, h * .72f), Offset(w * .71f, h * .60f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                        } else {
                            drawLine(repeatIconColor, Offset(w * 0.22f, h * 0.31f), Offset(w * 0.76f, h * 0.31f), strokeWidth, StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * 0.76f, h * 0.31f), Offset(w * 0.65f, h * 0.20f), strokeWidth, StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * 0.76f, h * 0.31f), Offset(w * 0.65f, h * 0.42f), strokeWidth, StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * 0.78f, h * 0.69f), Offset(w * 0.24f, h * 0.69f), strokeWidth, StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * 0.24f, h * 0.69f), Offset(w * 0.35f, h * 0.58f), strokeWidth, StrokeCap.Round)
                            drawLine(repeatIconColor, Offset(w * 0.24f, h * 0.69f), Offset(w * 0.35f, h * 0.80f), strokeWidth, StrokeCap.Round)
                        }
                    }
                    if (state.playbackMode == PlaybackMode.SingleRepeat) {
                        Text(
                            text = "1",
                            fontSize = 8.sp,
                            lineHeight = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = repeatIconColor,
                        )
                    }
                }
            }
        }

        // Comment_Affordance (Center Pill)
        val commentsInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = RoundedCornerShape(16.dp),
            level = SoftMaterialLevel.ControlPill,
            interactionSource = commentsInteraction,
            translucentOverlay = true,
            modifier = Modifier
                .size(width = 84.dp, height = 32.dp)
                .alpha(if (commentsEnabled) 1f else 0.42f),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = commentsInteraction,
                        indication = LocalIndication.current,
                        enabled = commentsEnabled,
                        role = Role.Button,
                        onClick = onComments,
                    )
                    .padding(horizontal = 10.dp)
                    .semantics { contentDescription = "评论" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Canvas(modifier = Modifier.size(width = 12.dp, height = 8.dp)) {
                    val path = Path().apply {
                        moveTo(0f, size.height)
                        lineTo(size.width / 2f, 0f)
                        lineTo(size.width, size.height)
                    }
                    drawPath(
                        path = path,
                        color = PhoneNativeTokens.TextSecondary,
                        style = Stroke(
                            width = 1.8.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "评论",
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = PhoneNativeTokens.TextSecondary,
                    ),
                )
            }
        }

        // Btn_Queue
        val queueInteraction = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = queueInteraction,
            translucentOverlay = true,
            modifier = Modifier.size(36.dp),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(
                onClick = onQueue,
                interactionSource = queueInteraction,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "播放队列" },
            ) {
                Canvas(modifier = Modifier.size(20.dp)) {
                    val w = size.width
                    val h = size.height
                    val strokeWidth = 2.dp.toPx()
                    listOf(0.28f, 0.50f, 0.72f).forEach { yFraction ->
                        drawCircle(
                            color = PhoneNativeTokens.TextSecondary,
                            radius = 1.3.dp.toPx(),
                            center = Offset(w * 0.20f, h * yFraction),
                        )
                        drawLine(
                            color = PhoneNativeTokens.TextSecondary,
                            start = Offset(w * 0.38f, h * yFraction),
                            end = Offset(w * 0.82f, h * yFraction),
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
    }
}
