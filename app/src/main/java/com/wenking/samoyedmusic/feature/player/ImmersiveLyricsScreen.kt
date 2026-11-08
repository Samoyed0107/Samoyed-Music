package com.wenking.samoyedmusic.feature.player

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
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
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
) {
    val canonicalSong = playerState.currentSong
    val song = playerState.currentPresentation
    val palette = song?.let(::playerPaletteFor)

    Box(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer)
            .background(KcpTheme.colors.background),
    ) {
        if (palette != null) {
            PlayerAmbientBackground(palette, Modifier.fillMaxSize())
        }

        KcpPage {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val layoutMode = playerLayoutMode(maxWidth.value)
                val isNarrow = layoutMode == PlayerLayoutMode.Stacked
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
                            visibleLineCount = visibleLineCount,
                            isNarrow = isNarrow,
                            lyricTypography = lyricTypography,
                            onSeek = onSeek,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                        StandardPlayerProgress(state = playerState, onSeek = onSeek)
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
    visibleLineCount: Int,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    isStandardPlayer: Boolean = false,
    onOrdinaryTap: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val content = (state as? PlayerLyricsLoadState.Content)?.lyrics
    if (content != null) {
        ImmersiveLyricBody(
            content = content,
            playbackPositionMs = playbackPositionMs,
            visibleLineCount = visibleLineCount,
            isNarrow = isNarrow,
            lyricTypography = lyricTypography,
            onSeek = onSeek,
            isStandardPlayer = isStandardPlayer,
            onOrdinaryTap = onOrdinaryTap,
            modifier = modifier,
        )
    } else {
        EmptyImmersiveLyrics(checkNotNull(immersiveLyricsPresentationMessage(state)), modifier)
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
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PlayerTopAction(KcpIconGraphic.Back, "返回标准播放器", onBack)

        if (song != null) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClickLabel = "返回标准播放器", onClick = onBack)
                    .padding(horizontal = if (isCompact) KcpSpacing.sm else KcpSpacing.xl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StandardPlayerArtwork(song, if (isCompact) 48.dp else 64.dp)
                Spacer(Modifier.size(if (isCompact) KcpSpacing.sm else KcpSpacing.md))
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
                    ) {
                        Text(
                            text = metadataTitleLabel(song.title),
                            style = if (isCompact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                            color = KcpTheme.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        metadata?.highestKnownQuality
                            ?.let(::playerHighestKnownQualityBadgeLabel)
                            ?.let { label ->
                                PlayerBadge(
                                    text = label,
                                    background = KcpTheme.colors.accentSoft,
                                    foreground = KcpTheme.colors.accent,
                                )
                            }
                        metadata?.runtimeResolvedQuality
                            ?.let(::playerRuntimeResolvedQualityBadgeLabel)
                            ?.let { label ->
                                PlayerBadge(
                                    text = label,
                                    background = KcpTheme.colors.glassStrong,
                                    foreground = KcpTheme.colors.textPrimary,
                                )
                            }
                        metadata?.vipLabel?.let { vipLabel ->
                            PlayerBadge(
                                text = vipLabel,
                                background = Color(0xFFFFE9C8),
                                foreground = Color(0xFFB66E18),
                            )
                        }
                    }
                    Text(
                        metadataArtistLabel(song.artist),
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
    visibleLineCount: Int,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    isStandardPlayer: Boolean = false,
    onOrdinaryTap: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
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
            visibleLineCount,
            isNarrow,
            lyricTypography,
            onSeek,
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
    visibleLineCount: Int,
    isNarrow: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    onSeek: (Long) -> Unit,
    isStandardPlayer: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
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
            val target = (currentLineIndex - visibleLineCount / 2).coerceAtLeast(0)
            // Ordinary line changes glide. Long seeks and first attach must not
            // animate through hundreds of stale lines before catching up.
            if (previousFollowedIndex < 0 ||
                abs(currentLineIndex - previousFollowedIndex) > visibleLineCount
            ) {
                listState.scrollToItem(target)
            } else {
                listState.animateScrollToItem(target)
            }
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
    val lineScale by animateFloatAsState(
        targetValue = if (isCurrent || isCandidate) 1f else if (isStandardPlayer) 0.98f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "lyric-line-focus-scale",
    )
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = minimumHeight).padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        if (isCandidate) {
            Text(formatPlayerTime(line.startPositionMs), style = MaterialTheme.typography.labelLarge, color = KcpTheme.colors.accent)
        } else if (isStandardPlayer) {
            // G04's waveform marks the playing line, distinct from the
            // transient time ruler shown only when the user browses lyrics.
            Row(
                modifier = Modifier.width(20.dp).height(25.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (height in listOf(10.dp, 17.dp, 13.dp)) {
                    Box(
                        Modifier.width(3.dp).height(height)
                            .background(
                                if (isCurrent) KcpTheme.colors.accent else Color.Transparent,
                                RoundedCornerShape(2.dp),
                            ),
                    )
                }
            }
        }
        Column(
            Modifier.weight(1f).graphicsLayer { scaleX = lineScale; scaleY = lineScale },
            horizontalAlignment = if (isStandardPlayer) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            Text(
                text = line.text,
                style = (if (isCurrent || isCandidate) {
                    KcpTheme.lyricTypography.currentLine.copy(
                        fontSize = if (isStandardPlayer) 20.sp else if (isNarrow) 30.sp else 40.sp,
                        lineHeight = if (isStandardPlayer) 27.sp else if (isNarrow) 38.sp else 50.sp,
                    )
                } else {
                    KcpTheme.lyricTypography.surroundingLine.copy(
                        fontSize = if (isStandardPlayer) 14.sp else if (isNarrow) 17.sp else 21.sp,
                        lineHeight = if (isStandardPlayer) 22.sp else if (isNarrow) 23.sp else 29.sp,
                    )
                }).withPageLyricsTypography(lyricTypography),
                color = animatedLineColor,
                fontWeight = if (isCurrent || isCandidate) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = if (isStandardPlayer) TextAlign.Start else TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            line.translation?.let { translation ->
                Text(
                    text = translation,
                    style = KcpTheme.lyricTypography.translation
                        .copy(fontSize = if (isNarrow) 13.sp else 15.sp)
                        .withPageLyricsTypography(lyricTypography),
                    color = animatedLineColor.copy(alpha = animatedLineColor.alpha * 0.64f),
                    textAlign = if (isStandardPlayer) TextAlign.Start else TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (isCandidate) {
            Surface(
                onClick = onCandidateActivated,
                shape = androidx.compose.foundation.shape.CircleShape,
                color = KcpTheme.colors.glassStrong,
                shadowElevation = 2.dp,
                modifier = Modifier.size(48.dp).semantics {
                    contentDescription = "从 ${formatPlayerTime(line.startPositionMs)} 播放"
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("▶", color = KcpTheme.colors.accent, style = MaterialTheme.typography.titleMedium)
                }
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

private fun focusedLyricIndex(layoutInfo: androidx.compose.foundation.lazy.LazyListLayoutInfo): Int? {
    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
    return layoutInfo.visibleItemsInfo.minByOrNull { item ->
        abs((item.offset + item.size / 2) - viewportCenter)
    }?.index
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
