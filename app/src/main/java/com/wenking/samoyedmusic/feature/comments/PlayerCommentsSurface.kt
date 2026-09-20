package com.wenking.samoyedmusic.feature.comments

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.KcpTheme

data class PlayerCommentsSurfaceModel(val totalCount: Int?, val comments: List<PlayerComment>, val hasWriteControls: Boolean = false) {
    companion object { fun from(state: PlayerCommentsState): PlayerCommentsSurfaceModel = when (state) { is PlayerCommentsState.Content -> PlayerCommentsSurfaceModel(state.page.totalCount, state.page.comments); is PlayerCommentsState.Appending -> PlayerCommentsSurfaceModel(state.current.totalCount, state.current.comments); is PlayerCommentsState.AppendError -> PlayerCommentsSurfaceModel(state.current.totalCount, state.current.comments); else -> PlayerCommentsSurfaceModel(null, emptyList()) } }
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
            .size(32.dp)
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

@Composable fun PlayerCommentsSurface(state: PlayerCommentsState, onRetry: () -> Unit, onSort: (CommentSortMode) -> Unit, onAppend: () -> Unit) {
    val model = PlayerCommentsSurfaceModel.from(state)
    Column {
        Text("Comments${model.totalCount?.let { " ($it)" }.orEmpty()}")
        Button(onClick = { onSort(CommentSortMode.Hot) }) { Text("Hot") }; Button(onClick = { onSort(CommentSortMode.Latest) }) { Text("Latest") }
        when (state) { is PlayerCommentsState.Loading -> Text("Loading"); is PlayerCommentsState.Empty -> Text("No comments"); is PlayerCommentsState.Error -> Button(onClick = onRetry) { Text("Retry") }; is PlayerCommentsState.Appending -> Text("Loading more"); is PlayerCommentsState.AppendError -> Button(onClick = onRetry) { Text("Retry") }; else -> Unit }
        model.comments.forEach { comment ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                PlayerCommentAvatar(comment.author)
                Column(modifier = Modifier.weight(1f)) {
                    Text(comment.author.displayName ?: "Anonymous")
                    Text(comment.providerTimestamp.orEmpty())
                    comment.body?.let { Text(it) }
                    Text("Likes ${comment.likeCount}  Replies ${comment.replyCount}")
                }
            }
        }
        if (state is PlayerCommentsState.Content && !state.page.endReached) Button(onClick = onAppend) { Text("Load more") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerCommentsOverlay(
    state: PlayerCommentsState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSort: (CommentSortMode) -> Unit,
    onAppend: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = KcpTheme.colors.glassStrong,
    ) {
        PlayerCommentsSurface(
            state = state,
            onRetry = onRetry,
            onSort = onSort,
            onAppend = onAppend,
        )
    }
}
