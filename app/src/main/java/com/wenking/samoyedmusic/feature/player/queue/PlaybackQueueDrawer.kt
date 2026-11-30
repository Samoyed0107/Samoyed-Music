package com.wenking.samoyedmusic.feature.player.queue

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.playerPaneFromBottom
import com.wenking.samoyedmusic.feature.library.components.PadLibrarySegmentedControl
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState

/**
 * Visual design tokens governing Native Milky Glass vs Apple Frosted Glass.
 */
private data class QueueTokens(
    val surfaceBackground: Color,
    val surfaceBorder: Color,
    val scrimColor: Color,
    val titleColor: Color,
    val subtitleColor: Color,
    val closeButtonTint: Color,
    val closeButtonBackground: Color,
    val activeRowBackground: Color,
    val activeRowBorder: Color,
    val activeRowTitleColor: Color,
    val activeRowArtistColor: Color,
    val activeRowWaveformColor: Color,
    val inactiveRowBackground: Color,
    val inactiveRowIndexColor: Color,
    val inactiveRowTitleColor: Color,
    val inactiveRowArtistColor: Color,
    val rowDurationColor: Color,
    val rowMoreTint: Color,
    val modeSurfaceBackground: Color,
    val modeSelectedBackground: Color,
    val modeSelectedBorder: Color,
    val modeSelectedTextColor: Color,
    val modeUnselectedTextColor: Color,
    val modeTitleColor: Color,
    val clearQueueColor: Color,
    val shadowColor: Color,
)

/** Exact Figma 587:8234 Native Pad Queue tokens */
private val NativeQueueTokens = QueueTokens(
    surfaceBackground = Color(0xFBFDFFFF).copy(alpha = 0.97f), // Figma #FBFDFFF7
    surfaceBorder = Color.White.copy(alpha = 0.85f),           // Figma #FFFFFFD9
    scrimColor = Color(0xFF142952).copy(alpha = 0.16f),        // Soft translucent scrim
    titleColor = Color(0xFF111827),                            // Figma #111827
    subtitleColor = Color(0xFF64748B),                         // Figma #64748B
    closeButtonTint = Color(0xFF334155),                       // Figma #334155
    closeButtonBackground = Color(0xFFEDF2F7).copy(alpha = 0.65f),
    activeRowBackground = Color(0xFFECF6FF).copy(alpha = 0.95f), // Figma #ECF6FFF2
    activeRowBorder = Color(0xFFD1EBFF).copy(alpha = 0.80f),   // Figma #D1EBFFCC
    activeRowTitleColor = Color(0xFF00A8FF),                   // Figma #00A8FF
    activeRowArtistColor = Color(0xFF5C7599),                  // Figma #5C7599
    activeRowWaveformColor = Color(0xFF00A8F5),                // Figma #00A8F5
    inactiveRowBackground = Color(0x52FFFFFF),                 // Figma #FFFFFF52
    inactiveRowIndexColor = Color(0xFF64748B),
    inactiveRowTitleColor = Color(0xFF111827),
    inactiveRowArtistColor = Color(0xFF5C7599),
    rowDurationColor = Color(0xFF1E293B),
    rowMoreTint = Color(0xFF64748B),
    modeSurfaceBackground = Color(0xFFEDF2F7).copy(alpha = 0.85f), // Figma #EDF2F7D9
    modeSelectedBackground = Color(0xFFFFFFFF).copy(alpha = 0.98f), // Figma #FFFFFFFA
    modeSelectedBorder = Color(0xFFC4E8FF).copy(alpha = 0.80f),    // Figma #C4E8FFCC
    modeSelectedTextColor = Color(0xFF00A8FF),                 // Figma #00A8FF
    modeUnselectedTextColor = Color(0xFF475469),               // Figma #475469
    modeTitleColor = Color(0xFF334155),                        // Figma #334155
    clearQueueColor = Color(0xFF64748B),                       // Figma #64748B
    shadowColor = Color(0x17142952),
)

/** Apple Pad Queue tokens adhering to Apple dark frosted ambient style */
private val AppleQueueTokens = QueueTokens(
    surfaceBackground = Color(0xFF1C1A24).copy(alpha = 0.90f), // Dark translucent glass
    surfaceBorder = Color.White.copy(alpha = 0.18f),
    scrimColor = Color.Black.copy(alpha = 0.32f),
    titleColor = Color.White,
    subtitleColor = Color.White.copy(alpha = 0.65f),
    closeButtonTint = Color.White,
    closeButtonBackground = Color.White.copy(alpha = 0.12f),
    activeRowBackground = Color.White.copy(alpha = 0.14f),
    activeRowBorder = Color.White.copy(alpha = 0.25f),
    activeRowTitleColor = Color.White,
    activeRowArtistColor = Color.White.copy(alpha = 0.70f),
    activeRowWaveformColor = Color.White,
    inactiveRowBackground = Color.White.copy(alpha = 0.04f),
    inactiveRowIndexColor = Color.White.copy(alpha = 0.45f),
    inactiveRowTitleColor = Color.White.copy(alpha = 0.92f),
    inactiveRowArtistColor = Color.White.copy(alpha = 0.55f),
    rowDurationColor = Color.White.copy(alpha = 0.50f),
    rowMoreTint = Color.White.copy(alpha = 0.65f),
    modeSurfaceBackground = Color.White.copy(alpha = 0.10f),
    modeSelectedBackground = Color.White.copy(alpha = 0.22f),
    modeSelectedBorder = Color.White.copy(alpha = 0.35f),
    modeSelectedTextColor = Color.White,
    modeUnselectedTextColor = Color.White.copy(alpha = 0.60f),
    modeTitleColor = Color.White.copy(alpha = 0.70f),
    clearQueueColor = Color.White.copy(alpha = 0.65f),
    shadowColor = Color(0x66000000),
)

internal fun isPhoneLandscapeImmersiveQueue(
    phoneLandscapePlayerContext: Boolean,
    smallestScreenWidthDp: Int,
    orientation: Int,
    windowWidth: Dp,
    windowHeight: Dp,
    bottomSheet: Boolean,
): Boolean {
    if (!phoneLandscapePlayerContext || bottomSheet) return false
    if (smallestScreenWidthDp >= 600) return false
    return orientation == Configuration.ORIENTATION_LANDSCAPE ||
        (windowWidth > windowHeight && windowWidth >= 480.dp)
}

internal fun phoneLandscapeQueueDrawerWidth(
    windowWidth: Dp,
    fontScale: Float,
): Dp {
    val fraction = if (fontScale > 1.2f) 0.48f else 0.45f
    val maxAllowed = (windowWidth * 0.56f).coerceAtLeast(280.dp)
    val upperBound = minOf(if (fontScale > 1.2f) 416.dp else 396.dp, maxAllowed)
    val lowerBound = minOf(320.dp, upperBound)
    return (windowWidth * fraction).coerceIn(lowerBound, upperBound)
}

@Composable
fun PlaybackQueueOverlay(
    isOpen: Boolean,
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onPlayIndex: (Int) -> Unit,
    onRemoveIndex: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onPlaybackModeSelected: (PlaybackMode) -> Unit,
    modifier: Modifier = Modifier,
    appearance: PlayerAppearance = PlayerAppearance.Native,
    phoneLandscapePlayerContext: Boolean = false,
) {
    val tokens = remember(appearance) {
        when (appearance) {
            PlayerAppearance.AppleMusic -> AppleQueueTokens
            PlayerAppearance.Native -> NativeQueueTokens
        }
    }

    AnimatedVisibility(
        visible = isOpen,
        enter = fadeIn(tween(260)),
        exit = fadeOut(tween(200)),
        modifier = modifier,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val configuration = LocalConfiguration.current
            val interactionSource = remember { MutableInteractionSource() }
            val isWidePad = maxWidth >= KcpDimensions.expandedWindowWidth
            val isMediumPad = maxWidth >= KcpDimensions.mediumWindowWidth
            val bottomSheet = playerPaneFromBottom(maxWidth, maxHeight)
            val phoneLandscapeCompact = isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = phoneLandscapePlayerContext,
                smallestScreenWidthDp = configuration.smallestScreenWidthDp,
                orientation = configuration.orientation,
                windowWidth = maxWidth,
                windowHeight = maxHeight,
                bottomSheet = bottomSheet,
            )

            val drawerWidth = when {
                phoneLandscapeCompact -> phoneLandscapeQueueDrawerWidth(
                    windowWidth = maxWidth,
                    fontScale = configuration.fontScale,
                )
                isWidePad -> (maxWidth * 0.41f).coerceIn(440.dp, 560.dp)
                isMediumPad -> (maxWidth * 0.52f).coerceIn(380.dp, 480.dp)
                else -> maxWidth * 0.90f
            }

            // Scrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(tokens.scrimColor)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "关闭播放队列",
                        onClick = onDismiss,
                    )
                    .semantics {
                        contentDescription = "关闭播放队列"
                        role = Role.Button
                    },
            )

            // Compact portrait opens from the bottom. Wide windows and phone landscape retain the side pane.
            // Both render exactly one existing queue content owner.
            AnimatedVisibility(
                visible = isOpen,
                enter = (if (bottomSheet) slideInVertically(
                    animationSpec = tween(300),
                    initialOffsetY = { it },
                ) else slideInHorizontally(
                    initialOffsetX = { it },
                    animationSpec = tween(300, easing = LinearEasing),
                )) + fadeIn(tween(300)),
                exit = (if (bottomSheet) slideOutVertically(
                    animationSpec = tween(240),
                    targetOffsetY = { it },
                ) else slideOutHorizontally(
                    targetOffsetX = { it },
                    animationSpec = tween(240, easing = LinearEasing),
                )) + fadeOut(tween(200)),
                modifier = if (bottomSheet) {
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth().fillMaxHeight(0.85f)
                        .safeDrawingPadding().padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                } else {
                    Modifier.align(Alignment.CenterEnd).width(drawerWidth)
                        .fillMaxHeight().safeDrawingPadding()
                        .padding(
                            top = when {
                                phoneLandscapeCompact -> 10.dp
                                isWidePad -> 24.dp
                                else -> 16.dp
                            },
                            bottom = when {
                                phoneLandscapeCompact -> 10.dp
                                isWidePad -> 24.dp
                                else -> 16.dp
                            },
                            end = when {
                                phoneLandscapeCompact -> 12.dp
                                isWidePad -> 24.dp
                                else -> 16.dp
                            },
                            start = when {
                                phoneLandscapeCompact -> 8.dp
                                isWidePad -> 0.dp
                                else -> 12.dp
                            },
                        )
                },
            ) {
                PlaybackQueueDrawer(
                    state = state,
                    tokens = tokens,
                    bottomSheet = bottomSheet,
                    phoneLandscapeCompact = phoneLandscapeCompact,
                    darkSurface = appearance == PlayerAppearance.AppleMusic,
                    onDismiss = onDismiss,
                    onPlayIndex = onPlayIndex,
                    onRemoveIndex = onRemoveIndex,
                    onClearQueue = onClearQueue,
                    onPlaybackModeSelected = onPlaybackModeSelected,
                    modifier = Modifier.fillMaxSize().testTag("playback_queue_drawer_surface"),
                )
            }
        }
    }
}

@Composable
private fun PlaybackQueueDrawer(
    state: PlayerUiState,
    tokens: QueueTokens,
    bottomSheet: Boolean,
    phoneLandscapeCompact: Boolean,
    darkSurface: Boolean,
    onDismiss: () -> Unit,
    onPlayIndex: (Int) -> Unit,
    onRemoveIndex: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onPlaybackModeSelected: (PlaybackMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val drawerShape = RoundedCornerShape(if (phoneLandscapeCompact) 22.dp else 28.dp)
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    Surface(
        shape = drawerShape,
        color = tokens.surfaceBackground,
        border = BorderStroke(1.5.dp, tokens.surfaceBorder),
        shadowElevation = 16.dp,
        modifier = modifier
            .shadow(
                elevation = 20.dp,
                shape = drawerShape,
                ambientColor = tokens.shadowColor,
                spotColor = tokens.shadowColor,
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (bottomSheet) {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(tokens.subtitleColor.copy(alpha = 0.28f))
                        .align(Alignment.CenterHorizontally),
                )
            }
            QueueHeader(
                songCount = state.queueEntries.size,
                tokens = tokens,
                phoneLandscapeCompact = phoneLandscapeCompact,
                onDismiss = onDismiss,
                canClear = state.queueEntries.isNotEmpty(),
                onRequestClear = { showClearConfirmDialog = true },
            )
            QueueModeTabs(
                playbackMode = state.playbackMode,
                darkSurface = darkSurface,
                phoneLandscapeCompact = phoneLandscapeCompact,
                onPlaybackModeSelected = onPlaybackModeSelected,
            )

            if (state.queueEntries.isEmpty()) {
                EmptyQueue(
                    tokens = tokens,
                    modifier = Modifier.weight(1f),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(
                        horizontal = if (phoneLandscapeCompact) 12.dp else 20.dp,
                        vertical = if (phoneLandscapeCompact) 6.dp else 8.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (phoneLandscapeCompact) 6.dp else 8.dp),
                ) {
                    itemsIndexed(state.queueEntries, key = { _, entry -> entry.occurrenceId.value }) { index, entry ->
                        QueueRow(
                            song = entry.presentation,
                            queueIndex = index,
                            isCurrent = index == state.currentQueueIndex,
                            isPlaying = state.isPlaying,
                            tokens = tokens,
                            phoneLandscapeCompact = phoneLandscapeCompact,
                            onPlay = { onPlayIndex(index) },
                            onRemove = { onRemoveIndex(index) },
                        )
                    }
                }
            }

        }
    }

    if (showClearConfirmDialog) {
        ClearQueueConfirmDialog(
            onConfirm = {
                showClearConfirmDialog = false
                onClearQueue()
            },
            onDismiss = { showClearConfirmDialog = false },
        )
    }
}

@Composable
private fun QueueHeader(
    songCount: Int,
    tokens: QueueTokens,
    phoneLandscapeCompact: Boolean,
    onDismiss: () -> Unit,
    canClear: Boolean,
    onRequestClear: () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val compact = configuration.screenWidthDp < 600
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = when {
                    phoneLandscapeCompact -> 14.dp
                    compact -> 18.dp
                    else -> 24.dp
                },
                end = when {
                    phoneLandscapeCompact -> 12.dp
                    compact -> 16.dp
                    else -> 20.dp
                },
                top = when {
                    phoneLandscapeCompact -> 10.dp
                    compact -> 14.dp
                    else -> 24.dp
                },
                bottom = when {
                    phoneLandscapeCompact -> 6.dp
                    compact -> 8.dp
                    else -> 12.dp
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (phoneLandscapeCompact) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "播放队列",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$songCount 首",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = tokens.subtitleColor,
                    maxLines = 1,
                )
            }
        } else {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "播放队列",
                    fontSize = if (compact) 20.sp else 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.titleColor,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "$songCount 首",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = tokens.subtitleColor,
                )
            }
        }
        val clearTint = if (canClear) tokens.clearQueueColor else tokens.clearQueueColor.copy(alpha = 0.38f)
        val showClearLabel = when {
            phoneLandscapeCompact -> configuration.fontScale <= 1.2f
            else -> !compact || configuration.fontScale <= 1.25f
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .heightIn(min = if (phoneLandscapeCompact) 32.dp else 38.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable(
                    enabled = canClear,
                    role = Role.Button,
                    onClick = onRequestClear,
                )
                .padding(
                    horizontal = when {
                        phoneLandscapeCompact -> 8.dp
                        compact -> 10.dp
                        else -> 12.dp
                    },
                    vertical = if (phoneLandscapeCompact) 4.dp else 6.dp,
                )
                .semantics {
                    contentDescription = "清空播放队列"
                },
        ) {
            DeleteGraphic(
                tint = clearTint,
                modifier = Modifier.size(if (phoneLandscapeCompact) 15.dp else 16.dp),
            )
            if (showClearLabel) {
                Text(
                    text = "清空队列",
                    fontSize = if (phoneLandscapeCompact) 12.sp else 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = clearTint,
                    maxLines = 1,
                )
            }
        }
        Spacer(modifier = Modifier.width(if (phoneLandscapeCompact) 4.dp else 6.dp))
        Surface(
            shape = CircleShape,
            color = tokens.closeButtonBackground,
            modifier = Modifier.size(if (phoneLandscapeCompact) 32.dp else 36.dp),
            onClick = onDismiss,
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = "关闭播放队列"
                        role = Role.Button
                    },
            ) {
                CloseGraphic(
                    tint = tokens.closeButtonTint,
                    modifier = Modifier.size(if (phoneLandscapeCompact) 14.dp else 16.dp),
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    song: PlaybackPresentation,
    queueIndex: Int,
    isCurrent: Boolean,
    isPlaying: Boolean,
    tokens: QueueTokens,
    phoneLandscapeCompact: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val compact = configuration.screenWidthDp < 600
    val rowShape = RoundedCornerShape(
        when {
            phoneLandscapeCompact -> if (isCurrent) 14.dp else 12.dp
            else -> if (isCurrent) 20.dp else 16.dp
        },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(
                min = when {
                    phoneLandscapeCompact -> if (isCurrent) 52.dp else 46.dp
                    isCurrent -> if (compact) 64.dp else 72.dp
                    else -> if (compact) 56.dp else 62.dp
                },
            )
            .clip(rowShape)
            .background(
                if (isCurrent) tokens.activeRowBackground else tokens.inactiveRowBackground,
            )
            .then(
                if (isCurrent) Modifier.border(BorderStroke(1.dp, tokens.activeRowBorder), rowShape)
                else Modifier,
            )
            .clickable(
                role = Role.Button,
                onClickLabel = "播放 ${song.title}",
                onClick = onPlay,
            )
            .padding(
                horizontal = when {
                    phoneLandscapeCompact -> 8.dp
                    compact -> 10.dp
                    else -> 16.dp
                },
                vertical = when {
                    phoneLandscapeCompact -> 5.dp
                    compact -> 6.dp
                    else -> 8.dp
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(
            when {
                phoneLandscapeCompact -> 8.dp
                compact -> 7.dp
                else -> 14.dp
            },
        ),
    ) {
        // Leading indicator: Waveform for active, Index for others
        Box(
            modifier = Modifier.width(if (phoneLandscapeCompact || compact) 18.dp else 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isCurrent) {
                PlayingIndicator(
                    isPlaying = isPlaying,
                    tint = tokens.activeRowWaveformColor,
                    modifier = Modifier.size(if (phoneLandscapeCompact) 18.dp else 24.dp),
                )
            } else {
                Text(
                    text = (queueIndex + 1).toString(),
                    fontSize = if (phoneLandscapeCompact) 12.sp else 14.sp,
                    fontWeight = FontWeight.Normal,
                    color = tokens.inactiveRowIndexColor,
                )
            }
        }

        // Cover artwork
        QueueArtwork(
            song = song,
            modifier = Modifier.size(
                when {
                    phoneLandscapeCompact -> 34.dp
                    compact -> 38.dp
                    else -> 48.dp
                },
            ),
            cornerRadius = if (phoneLandscapeCompact) 8.dp else 10.dp,
        )

        // Song Title & Artist
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = metadataTitleLabel(song.title),
                fontSize = when {
                    phoneLandscapeCompact -> if (isCurrent) 14.sp else 13.5.sp
                    else -> if (isCurrent) 17.sp else 15.sp
                },
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                color = if (isCurrent) tokens.activeRowTitleColor else tokens.inactiveRowTitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(if (phoneLandscapeCompact) 1.dp else 2.dp))
            Text(
                text = metadataArtistLabel(song.artist),
                fontSize = if (phoneLandscapeCompact) 11.5.sp else 13.sp,
                fontWeight = FontWeight.Normal,
                color = if (isCurrent) tokens.activeRowArtistColor else tokens.inactiveRowArtistColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Duration is secondary on compact windows at large font scales; keep title/artist legible.
        if ((!(compact || phoneLandscapeCompact)) || configuration.fontScale <= 1.2f) {
            Text(
                text = formatQueueDuration(song.durationMs),
                fontSize = when {
                    phoneLandscapeCompact -> 11.5.sp
                    compact -> 12.sp
                    else -> 13.sp
                },
                maxLines = 1,
                color = tokens.rowDurationColor,
            )
        }

        // More options
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier
                    .size(if (phoneLandscapeCompact) 32.dp else 36.dp)
                    .semantics {
                        contentDescription = "${song.title} 的队列操作"
                    },
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.More,
                    tint = tokens.rowMoreTint,
                    modifier = Modifier.size(if (phoneLandscapeCompact) 18.dp else 20.dp),
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("从队列移除") },
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    },
                )
            }
        }
    }
}

/** Shared raised library-style pill visual, backed by the real PlaybackMode owner. */
@Composable
private fun QueueModeTabs(
    playbackMode: PlaybackMode,
    darkSurface: Boolean,
    phoneLandscapeCompact: Boolean,
    onPlaybackModeSelected: (PlaybackMode) -> Unit,
) {
    val compact = LocalConfiguration.current.screenWidthDp < 600
    PadLibrarySegmentedControl(
        items = PlaybackMode.entries,
        selected = playbackMode,
        label = { it.displayLabel },
        onSelected = onPlaybackModeSelected,
        darkSurface = darkSurface,
        equalWidth = phoneLandscapeCompact,
        compactDensity = phoneLandscapeCompact,
        modifier = Modifier
            .then(if (phoneLandscapeCompact) Modifier.fillMaxWidth() else Modifier)
            .padding(
                horizontal = when {
                    phoneLandscapeCompact -> 12.dp
                    compact -> 16.dp
                    else -> 24.dp
                },
                vertical = if (phoneLandscapeCompact) 2.dp else 4.dp,
            ),
    )
}

@Composable
private fun ClearQueueConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    com.wenking.samoyedmusic.core.design.KcpConfirmDialog(
        title = "清空播放队列",
        message = "确定要清空当前的播放队列吗？清空后将停止播放。",
        confirmLabel = "清空", destructive = true,
        onConfirm = onConfirm, onDismiss = onDismiss,
    )
}

@Composable
private fun EmptyQueue(
    tokens: QueueTokens,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(24.dp),
        ) {
            Canvas(modifier = Modifier.size(48.dp)) {
                val stroke = 2.dp.toPx()
                drawRoundRect(
                    color = tokens.subtitleColor.copy(alpha = 0.30f),
                    topLeft = Offset(size.width * 0.15f, size.height * 0.20f),
                    size = Size(size.width * 0.70f, size.height * 0.60f),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                    style = Stroke(width = stroke),
                )
                drawLine(
                    color = tokens.subtitleColor.copy(alpha = 0.40f),
                    start = Offset(size.width * 0.30f, size.height * 0.40f),
                    end = Offset(size.width * 0.70f, size.height * 0.40f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tokens.subtitleColor.copy(alpha = 0.40f),
                    start = Offset(size.width * 0.30f, size.height * 0.55f),
                    end = Offset(size.width * 0.58f, size.height * 0.55f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "队列为空",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = tokens.titleColor,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "从歌曲列表选择音乐即可开始播放",
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                color = tokens.subtitleColor,
            )
        }
    }
}

@Composable
private fun QueueArtwork(
    song: PlaybackPresentation,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val artworkModel = metadataArtworkModel(song.artworkUrl)
    val artworkIdentity = metadataArtworkIdentity(song.artworkSeed, song.artworkUrl)

    Box(
        modifier = modifier
            .clip(shape)
            .background(Color(0xFFE2E8F0)),
        contentAlignment = Alignment.Center,
    ) {
        if (artworkModel != null) {
            key(artworkIdentity) {
                AsyncImage(
                    model = artworkModel,
                    contentDescription = "${metadataTitleLabel(song.title)}封面",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        } else {
            val palettes = listOf(
                listOf(Color(0xFF9AD4F5), Color(0xFFD5C7F3), Color(0xFFFFD7E4)),
                listOf(Color(0xFFA9DDE8), Color(0xFFB9E2D3), Color(0xFFF8DFC1)),
                listOf(Color(0xFFC2D8F7), Color(0xFFCAD0F4), Color(0xFFE8D7F4)),
                listOf(Color(0xFFF4C7B6), Color(0xFFE9D6A7), Color(0xFFC9D9F0)),
            )
            val palette = palettes[Math.floorMod(song.artworkSeed.hashCode(), palettes.size)]
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = palette,
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.34f),
                    radius = size.minDimension * 0.28f,
                    center = Offset(size.width * 0.72f, size.height * 0.30f),
                )
                drawPath(
                    path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, size.height * 0.76f)
                        quadraticTo(size.width * 0.34f, size.height * 0.50f, size.width * 0.58f, size.height * 0.70f)
                        quadraticTo(size.width * 0.80f, size.height * 0.54f, size.width, size.height * 0.66f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    },
                    color = Color.White.copy(alpha = 0.30f),
                )
            }
        }
    }
}

@Composable
private fun PlayingIndicator(
    isPlaying: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "queueWaveform")
    val bar1Phase by if (isPlaying) {
        infiniteTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(450, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bar1",
        )
    } else {
        remember { mutableFloatStateOf(0.50f) }
    }
    val bar2Phase by if (isPlaying) {
        infiniteTransition.animateFloat(
            initialValue = 0.90f,
            targetValue = 0.40f,
            animationSpec = infiniteRepeatable(
                animation = tween(550, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bar2",
        )
    } else {
        remember { mutableFloatStateOf(0.85f) }
    }
    val bar3Phase by if (isPlaying) {
        infiniteTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(500, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bar3",
        )
    } else {
        remember { mutableFloatStateOf(0.65f) }
    }

    Canvas(
        modifier = modifier.semantics {
            contentDescription = if (isPlaying) "正在播放" else "当前歌曲"
        },
    ) {
        val barWidth = 3.5.dp.toPx()
        val spacing = 3.dp.toPx()
        val totalWidth = barWidth * 3 + spacing * 2
        val startX = (size.width - totalWidth) / 2f
        val heights = listOf(bar1Phase, bar2Phase, bar3Phase)
        val maxHeight = size.height * 0.75f

        heights.forEachIndexed { index, fraction ->
            val h = maxHeight * fraction
            val x = startX + index * (barWidth + spacing)
            val y = (size.height - h) / 2f
            drawRoundRect(
                color = tint,
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

@Composable
private fun CloseGraphic(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        drawLine(
            tint,
            Offset(size.width * 0.22f, size.height * 0.22f),
            Offset(size.width * 0.78f, size.height * 0.78f),
            stroke,
            StrokeCap.Round,
        )
        drawLine(
            tint,
            Offset(size.width * 0.78f, size.height * 0.22f),
            Offset(size.width * 0.22f, size.height * 0.78f),
            stroke,
            StrokeCap.Round,
        )
    }
}

@Composable
private fun DeleteGraphic(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.6.dp.toPx()
        // Bin outline
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.22f, size.height * 0.30f),
            size = Size(size.width * 0.56f, size.height * 0.58f),
            cornerRadius = CornerRadius(size.width * 0.08f),
            style = Stroke(width = stroke),
        )
        // Top lid bar
        drawLine(
            tint,
            Offset(size.width * 0.14f, size.height * 0.30f),
            Offset(size.width * 0.86f, size.height * 0.30f),
            stroke,
            StrokeCap.Round,
        )
        // Lid handle
        drawLine(
            tint,
            Offset(size.width * 0.38f, size.height * 0.18f),
            Offset(size.width * 0.62f, size.height * 0.18f),
            stroke,
            StrokeCap.Round,
        )
        // Inner vertical bars
        drawLine(
            tint,
            Offset(size.width * 0.40f, size.height * 0.46f),
            Offset(size.width * 0.40f, size.height * 0.72f),
            stroke,
            StrokeCap.Round,
        )
        drawLine(
            tint,
            Offset(size.width * 0.60f, size.height * 0.46f),
            Offset(size.width * 0.60f, size.height * 0.72f),
            stroke,
            StrokeCap.Round,
        )
    }
}

internal fun formatQueueDuration(milliseconds: Long?): String {
    val totalSeconds = (milliseconds ?: 0L).coerceAtLeast(0L) / 1_000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
