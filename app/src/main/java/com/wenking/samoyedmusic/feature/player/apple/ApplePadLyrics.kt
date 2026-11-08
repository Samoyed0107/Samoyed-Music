package com.wenking.samoyedmusic.feature.player.apple

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.feature.player.LyricsBrowseSession
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.feature.player.TimedLyricWord
import com.wenking.samoyedmusic.feature.player.formatPlayerTime
import com.wenking.samoyedmusic.feature.player.presentationMessage
import com.wenking.samoyedmusic.feature.player.withPageLyricsTypography
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

private const val APPLE_LYRICS_BROWSE_TIMEOUT_MS = 5000L

/**
 * Auxiliary Lyrics Toggle Button ("音" / "译") with Apple glass pill styling.
 *
 * Implements mutually exclusive three-state toggle:
 * - When translation only: shows "译"
 * - When romanization only: shows "音"
 * - When both: shows "音" and "译"
 * - Defaults to unselected. Clicking active deselects back to ORIGINAL.
 */
@Composable
fun AppleLyricsDisplayToggle(
    capabilities: LyricsDisplayCapabilities,
    currentMode: LyricsDisplayMode,
    onToggle: (LyricsDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showTranslation = capabilities.translation
    val showRomanization = capabilities.romanization
    if (!showTranslation && !showRomanization) return

    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = Color(0x1FFFFFFF),
        border = BorderStroke(1.dp, Color(0x2EFFFFFF)),
        shadowElevation = 2.dp,
        modifier = modifier.height(34.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            if (showRomanization) {
                val isActive = currentMode == LyricsDisplayMode.ROMANIZATION
                Box(
                    modifier = Modifier
                        .size(width = 28.dp, height = 28.dp)
                        .clip(CircleShape)
                        .background(if (isActive) Color(0x38FFFFFF) else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.ROMANIZATION) }
                        .semantics {
                            contentDescription = if (isActive) "关闭音译歌词" else "显示音译歌词"
                            selected = isActive
                            role = Role.Button
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "音",
                        color = if (isActive) Color.White else Color(0xB3FFFFFF),
                        fontSize = 13.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }

            if (showTranslation) {
                val isActive = currentMode == LyricsDisplayMode.TRANSLATION
                Box(
                    modifier = Modifier
                        .size(width = 28.dp, height = 28.dp)
                        .clip(CircleShape)
                        .background(if (isActive) Color(0x38FFFFFF) else Color.Transparent)
                        .clickable { onToggle(LyricsDisplayMode.TRANSLATION) }
                        .semantics {
                            contentDescription = if (isActive) "关闭翻译歌词" else "显示翻译歌词"
                            selected = isActive
                            role = Role.Button
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "译",
                        color = if (isActive) Color.White else Color(0xB3FFFFFF),
                        fontSize = 13.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * Continuous Word-by-Word Highlighting Text.
 *
 * Provides a fluid horizontal gradient illumination across words based on exact playback time.
 * When playback pauses, the illumination freezes; when resumed, it continues.
 * On seek, it snaps immediately.
 */
@Composable
fun AppleWordByWordText(
    words: List<TimedLyricWord>,
    lineStartMs: Long,
    playbackPositionMs: Long,
    baseStyle: TextStyle,
    textAlign: TextAlign = TextAlign.Start,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (textAlign == TextAlign.Center) Arrangement.Center else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (word in words) {
            val wordStart = lineStartMs + word.offsetMs
            val wordEnd = wordStart + word.durationMs
            val wordDuration = word.durationMs.coerceAtLeast(1L)

            if (playbackPositionMs >= wordEnd) {
                // Completed word: fully illuminated white
                Text(
                    text = word.text,
                    style = baseStyle.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    ),
                )
            } else if (playbackPositionMs < wordStart) {
                // Future word: dim translucent white
                Text(
                    text = word.text,
                    style = baseStyle.copy(
                        color = Color(0x73FFFFFF),
                        fontWeight = FontWeight.Normal,
                    ),
                )
            } else {
                // Active singing word: smooth progressive gradient brush
                val progress = ((playbackPositionMs - wordStart).toFloat() / wordDuration.toFloat()).coerceIn(0.01f, 0.99f)
                Text(
                    text = word.text,
                    style = baseStyle.copy(
                        brush = Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0.00f to Color.White,
                                progress to Color.White,
                                (progress + 0.04f).coerceAtMost(1f) to Color(0x73FFFFFF),
                                1.00f to Color(0x73FFFFFF),
                            ),
                        ),
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
        }
    }
}

/**
 * Single Apple Music Lyric Row in the cascading viewport.
 */
@Composable
fun AppleTimedLyricRow(
    line: TimedLyricLine,
    distanceFromActive: Int,
    isActive: Boolean,
    isCandidate: Boolean,
    playbackPositionMs: Long,
    lyricTypography: PageLyricsTypographyPreference,
    onSeekCandidate: () -> Unit,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
    isLandscape: Boolean = false,
) {
    // Cascading scale: active is largest, decreasing with distance
    val targetScale = when {
        isActive -> 1.05f
        isCandidate -> 1.02f
        distanceFromActive == 1 -> 0.95f
        distanceFromActive == 2 -> 0.88f
        else -> 0.82f
    }
    val animatedScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "lyricScale",
    )

    // Cascading opacity & color
    val targetColor = when {
        isActive -> Color.White
        isCandidate -> Color(0xFFFFD54F)
        distanceFromActive == 1 -> Color(0xD9FFFFFF)
        distanceFromActive == 2 -> Color(0xADFFFFFF)
        distanceFromActive == 3 -> Color(0x85FFFFFF)
        distanceFromActive == 4 -> Color(0x66FFFFFF)
        else -> Color(0x40FFFFFF)
    }
    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "lyricColor",
    )

    // Cascading blur effect: distant lines are softly blurred
    val blurRadius: Dp = when {
        isActive || isCandidate || distanceFromActive <= 1 -> 0.dp
        distanceFromActive == 2 -> 0.6.dp
        distanceFromActive == 3 -> 1.2.dp
        else -> 2.0.dp
    }

    // Font size matching Figma (Pad Portrait A/B focal ~34sp, landscape C ~38sp)
    val baseFontSize = if (isLandscape) {
        when {
            isActive -> 36.sp
            distanceFromActive == 1 -> 28.sp
            distanceFromActive == 2 -> 24.sp
            else -> 20.sp
        }
    } else {
        when {
            isActive -> 32.sp
            distanceFromActive == 1 -> 26.sp
            distanceFromActive == 2 -> 22.sp
            else -> 18.sp
        }
    }

    val lyricStyle = TextStyle(
        fontSize = baseFontSize,
        lineHeight = (baseFontSize.value * 1.35f).sp,
        fontWeight = if (isActive || isCandidate) FontWeight.Bold else FontWeight.Medium,
    ).withPageLyricsTypography(lyricTypography)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = animatedScale
                scaleY = animatedScale
            }
            .then(if (blurRadius > 0.dp) Modifier.blur(blurRadius) else Modifier)
            .padding(vertical = 12.dp),
        horizontalAlignment = if (textAlign == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        // Candidate Timeline Rule (Shown only when user is manually scrolling)
        if (isCandidate) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Candidate Timestamp
                Text(
                    text = formatPlayerTime(line.startPositionMs),
                    color = Color(0xFFFFD54F),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )

                // Horizontal subtle timeline ruler
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(2.dp),
                ) {
                    drawLine(
                        color = Color(0x66FFD54F),
                        start = Offset(0f, size.height / 2f),
                        end = Offset(size.width, size.height / 2f),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                // Seek Play Button
                Surface(
                    onClick = onSeekCandidate,
                    shape = CircleShape,
                    color = Color(0x38FFFFFF),
                    border = BorderStroke(1.dp, Color(0x4DFFFFFF)),
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Canvas(modifier = Modifier.size(10.dp, 12.dp)) {
                            val path = Path().apply {
                                moveTo(0f, 0f)
                                lineTo(size.width, size.height / 2f)
                                lineTo(0f, size.height)
                                close()
                            }
                            drawPath(path = path, color = Color.White)
                        }
                    }
                }
            }
        }

        // Main Lyric Text (Word-by-word if available on active line, else line-level)
        if (isActive && line.words.isNotEmpty()) {
            AppleWordByWordText(
                words = line.words,
                lineStartMs = line.startPositionMs,
                playbackPositionMs = playbackPositionMs,
                baseStyle = lyricStyle,
                textAlign = textAlign,
            )
        } else {
            Text(
                text = line.text,
                style = lyricStyle,
                color = animatedColor,
                textAlign = textAlign,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isActive) {
                            Modifier.shadow(
                                elevation = 12.dp,
                                ambientColor = Color(0x59FFFFFF),
                                spotColor = Color(0x59FFFFFF),
                            )
                        } else {
                            Modifier
                        },
                    ),
            )
        }

        // Auxiliary Romanization (if active)
        line.romanization?.let { romanization ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = romanization,
                color = if (isActive) Color(0xD9FFFFFF) else Color(0x80FFFFFF),
                fontSize = (baseFontSize.value * 0.58f).sp,
                fontWeight = FontWeight.Normal,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Auxiliary Translation (if active)
        line.translation?.let { translation ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = translation,
                color = if (isActive) Color(0xD9FFFFFF) else Color(0x80FFFFFF),
                fontSize = (baseFontSize.value * 0.58f).sp,
                fontWeight = FontWeight.Normal,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Full Immersive Cascading Lyrics Presentation with user manual scroll & seek.
 */
@Composable
fun AppleImmersiveLyricsView(
    lyricsState: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
    isLandscape: Boolean = false,
) {
    val lyricsContent = (lyricsState as? PlayerLyricsLoadState.Content)?.lyrics

    when (lyricsContent) {
        is LyricsContent.Timed -> {
            AppleTimedLyricsViewport(
                lyrics = lyricsContent,
                playbackPositionMs = playbackPositionMs,
                lyricTypography = lyricTypography,
                onSeek = onSeek,
                modifier = modifier,
                textAlign = textAlign,
                isLandscape = isLandscape,
            )
        }
        is LyricsContent.PlainText -> {
            LazyColumn(
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 64.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                itemsIndexed(lyricsContent.lines) { _, line ->
                    Text(
                        text = line,
                        color = Color(0xB3FFFFFF),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = textAlign,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        else -> {
            val message = lyricsState.presentationMessage() ?: "暂无歌词"
            Box(
                modifier = modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = message,
                    color = Color(0x80FFFFFF),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun AppleTimedLyricsViewport(
    lyrics: LyricsContent.Timed,
    playbackPositionMs: Long,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
    isLandscape: Boolean = false,
) {
    val listState = rememberLazyListState()
    var browseSession by remember(lyrics) { mutableStateOf(LyricsBrowseSession()) }
    var previousActiveIndex by remember(lyrics) { mutableIntStateOf(-1) }
    val currentLineIndex = lyrics.currentLineIndex(playbackPositionMs)

    // User scroll detector: transitions into browsing mode
    val scrollConnection = remember(lyrics, listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && abs(available.y) > 0.5f) {
                    val candidate = focusedViewportLineIndex(listState.layoutInfo.visibleItemsInfo.map { it.index }, listState.layoutInfo.viewportEndOffset / 2)
                        ?: currentLineIndex
                    browseSession = browseSession.browse(candidate, lyrics.lines.size)
                }
                return Offset.Zero
            }
        }
    }

    // Following Mode: smooth scroll active line into focus
    LaunchedEffect(currentLineIndex, browseSession.isBrowsing) {
        if (!browseSession.isBrowsing) {
            val targetOffset = (currentLineIndex - 2).coerceAtLeast(0)
            if (previousActiveIndex < 0 || abs(currentLineIndex - previousActiveIndex) > 4) {
                listState.scrollToItem(targetOffset)
            } else {
                listState.animateScrollToItem(targetOffset)
            }
            previousActiveIndex = currentLineIndex
        }
    }

    // Browsing candidate line tracking
    LaunchedEffect(listState, browseSession.isBrowsing) {
        snapshotFlow {
            val items = listState.layoutInfo.visibleItemsInfo
            if (items.isEmpty()) null else items[items.size / 2].index
        }.distinctUntilChanged()
            .collect { candidate ->
                if (browseSession.isBrowsing && candidate != null) {
                    browseSession = browseSession.browse(candidate, lyrics.lines.size)
                }
            }
    }

    // Inactivity timeout: return to following after 5 seconds of idle browsing
    LaunchedEffect(browseSession.isBrowsing, browseSession.candidateLineIndex) {
        if (browseSession.isBrowsing) {
            val candidateSnap = browseSession.candidateLineIndex
            delay(APPLE_LYRICS_BROWSE_TIMEOUT_MS)
            if (browseSession.isBrowsing && browseSession.candidateLineIndex == candidateSnap) {
                browseSession = browseSession.returnToRealtime()
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollConnection),
            contentPadding = PaddingValues(
                horizontal = if (isLandscape) 40.dp else 24.dp,
                vertical = 120.dp,
            ),
        ) {
            itemsIndexed(
                items = lyrics.lines,
                key = { index, line -> "$index:${line.startPositionMs}" },
            ) { index, line ->
                val isActive = index == currentLineIndex
                val isCandidate = browseSession.isBrowsing && browseSession.candidateLineIndex == index

                AppleTimedLyricRow(
                    line = line,
                    distanceFromActive = abs(index - currentLineIndex),
                    isActive = isActive,
                    isCandidate = isCandidate,
                    playbackPositionMs = playbackPositionMs,
                    lyricTypography = lyricTypography,
                    textAlign = textAlign,
                    isLandscape = isLandscape,
                    onSeekCandidate = {
                        val request = browseSession.activateCandidate(lyrics) ?: return@AppleTimedLyricRow
                        onSeek(request.positionMs)
                        browseSession = browseSession.returnToRealtime()
                    },
                )
            }
        }

        // Floating Return-to-Realtime Pill
        AnimatedVisibility(
            visible = browseSession.isBrowsing,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 32.dp),
        ) {
            AppleGlassPill(
                onClick = { browseSession = browseSession.returnToRealtime() },
                contentDescription = "返回实时播放歌词",
            ) {
                Text(
                    text = "返回实时歌词",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun focusedViewportLineIndex(visibleIndices: List<Int>, midpoint: Int): Int? {
    if (visibleIndices.isEmpty()) return null
    return visibleIndices[visibleIndices.size / 2]
}
