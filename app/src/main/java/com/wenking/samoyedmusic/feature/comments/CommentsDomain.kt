package com.wenking.samoyedmusic.feature.comments

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult

@Immutable data class CommentResourceRef(val providerResourceId: String) { init { require(providerResourceId.isNotBlank()) } }
@Immutable data class CommentKey(val resource: CommentResourceRef, val providerCommentId: String) { init { require(providerCommentId.isNotBlank()) } }
@Immutable data class CommentAuthor(val providerUserId: String?, val displayName: String?, val avatarUrl: String?)
@Immutable data class PlayerComment(val key: CommentKey, val author: CommentAuthor, val body: String?, val providerTimestamp: String?, val likeCount: Int, val replyCount: Int)
enum class CommentSortMode { Hot, Latest }
@Immutable data class CommentsPage(val resource: CommentResourceRef, val comments: List<PlayerComment>, val totalCount: Int?, val cacheTimeSeconds: Int?, val endReached: Boolean)

sealed interface CommentsEligibility {
    data class Available(val mixSongId: String) : CommentsEligibility
    data object Unavailable : CommentsEligibility
}

fun commentsEligibility(song: Song): CommentsEligibility {
    val ref = RemoteCatalogRef.parseCanonicalId(song.id) ?: return CommentsEligibility.Unavailable
    return if (ref.provider == RemoteCatalogProvider.Kugou && ref.entityKind == RemoteCatalogEntityKind.Song) {
        CommentsEligibility.Available(ref.nativeId)
    } else {
        CommentsEligibility.Unavailable
    }
}

fun interface CommentsRepository {
    suspend fun load(song: Song, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage>
}
