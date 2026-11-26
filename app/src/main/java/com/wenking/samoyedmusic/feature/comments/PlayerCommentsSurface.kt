package com.wenking.samoyedmusic.feature.comments

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.playerPaneFromBottom
import com.wenking.samoyedmusic.feature.library.components.PadLibrarySegmentedControl
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import kotlinx.coroutines.launch

data class PlayerCommentsSurfaceModel(
    val totalCount: Int?,
    val comments: List<PlayerComment>,
    val hasWriteControls: Boolean = false,
) {
    companion object {
        fun from(state: PlayerCommentsState): PlayerCommentsSurfaceModel = when (state) {
            is PlayerCommentsState.Content -> PlayerCommentsSurfaceModel(state.page.totalCount, state.page.comments)
            is PlayerCommentsState.Appending -> PlayerCommentsSurfaceModel(state.current.totalCount, state.current.comments)
            is PlayerCommentsState.AppendError -> PlayerCommentsSurfaceModel(state.current.totalCount, state.current.comments)
            else -> PlayerCommentsSurfaceModel(null, emptyList())
        }
    }
}

internal sealed interface PlayerCommentAvatarPresentation {
    data class Remote(val url: String) : PlayerCommentAvatarPresentation
    data object Placeholder : PlayerCommentAvatarPresentation
}

internal fun playerCommentAvatarPresentation(
    avatarUrl: String?,
    loadFailed: Boolean,
): PlayerCommentAvatarPresentation {
    val normalizedUrl = avatarUrl?.trim().orEmpty()
    return if (!loadFailed && normalizedUrl.isNotEmpty()) {
        PlayerCommentAvatarPresentation.Remote(normalizedUrl)
    } else {
        PlayerCommentAvatarPresentation.Placeholder
    }
}

private val LocalCommentsDarkSurface = compositionLocalOf { false }

@Composable
private fun PlayerCommentAvatar(author: CommentAuthor) {
    var avatarLoadFailed by remember(author.avatarUrl) { mutableStateOf(false) }
    val presentation = playerCommentAvatarPresentation(author.avatarUrl, avatarLoadFailed)
    val darkSurface = LocalCommentsDarkSurface.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(
                if (darkSurface) Color.White.copy(alpha = 0.14f)
                else KcpTheme.colors.surfaceElevated,
            )
            .semantics {
                contentDescription = "Avatar for ${author.displayName ?: "Anonymous"}"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "?",
            style = MaterialTheme.typography.labelLarge,
            color = if (darkSurface) Color.White.copy(alpha = 0.72f) else KcpTheme.colors.textSecondary,
        )
        if (presentation is PlayerCommentAvatarPresentation.Remote) {
            AsyncImage(
                model = presentation.url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = { avatarLoadFailed = true },
            )
        }
    }
}

@Composable
fun PlayerCommentsOverlay(
    isOpen: Boolean,
    applePlayerAppearance: Boolean = false,
    title: String,
    state: PlayerCommentsState,
    repliesState: PlayerRepliesState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSort: (CommentSortMode) -> Unit,
    onAppend: () -> Unit,
    onOpenReplies: (PlayerComment) -> Unit,
    onCloseReplies: () -> Unit,
    onRetryReplies: () -> Unit,
    onAppendReplies: () -> Unit,
    modifier: Modifier = Modifier,
    stateForSort: (CommentSortMode) -> PlayerCommentsState = { state },
) {
    AnimatedVisibility(
        visible = isOpen,
        enter = fadeIn(animationSpec = tween(165)),
        exit = fadeOut(animationSpec = tween(145)),
        modifier = modifier,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val interactionSource = remember { MutableInteractionSource() }
            val bottomSheet = playerPaneFromBottom(maxWidth, maxHeight)
            val paneWidth = when {
                maxWidth >= KcpDimensions.expandedWindowWidth -> maxWidth * 0.38f
                maxWidth >= KcpDimensions.mediumWindowWidth -> maxWidth * 0.48f
                else -> maxWidth * 0.88f
            }.coerceAtMost(600.dp)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (applePlayerAppearance) Color(0x6607131B)
                        else Color(0xFFEAF3FF).copy(alpha = 0.58f),
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "关闭评论",
                        onClick = onDismiss,
                    )
                    .semantics {
                        contentDescription = "关闭评论"
                        role = Role.Button
                    },
            )

            val panelShape = if (bottomSheet) RoundedCornerShape(KcpRadii.xl) else RoundedCornerShape(
                topStart = KcpRadii.xl,
                bottomStart = KcpRadii.xl,
                topEnd = KcpRadii.sm,
                bottomEnd = KcpRadii.sm,
            )
            val panelModifier = Modifier
                .align(if (bottomSheet) Alignment.BottomCenter else Alignment.CenterEnd)
                .animateEnterExit(
                    enter = if (bottomSheet)
                        slideInVertically(animationSpec = tween(210)) { it }
                    else slideInHorizontally(animationSpec = tween(210)) { it },
                    exit = if (bottomSheet)
                        slideOutVertically(animationSpec = tween(170)) { it }
                    else slideOutHorizontally(animationSpec = tween(170)) { it },
                )
                .then(if (bottomSheet) {
                    Modifier.fillMaxWidth().fillMaxHeight(0.85f)
                        .safeDrawingPadding().padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                } else {
                    Modifier.width(paneWidth).fillMaxHeight()
                        .safeDrawingPadding().padding(
                            start = KcpSpacing.xs,
                            top = KcpSpacing.xs,
                            bottom = KcpSpacing.xs,
                        )
                })
            val panelContent: @Composable () -> Unit = {
                CompositionLocalProvider(LocalCommentsDarkSurface provides applePlayerAppearance) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (bottomSheet) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 10.dp)
                                    .width(36.dp)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        if (applePlayerAppearance) Color.White.copy(alpha = 0.28f)
                                        else Color(0xFF64748B).copy(alpha = 0.28f),
                                    )
                                    .align(Alignment.CenterHorizontally),
                            )
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (repliesState is PlayerRepliesState.Closed) {
                                androidx.compose.runtime.key(state.target) { CommentsPaneContent(
                                    title = title,
                                    applePlayerAppearance = applePlayerAppearance,
                                    state = state,
                                    stateForSort = stateForSort,
                                    onDismiss = onDismiss,
                                    onRetry = onRetry,
                                    onSort = onSort,
                                    onAppend = onAppend,
                                    onOpenReplies = onOpenReplies,
                                ) }
                            } else {
                                RepliesPaneContent(
                                    title = title,
                                    applePlayerAppearance = applePlayerAppearance,
                                    state = repliesState,
                                    onBack = onCloseReplies,
                                    onDismiss = onDismiss,
                                    onRetry = onRetryReplies,
                                    onAppend = onAppendReplies,
                                )
                            }
                        }
                    }
                }
            }
            if (applePlayerAppearance) {
                Surface(
                    modifier = panelModifier,
                    shape = panelShape,
                    color = Color(0xEB1C1A24),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    shadowElevation = 16.dp,
                    content = panelContent,
                )
            } else {
                KcpGlassSurface(
                    level = GlassLevel.Level2,
                    shape = panelShape,
                    modifier = panelModifier,
                    content = panelContent,
                )
            }
        }
    }
}

@Composable
private fun CommentsPaneContent(
    title: String,
    applePlayerAppearance: Boolean,
    state: PlayerCommentsState,
    stateForSort: (CommentSortMode) -> PlayerCommentsState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSort: (CommentSortMode) -> Unit,
    onAppend: () -> Unit,
    onOpenReplies: (PlayerComment) -> Unit,
) {
    val model = PlayerCommentsSurfaceModel.from(state)
    val selectedSort = when (state) {
        is PlayerCommentsState.Loading -> state.sort
        is PlayerCommentsState.Content -> state.sort
        is PlayerCommentsState.Empty -> state.sort
        is PlayerCommentsState.Error -> state.sort
        is PlayerCommentsState.Appending -> state.sort
        is PlayerCommentsState.AppendError -> state.sort
        PlayerCommentsState.Unavailable -> CommentSortMode.Hot
    }
    val sorts = remember { listOf(CommentSortMode.Hot, CommentSortMode.Latest) }
    val pagerState = rememberPagerState(
        initialPage = sorts.indexOf(selectedSort).coerceAtLeast(0),
        pageCount = { sorts.size },
    )
    val pagerScope = rememberCoroutineScope()
    // Start a provider read only when the gesture or tab animation has settled.
    LaunchedEffect(pagerState.settledPage) {
        val settledSort = sorts[pagerState.settledPage]
        if (settledSort != selectedSort) onSort(settledSort)
    }
    Column(modifier = Modifier.fillMaxSize()) {
        PaneHeader(
            title = "评论",
            subtitle = buildString {
                append(title)
                model.totalCount?.let { append(" · ").append(it) }
            },
            applePlayerAppearance = applePlayerAppearance,
            onDismiss = onDismiss,
        )
        // Switch visual matches Favorite/Purchased, but the pager remains the
        // only selection owner; network reads still start on settledPage.
        PadLibrarySegmentedControl(
            items = sorts,
            selected = sorts[pagerState.currentPage],
            label = { if (it == CommentSortMode.Hot) "热门" else "最新" },
            onSelected = { sort ->
                pagerScope.launch { pagerState.animateScrollToPage(sorts.indexOf(sort)) }
            },
            darkSurface = applePlayerAppearance,
            modifier = Modifier.padding(horizontal = KcpSpacing.lg),
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            key = { sorts[it].name },
        ) { page ->
            CommentsSortPage(
                state = stateForSort(sorts[page]),
                applePlayerAppearance = applePlayerAppearance,
                onRetry = onRetry,
                onAppend = onAppend,
                onOpenReplies = onOpenReplies,
            )
        }
    }
}

@Composable
private fun CommentsSortPage(
    state: PlayerCommentsState,
    applePlayerAppearance: Boolean,
    onRetry: () -> Unit,
    onAppend: () -> Unit,
    onOpenReplies: (PlayerComment) -> Unit,
) {
    val model = PlayerCommentsSurfaceModel.from(state)
    val actionColor = commentsActionColor(applePlayerAppearance)
    when (state) {
        PlayerCommentsState.Unavailable -> CenterMessage("当前歌曲暂不支持评论", applePlayerAppearance)
        is PlayerCommentsState.Loading -> CenterMessage("正在加载评论…", applePlayerAppearance)
        is PlayerCommentsState.Empty -> CenterMessage("暂无评论", applePlayerAppearance)
        is PlayerCommentsState.Error -> RetryMessage("评论加载失败", applePlayerAppearance, onRetry)
        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                items(model.comments, key = { it.key.providerCommentId }) { comment ->
                    CommentRow(
                        comment = comment,
                        applePlayerAppearance = applePlayerAppearance,
                        onOpenReplies = onOpenReplies,
                    )
                }
                item {
                    when (state) {
                        is PlayerCommentsState.Appending -> CenterMessage("正在加载更多…", applePlayerAppearance)
                        is PlayerCommentsState.AppendError -> RetryMessage("加载更多失败", applePlayerAppearance, onRetry)
                        is PlayerCommentsState.Content -> if (!state.page.endReached) {
                            TextButton(
                                onClick = onAppend,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.textButtonColors(contentColor = actionColor),
                            ) { Text("加载更多") }
                        } else {
                            CenterMessage("已经到底了", applePlayerAppearance)
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun RepliesPaneContent(
    title: String,
    applePlayerAppearance: Boolean,
    state: PlayerRepliesState,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onAppend: () -> Unit,
) {
    val parent = when (state) {
        is PlayerRepliesState.Loading -> state.parent
        is PlayerRepliesState.Content -> state.parent
        is PlayerRepliesState.Empty -> state.parent
        is PlayerRepliesState.Error -> state.parent
        is PlayerRepliesState.Appending -> state.parent
        is PlayerRepliesState.AppendError -> state.parent
        PlayerRepliesState.Closed -> return
    }
    val rows = when (state) {
        is PlayerRepliesState.Content -> state.page.replies
        is PlayerRepliesState.Appending -> state.current.replies
        is PlayerRepliesState.AppendError -> state.current.replies
        else -> emptyList()
    }
    val primaryColor = commentsPrimaryTextColor(applePlayerAppearance)
    val secondaryColor = commentsSecondaryTextColor(applePlayerAppearance)
    val actionColor = commentsActionColor(applePlayerAppearance)
    Column(modifier = Modifier.fillMaxSize()) {
        PaneHeader(
            title = "回复",
            subtitle = title,
            applePlayerAppearance = applePlayerAppearance,
            onDismiss = onDismiss,
            onBack = onBack,
        )
        Column(modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm)) {
            Text(parent.author.displayName ?: "Anonymous", fontWeight = FontWeight.SemiBold, color = primaryColor)
            parent.body?.let { Text(it, color = secondaryColor) }
        }
        when (state) {
            is PlayerRepliesState.Loading -> CenterMessage("正在加载回复…", applePlayerAppearance)
            is PlayerRepliesState.Empty -> CenterMessage("暂无回复", applePlayerAppearance)
            is PlayerRepliesState.Error -> RetryMessage("回复加载失败", applePlayerAppearance, onRetry)
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                items(rows, key = { it.key.providerCommentId }) { reply ->
                    ReplyRow(reply, applePlayerAppearance)
                }
                item {
                    when (state) {
                        is PlayerRepliesState.Appending -> CenterMessage("正在加载更多…", applePlayerAppearance)
                        is PlayerRepliesState.AppendError -> RetryMessage("加载更多失败", applePlayerAppearance, onRetry)
                        is PlayerRepliesState.Content -> if (!state.page.endReached) {
                            TextButton(
                                onClick = onAppend,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.textButtonColors(contentColor = actionColor),
                            ) { Text("加载更多") }
                        } else CenterMessage("已经到底了", applePlayerAppearance)
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneHeader(
    title: String,
    subtitle: String,
    applePlayerAppearance: Boolean,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val primaryColor = commentsPrimaryTextColor(applePlayerAppearance)
    val secondaryColor = commentsSecondaryTextColor(applePlayerAppearance)
    val actionColor = commentsActionColor(applePlayerAppearance)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = KcpSpacing.lg, end = KcpSpacing.sm, top = KcpSpacing.lg, bottom = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            TextButton(
                onClick = onBack,
                colors = ButtonDefaults.textButtonColors(contentColor = actionColor),
            ) { Text("返回") }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = primaryColor)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = secondaryColor)
        }
        TextButton(
            onClick = onDismiss,
            colors = ButtonDefaults.textButtonColors(contentColor = actionColor),
        ) { Text("关闭") }
    }
}

@Composable
private fun SortButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.clip(RoundedCornerShape(KcpRadii.pill)),
    ) {
        Text(label)
    }
}

@Composable
private fun CommentRow(
    comment: PlayerComment,
    applePlayerAppearance: Boolean,
    onOpenReplies: (PlayerComment) -> Unit,
) {
    val primaryColor = commentsPrimaryTextColor(applePlayerAppearance)
    val secondaryColor = commentsSecondaryTextColor(applePlayerAppearance)
    val actionColor = commentsActionColor(applePlayerAppearance)
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm), verticalAlignment = Alignment.Top) {
        PlayerCommentAvatar(comment.author)
        Column(modifier = Modifier.weight(1f)) {
            Text(comment.author.displayName ?: "Anonymous", fontWeight = FontWeight.SemiBold, color = primaryColor)
            comment.providerTimestamp?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = secondaryColor) }
            comment.body?.let { Text(it, color = primaryColor, modifier = Modifier.padding(top = KcpSpacing.xxs)) }
            Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("赞 ${comment.likeCount}", style = MaterialTheme.typography.bodySmall, color = secondaryColor)
                if (comment.replyCount > 0) {
                    TextButton(
                        onClick = { onOpenReplies(comment) },
                        colors = ButtonDefaults.textButtonColors(contentColor = actionColor),
                    ) { Text("回复 ${comment.replyCount}") }
                } else {
                    Text("回复 0", style = MaterialTheme.typography.bodySmall, color = secondaryColor)
                }
            }
        }
    }
}

@Composable
private fun ReplyRow(reply: CommentReply, applePlayerAppearance: Boolean) {
    val primaryColor = commentsPrimaryTextColor(applePlayerAppearance)
    val secondaryColor = commentsSecondaryTextColor(applePlayerAppearance)
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm), verticalAlignment = Alignment.Top) {
        PlayerCommentAvatar(reply.author)
        Column(modifier = Modifier.weight(1f)) {
            Text(reply.author.displayName ?: "Anonymous", fontWeight = FontWeight.SemiBold, color = primaryColor)
            reply.repliedToUserName?.let {
                Text("回复 $it", style = MaterialTheme.typography.bodySmall, color = secondaryColor)
            }
            reply.providerTimestamp?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = secondaryColor) }
            reply.body?.let { Text(it, color = primaryColor, modifier = Modifier.padding(top = KcpSpacing.xxs)) }
            Text("赞 ${reply.likeCount}", style = MaterialTheme.typography.bodySmall, color = secondaryColor)
        }
    }
}

@Composable
private fun CenterMessage(text: String, applePlayerAppearance: Boolean) {
    val secondaryColor = commentsSecondaryTextColor(applePlayerAppearance)
    Box(modifier = Modifier.fillMaxWidth().padding(KcpSpacing.lg), contentAlignment = Alignment.Center) {
        Text(text, color = secondaryColor)
    }
}

@Composable
private fun RetryMessage(text: String, applePlayerAppearance: Boolean, onRetry: () -> Unit) {
    val secondaryColor = commentsSecondaryTextColor(applePlayerAppearance)
    val actionColor = commentsActionColor(applePlayerAppearance)
    Column(
        modifier = Modifier.fillMaxWidth().padding(KcpSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        Text(text, color = secondaryColor)
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(
                containerColor = actionColor,
                contentColor = if (applePlayerAppearance) Color(0xFF0F172A) else Color.White,
            ),
        ) { Text("重试") }
    }
}

@Composable
private fun commentsPrimaryTextColor(applePlayerAppearance: Boolean): Color =
    if (applePlayerAppearance) Color.White else KcpTheme.colors.textPrimary

@Composable
private fun commentsSecondaryTextColor(applePlayerAppearance: Boolean): Color =
    if (applePlayerAppearance) Color.White.copy(alpha = 0.65f) else KcpTheme.colors.textSecondary

@Composable
private fun commentsActionColor(applePlayerAppearance: Boolean): Color =
    if (applePlayerAppearance) Color(0xFF64D2FF) else MaterialTheme.colorScheme.primary
