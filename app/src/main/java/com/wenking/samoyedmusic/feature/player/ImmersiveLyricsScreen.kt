package com.wenking.samoyedmusic.feature.player

import android.content.res.Configuration
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun ImmersiveLyricsScreen(
    playerState: PlayerUiState,
    lyricsState: PlayerLyricsLoadState,
    favoriteMembership: (Song) -> AccountFavoriteMembership,
    isFavoriteActionEnabled: (Song) -> Boolean,
    onFavorite: (Song) -> Unit,
    lyricTypography: PageLyricsTypographyPreference,
    onBack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    commentsEnabled: Boolean,
    onComments: () -> Unit,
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
    onArtistClick: (ArtistRef) -> Unit = {},
) {
    val canonicalSong = playerState.currentSong
    val song = playerState.currentPresentation
    val palette = song?.let(::playerPaletteFor)

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val isPhone = configuration.smallestScreenWidthDp < 600
    if (isPhone) {
        com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativePlayerScreen(
            surface = PlayerSurface.ImmersiveLyrics,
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
            onLyrics = onBack,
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer)
            .background(KcpTheme.colors.background),
    ) {
        if (palette != null) {
            PlayerAmbientBackground(palette, Modifier.fillMaxSize())
        }

        KcpPage(modifier = Modifier.safeDrawingPadding()) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val layoutMode = playerLayoutMode(maxWidth.value)
                val isNarrow = layoutMode == PlayerLayoutMode.Stacked
                val isPortraitPad = configuration.orientation == Configuration.ORIENTATION_PORTRAIT ||
                    (maxHeight > maxWidth && configuration.orientation != Configuration.ORIENTATION_LANDSCAPE)
                val isCompactHeight = maxHeight < 640.dp
                val visibleLineCount = immersiveVisibleLyricLineCount(layoutMode, maxHeight.value)
                val verticalPadding = if (isCompactHeight) KcpSpacing.sm else KcpSpacing.xl

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = verticalPadding),
                ) {
                    ImmersiveLyricsHeader(
                        song = song,
                        metadata = playerMetadataPresentation(playerState),
                        isCompact = isNarrow || isCompactHeight,
                        onBack = onBack,
                        onDismissPlayer = onDismissPlayer,
                        onMore = onMore,
                    )

                    if (song == null) {
                        EmptyImmersiveLyrics(
                            message = "暂无正在播放的歌曲",
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    } else {
                        PlayerLyricsBody(
                            state = lyricsState,
                            playbackPositionMs = playerState.currentPositionMs,
                            playbackIsPlaying = playerState.isPlaying,
                            visibleLineCount = visibleLineCount,
                            isNarrow = isNarrow,
                            lyricTypography = lyricTypography,
                            onSeek = onSeek,
                            onLyricPlay = onLyricPlay,
                            lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                            lyricsDisplayMode = lyricsDisplayMode,
                            onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                        StandardPlayerProgress(
                            state = playerState,
                            onSeek = onSeek,
                            stackedTimeLabels = isPortraitPad,
                        )
                        Spacer(
                            Modifier.height(if (isCompactHeight) KcpSpacing.xxs else KcpSpacing.md),
                        )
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

internal fun immersiveLyricsPresentationMessage(state: PlayerLyricsLoadState): String? = state.presentationMessage()

@Composable
internal fun PlayerLyricsBody(
    state: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    playbackIsPlaying: Boolean,
    visibleLineCount: Int,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    isStandardPlayer: Boolean = false,
    onOrdinaryTap: (() -> Unit)? = null,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities = LyricsDisplayCapabilities(),
    lyricsDisplayMode: LyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit = {},
    modifier: Modifier = Modifier,
    onLyricPlay: (Long) -> Unit = onSeek,
) {
    Box(modifier = modifier) {
        val content = (state as? PlayerLyricsLoadState.Content)?.lyrics
        if (content != null) {
            ImmersiveLyricBody(
                content = content,
                playbackPositionMs = playbackPositionMs,
                playbackIsPlaying = playbackIsPlaying,
                visibleLineCount = visibleLineCount,
                isNarrow = isNarrow,
                lyricTypography = lyricTypography,
                onSeek = onSeek,
                onLyricPlay = onLyricPlay,
                isStandardPlayer = isStandardPlayer,
                onOrdinaryTap = onOrdinaryTap,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            EmptyImmersiveLyrics(checkNotNull(immersiveLyricsPresentationMessage(state)), Modifier.fillMaxSize())
        }
        if (!isNarrow && (lyricsDisplayCapabilities.translation || lyricsDisplayCapabilities.romanization)) {
            LyricsDisplayControl(
                capabilities = lyricsDisplayCapabilities,
                currentMode = lyricsDisplayMode,
                onToggle = onToggleLyricsDisplayMode,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = if (isStandardPlayer) 16.dp else 24.dp, bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun ImmersiveLyricsHeader(
    song: PlaybackPresentation?,
    metadata: PlayerMetadataPresentation?,
    isCompact: Boolean,
    onBack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
) {
    var moreAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }
    Row(
        modifier = Modifier.fillMaxWidth().height(52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerTopAction(
            graphic = KcpIconGraphic.Back,
            contentDescription = "返回标准播放器",
            onClick = onBack,
            buttonSize = 44.dp,
        )

        if (song != null) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClickLabel = "返回标准播放器", onClick = onBack)
                    .padding(horizontal = if (isCompact) 12.dp else 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StandardPlayerArtwork(
                    song = song,
                    size = if (isCompact) 44.dp else 56.dp,
                    cornerRadius = 12.dp,
                )
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = metadataTitleLabel(song.title),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isCompact) 15.sp else 17.sp,
                        ),
                        color = Color(0xFF0F1729),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = metadataArtistLabel(song.artist),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                            ),
                            color = Color(0xFF64748B),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        metadata?.highestKnownQuality
                            ?.let(::playerHighestKnownQualityBadgeLabel)
                            ?.let { label ->
                                PlayerBadge(
                                    text = label,
                                    background = Color(0xCCF0F9FF),
                                    foreground = Color(0xFF0284C7),
                                    border = BorderStroke(1.dp, Color(0xFF37B8EC)),
                                )
                            }
                        metadata?.runtimeResolvedQuality
                            ?.let(::playerRuntimeResolvedQualityBadgeLabel)
                            ?.let { label ->
                                PlayerBadge(
                                    text = label,
                                    background = Color(0xCCF0F9FF),
                                    foreground = Color(0xFF0284C7),
                                    border = BorderStroke(1.dp, Color(0xFF37B8EC)),
                                )
                            }
                        metadata?.vipLabel?.let { vipLabel ->
                            PlayerBadge(
                                text = vipLabel,
                                background = Color(0xE5FEF08A),
                                foreground = Color(0xFF713F12),
                                border = BorderStroke(1.dp, Color(0xFFEAB308)),
                            )
                        }
                    }
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }

        SafePlayerDismissHandle(
            onDismiss = onDismissPlayer,
            modifier = Modifier.widthIn(min = 72.dp, max = 112.dp),
        )
        PlayerTopAction(
            graphic = KcpIconGraphic.More,
            contentDescription = "更多",
            onClick = { moreAnchor?.let(onMore) },
            buttonSize = 44.dp,
            modifier = Modifier.onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                moreAnchor = SongOverflowAnchor(
                    bounds.left.roundToInt(),
                    bounds.top.roundToInt(),
                    bounds.right.roundToInt(),
                    bounds.bottom.roundToInt(),
                )
            },
        )
    }
}

@Composable
internal fun ImmersiveLyricBody(
    content: LyricsContent,
    playbackPositionMs: Long,
    playbackIsPlaying: Boolean,
    visibleLineCount: Int,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    isStandardPlayer: Boolean = false,
    onOrdinaryTap: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onLyricPlay: (Long) -> Unit = onSeek,
) {
    val interactiveModifier = if (onOrdinaryTap == null) {
        modifier
    } else {
        modifier.standardLyricAreaTapGesture(onOrdinaryTap)
    }
    when (content) {
        is LyricsContent.Timed -> TimedImmersiveLyrics(
            content,
            playbackPositionMs,
            playbackIsPlaying,
            visibleLineCount,
            isNarrow,
            lyricTypography,
            onLyricPlay,
            isStandardPlayer,
            interactiveModifier,
        )
        is LyricsContent.PlainText -> PlainTextImmersiveLyrics(content, isNarrow, lyricTypography, interactiveModifier)
        LyricsContent.None -> EmptyImmersiveLyrics("暂无歌词", interactiveModifier)
    }
}

private fun Modifier.standardLyricAreaTapGesture(onOrdinaryTap: () -> Unit): Modifier = pointerInput(onOrdinaryTap) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var maximumMovementPx = 0f
        var childConsumed = down.isConsumed
        var pressed = true
        while (pressed) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            maximumMovementPx = maxOf(maximumMovementPx, (change.position - down.position).getDistance())
            childConsumed = childConsumed || change.isConsumed
            pressed = change.pressed
        }
        dispatchStandardLyricAreaGesture(
            result = resolveStandardLyricAreaGesture(
                movementDp = maximumMovementPx / density,
                childConsumedGesture = childConsumed,
                touchSlopDp = viewConfiguration.touchSlop / density,
            ),
            onOpenImmersive = onOrdinaryTap,
        )
    }
}

@Composable
private fun TimedImmersiveLyrics(
    lyrics: LyricsContent.Timed,
    playbackPositionMs: Long,
    playbackIsPlaying: Boolean,
    visibleLineCount: Int,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    isStandardPlayer: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val framePosition = rememberKaraokeFramePosition(playbackPositionMs, playbackIsPlaying, lyrics)
    var browseSession by remember(lyrics) { mutableStateOf(LyricsBrowseSession()) }
    var previousFollowedIndex by remember(lyrics) { mutableIntStateOf(-1) }
    val currentLineIndex = lyrics.currentLineIndex(playbackPositionMs)
    val browseConnection = remember(lyrics, listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && abs(available.y) > 0.5f) {
                    focusedLyricIndex(listState.layoutInfo)?.let { candidate ->
                        browseSession = browseSession.browse(candidate, lyrics.lines.size)
                    }
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(currentLineIndex, browseSession.isBrowsing, visibleLineCount) {
        if (!browseSession.isBrowsing) {
            listState.followLyricLine(
                index = currentLineIndex,
                previousIndex = previousFollowedIndex,
                largeJumpDistance = visibleLineCount,
            )
            previousFollowedIndex = currentLineIndex
        }
    }
    LaunchedEffect(listState, browseSession.isBrowsing) {
        snapshotFlow { focusedLyricIndex(listState.layoutInfo) }
            .distinctUntilChanged()
            .collect { candidate ->
                if (browseSession.isBrowsing && candidate != null) {
                    browseSession = browseSession.browse(candidate, lyrics.lines.size)
                }
            }
    }
    LaunchedEffect(browseSession.isBrowsing, browseSession.candidateLineIndex) {
        if (browseSession.isBrowsing) {
            val candidateAtRest = browseSession.candidateLineIndex
            delay(LYRICS_BROWSE_INACTIVITY_TIMEOUT_MS)
            if (browseSession.isBrowsing && browseSession.candidateLineIndex == candidateAtRest) {
                browseSession = browseSession.returnToRealtime()
            }
        }
    }

    BoxWithConstraints(modifier) {
        val lineSlotHeight = (maxHeight / visibleLineCount).coerceAtLeast(if (isStandardPlayer) 48.dp else 56.dp)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(browseConnection)
                .semantics { contentDescription = "沉浸歌词，可上下滚动浏览" },
            contentPadding = PaddingValues(
                horizontal = if (isNarrow) KcpSpacing.sm else KcpSpacing.huge,
                vertical = KcpSpacing.xs,
            ),
        ) {
            itemsIndexed(
                items = lyrics.lines,
                key = { index, line -> "$index:${line.startPositionMs}" },
            ) { index, line ->
                TimedLyricRow(
                    line = line,
                    distanceFromCurrent = abs(index - currentLineIndex),
                    isCurrent = index == currentLineIndex,
                    isCandidate = browseSession.isBrowsing && browseSession.candidateLineIndex == index,
                    isNarrow = isNarrow,
                    lyricTypography = lyricTypography,
                    minimumHeight = lineSlotHeight,
                    isStandardPlayer = isStandardPlayer,
                    framePosition = framePosition,
                    onCandidateActivated = {
                        val request = browseSession.activateCandidate(lyrics) ?: return@TimedLyricRow
                        onSeek(request.positionMs)
                        browseSession = browseSession.returnToRealtime()
                    },
                )
            }
        }

        if (browseSession.isBrowsing) {
            KcpGlassSurface(
                level = GlassLevel.Level1,
                shape = RoundedCornerShape(KcpRadii.pill),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = KcpSpacing.md),
            ) {
                TextButton(
                    onClick = { browseSession = browseSession.returnToRealtime() },
                    modifier = Modifier.semantics {
                        contentDescription = "返回实时歌词，不跳转播放位置"
                    },
                ) { Text("返回实时歌词") }
            }
        }
    }
}

@Composable
private fun TimedLyricRow(
    line: TimedLyricLine,
    distanceFromCurrent: Int,
    isCurrent: Boolean,
    isCandidate: Boolean,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    minimumHeight: Dp,
    isStandardPlayer: Boolean,
    framePosition: State<Long>,
    onCandidateActivated: () -> Unit,
) {
    val lineColor = when {
        isCandidate -> KcpTheme.colors.accent
        isCurrent -> KcpTheme.colors.textPrimary
        else -> KcpTheme.colors.textSecondary.copy(
            alpha = when (distanceFromCurrent.coerceAtMost(5)) {
                1 -> 0.72f
                2 -> 0.50f
                3 -> 0.34f
                4 -> 0.24f
                else -> 0.17f
            },
        )
    }
    val animatedLineColor by animateColorAsState(
        targetValue = lineColor,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "lyric-line-focus-color",
    )
    AnchoredLyricRow(
        isCandidate = isCandidate,
        lineStartMs = line.startPositionMs,
        onCandidateActivated = onCandidateActivated,
        accentColor = KcpTheme.colors.accent,
        minimumHeight = minimumHeight,
        compact = isNarrow,
        modifier = Modifier.fillMaxWidth().padding(horizontal = KcpSpacing.xs),
    ) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val lyricStyle = KcpTheme.lyricTypography.currentLine.copy(
                fontSize = if (isStandardPlayer) 20.sp else if (isNarrow) 26.sp else 28.sp,
                lineHeight = if (isStandardPlayer) 27.sp else if (isNarrow) 34.sp else 38.sp,
                fontWeight = FontWeight.SemiBold,
            ).withPageLyricsTypography(lyricTypography)

            if (isCurrent && !isCandidate && line.words.isNotEmpty()) {
                StableKaraokeText(
                    words = line.words,
                    lineStartMs = line.startPositionMs,
                    framePosition = framePosition,
                    activeColor = if (isStandardPlayer) Color(0xFF111827) else Color(0xFF080F24),
                    inactiveColor = Color(0xFF8A9CAD),
                    textStyle = lyricStyle,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(
                    text = line.text,
                    style = lyricStyle,
                    color = animatedLineColor,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            line.romanization?.let { romanization ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = romanization,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = if (isStandardPlayer) 11.sp else 13.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = if (isCurrent || isCandidate) Color(0xFF00A8FF) else Color(0xFF94A3B8),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            line.translation?.let { translation ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = translation,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = if (isStandardPlayer) 11.sp else 13.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = if (isCurrent || isCandidate) Color(0xFF334155) else Color(0xFF64748B),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PlainTextImmersiveLyrics(
    lyrics: LyricsContent.PlainText,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.semantics {
            contentDescription = "纯文本歌词，可上下滚动；不支持逐行跳转"
        },
        contentPadding = PaddingValues(
            horizontal = if (isNarrow) KcpSpacing.lg else KcpSpacing.huge,
            vertical = KcpSpacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
    ) {
        itemsIndexed(lyrics.lines) { _, line ->
            Text(
                text = line,
                style = KcpTheme.lyricTypography.surroundingLine
                    .copy(
                        fontSize = if (isNarrow) 19.sp else 23.sp,
                        lineHeight = if (isNarrow) 29.sp else 34.sp,
                    )
                    .withPageLyricsTypography(lyricTypography),
                color = KcpTheme.colors.textSecondary.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun EmptyImmersiveLyrics(message: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(message, style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textSecondary)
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

private const val LYRICS_BROWSE_INACTIVITY_TIMEOUT_MS = 6_000L
