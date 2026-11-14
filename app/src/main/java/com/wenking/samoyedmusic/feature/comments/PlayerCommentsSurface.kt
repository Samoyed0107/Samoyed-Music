package com.wenking.samoyedmusic.feature.comments

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

@Composable
private fun PlayerCommentAvatar(author: CommentAuthor) {
    var avatarLoadFailed by remember(author.avatarUrl) { mutableStateOf(false) }
    val presentation = playerCommentAvatarPresentation(author.avatarUrl, avatarLoadFailed)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(KcpTheme.colors.surfaceElevated)
            .semantics {
                contentDescription = "Avatar for ${author.displayName ?: "Anonymous"}"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "?",
            style = MaterialTheme.typography.labelLarge,
            color = KcpTheme.colors.textSecondary,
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

            val panelShape = RoundedCornerShape(
                topStart = KcpRadii.xl,
                bottomStart = KcpRadii.xl,
                topEnd = KcpRadii.sm,
                bottomEnd = KcpRadii.sm,
            )
            val panelModifier = Modifier
                .align(Alignment.CenterEnd)
                .animateEnterExit(
                    enter = slideInHorizontally(animationSpec = tween(210)) { it },
                    exit = slideOutHorizontally(animationSpec = tween(170)) { it },
                )
                .width(paneWidth)
                .fillMaxHeight()
                .safeDrawingPadding()
                .padding(start = KcpSpacing.xs, top = KcpSpacing.xs, bottom = KcpSpacing.xs)
            val panelContent: @Composable () -> Unit = {
                if (repliesState is PlayerRepliesState.Closed) {
                    androidx.compose.runtime.key(state.target) { CommentsPaneContent(
                        title = title,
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
                        state = repliesState,
                        onBack = onCloseReplies,
                        onDismiss = onDismiss,
                        onRetry = onRetryReplies,
                        onAppend = onAppendReplies,
                    )
                }
            }
            if (applePlayerAppearance) {
                Surface(
                    modifier = panelModifier,
                    shape = panelShape,
                    color = Color(0xE5EDF5FA),
                    border = BorderStroke(1.dp, Color(0xB3FFFFFF)),
                    shadowElevation = 12.dp,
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
            onDismiss = onDismiss,
        )
        MeasuredSelection(
            selected = sorts[pagerState.currentPage],
            modifier = Modifier.padding(horizontal = KcpSpacing.lg),
            indicatorColor = KcpTheme.colors.accentSoft,
            indicatorHeight = null,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                sorts.forEach { sort ->
                    SortButton(
                        label = if (sort == CommentSortMode.Hot) "热门" else "最新",
                        selected = sorts[pagerState.currentPage] == sort,
                        modifier = Modifier.selectionTarget(sort),
                    ) {
                        pagerScope.launch { pagerState.animateScrollToPage(sorts.indexOf(sort)) }
                    }
                }
            }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            key = { sorts[it].name },
        ) { page ->
            CommentsSortPage(
                state = stateForSort(sorts[page]),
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
    onRetry: () -> Unit,
    onAppend: () -> Unit,
    onOpenReplies: (PlayerComment) -> Unit,
) {
    val model = PlayerCommentsSurfaceModel.from(state)
    when (state) {
        PlayerCommentsState.Unavailable -> CenterMessage("当前歌曲暂不支持评论")
        is PlayerCommentsState.Loading -> CenterMessage("正在加载评论…")
        is PlayerCommentsState.Empty -> CenterMessage("暂无评论")
        is PlayerCommentsState.Error -> RetryMessage("评论加载失败", onRetry)
        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                items(model.comments, key = { it.key.providerCommentId }) { comment ->
                    CommentRow(comment = comment, onOpenReplies = onOpenReplies)
                }
                item {
                    when (state) {
                        is PlayerCommentsState.Appending -> CenterMessage("正在加载更多…")
                        is PlayerCommentsState.AppendError -> RetryMessage("加载更多失败", onRetry)
                        is PlayerCommentsState.Content -> if (!state.page.endReached) {
                            TextButton(onClick = onAppend, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                        } else {
                            CenterMessage("已经到底了")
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
    Column(modifier = Modifier.fillMaxSize()) {
        PaneHeader(title = "回复", subtitle = title, onDismiss = onDismiss, onBack = onBack)
        Column(modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm)) {
            Text(parent.author.displayName ?: "Anonymous", fontWeight = FontWeight.SemiBold)
            parent.body?.let { Text(it, color = KcpTheme.colors.textSecondary) }
        }
        when (state) {
            is PlayerRepliesState.Loading -> CenterMessage("正在加载回复…")
            is PlayerRepliesState.Empty -> CenterMessage("暂无回复")
            is PlayerRepliesState.Error -> RetryMessage("回复加载失败", onRetry)
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                items(rows, key = { it.key.providerCommentId }) { reply ->
                    ReplyRow(reply)
                }
                item {
                    when (state) {
                        is PlayerRepliesState.Appending -> CenterMessage("正在加载更多…")
                        is PlayerRepliesState.AppendError -> RetryMessage("加载更多失败", onRetry)
                        is PlayerRepliesState.Content -> if (!state.page.endReached) {
                            TextButton(onClick = onAppend, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                        } else CenterMessage("已经到底了")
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
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = KcpSpacing.lg, end = KcpSpacing.sm, top = KcpSpacing.lg, bottom = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) TextButton(onClick = onBack) { Text("返回") }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = KcpTheme.colors.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary)
        }
        TextButton(onClick = onDismiss) { Text("关闭") }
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
private fun CommentRow(comment: PlayerComment, onOpenReplies: (PlayerComment) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm), verticalAlignment = Alignment.Top) {
        PlayerCommentAvatar(comment.author)
        Column(modifier = Modifier.weight(1f)) {
            Text(comment.author.displayName ?: "Anonymous", fontWeight = FontWeight.SemiBold)
            comment.providerTimestamp?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary) }
            comment.body?.let { Text(it, modifier = Modifier.padding(top = KcpSpacing.xxs)) }
            Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
                Text("赞 ${comment.likeCount}", style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary)
                if (comment.replyCount > 0) {
                    TextButton(onClick = { onOpenReplies(comment) }) { Text("回复 ${comment.replyCount}") }
                } else {
                    Text("回复 0", style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun ReplyRow(reply: CommentReply) {
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm), verticalAlignment = Alignment.Top) {
        PlayerCommentAvatar(reply.author)
        Column(modifier = Modifier.weight(1f)) {
            Text(reply.author.displayName ?: "Anonymous", fontWeight = FontWeight.SemiBold)
            reply.repliedToUserName?.let {
                Text("回复 $it", style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary)
            }
            reply.providerTimestamp?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary) }
            reply.body?.let { Text(it, modifier = Modifier.padding(top = KcpSpacing.xxs)) }
            Text("赞 ${reply.likeCount}", style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun CenterMessage(text: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(KcpSpacing.lg), contentAlignment = Alignment.Center) {
        Text(text, color = KcpTheme.colors.textSecondary)
    }
}

@Composable
private fun RetryMessage(text: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(KcpSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        Text(text, color = KcpTheme.colors.textSecondary)
        Button(onClick = onRetry) { Text("重试") }
    }
}
