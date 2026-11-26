package com.wenking.samoyedmusic.feature.comments

import androidx.compose.runtime.Immutable
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext

@Immutable
sealed interface CommentSongLocator {
    val value: String

    @Immutable
    data class MixSongId(override val value: String) : CommentSongLocator {
        init { require(value.isPositiveProviderId()) }
    }

    @Immutable
    data class AlbumAudioId(override val value: String) : CommentSongLocator {
        init { require(value.isPositiveProviderId()) }
    }
}

@Immutable
data class CommentsTarget(
    val backend: KugouBackend,
    val locator: CommentSongLocator,
    val occurrenceId: PlaybackQueueEntryId,
)

@Immutable
data class CommentsTargetKey(
    val backend: KugouBackend,
    val locator: CommentSongLocator,
)

fun CommentsTarget.key(): CommentsTargetKey = CommentsTargetKey(backend, locator)

fun resolveCommentsTarget(
    entry: PlaybackQueueEntry?,
    managedCommentIdentity: KugouRemoteBinding? = null,
): CommentsTarget? {
    entry ?: return null
    val binding = if (entry.source == PlaybackQueueSource.ManagedDownload) {
        managedCommentIdentity
    } else {
        entry.remoteBinding
    } ?: return null
    val backend = (binding.provenance as? KugouBackendProvenance.Known)?.backend ?: return null
    val identity = binding.nativeIdentity
    val locator = when (entry.source) {
        PlaybackQueueSource.RemoteCatalog -> {
            if (entry.sourceContext != PlaybackSourceContext.RemoteResolution) return null
            val song = entry.song ?: return null
            val canonical = RemoteCatalogRef.parseCanonicalId(song.id)
                ?.takeIf {
                    it.provider == RemoteCatalogProvider.Kugou &&
                        it.entityKind == RemoteCatalogEntityKind.Song
                }
                ?: return null
            if (identity.value != canonical.nativeId || !identity.value.isPositiveProviderId()) return null
            when (identity.role) {
                KugouNativeIdentityRole.MIX_SONG_ID -> CommentSongLocator.MixSongId(identity.value)
                KugouNativeIdentityRole.ALBUM_AUDIO_ID -> {
                    if (song.providerAlbumAudioId != identity.value) return null
                    CommentSongLocator.AlbumAudioId(identity.value)
                }
                else -> return null
            }
        }
        PlaybackQueueSource.ProviderNativeRemote -> {
            val context = entry.sourceContext as? PlaybackSourceContext.KugouProviderNativeResolution ?: return null
            if (entry.song != null) return null
            if (identity.role != KugouNativeIdentityRole.ALBUM_AUDIO_ID) return null
            if (identity.value != context.providerAlbumAudioId || !identity.value.isPositiveProviderId()) return null
            CommentSongLocator.AlbumAudioId(identity.value)
        }
        PlaybackQueueSource.ManagedDownload -> {
            // The matched download supplies comment identity without converting
            // a local audio source into a remote playback source.
            if (entry.remoteBinding != null || entry.sourceContext !is PlaybackSourceContext.LocalMediaLocation) return null
            val song = entry.song ?: return null
            when (identity.role) {
                KugouNativeIdentityRole.MIX_SONG_ID -> {
                    val canonical = RemoteCatalogRef.parseCanonicalId(song.id)
                        ?.takeIf {
                            it.provider == RemoteCatalogProvider.Kugou &&
                                it.entityKind == RemoteCatalogEntityKind.Song
                        } ?: return null
                    if (canonical.nativeId != identity.value || !identity.value.isPositiveProviderId()) return null
                    CommentSongLocator.MixSongId(identity.value)
                }
                KugouNativeIdentityRole.ALBUM_AUDIO_ID ->
                    CommentSongLocator.AlbumAudioId(identity.value)
                else -> return null
            }
        }
        PlaybackQueueSource.PrivateMusicCloud,
        PlaybackQueueSource.LocalLibrary,
        -> return null
    }
    return CommentsTarget(backend, locator, entry.occurrenceId)
}

@Immutable
data class CommentResourceRef(
    val providerResourceId: String,
    val backend: KugouBackend? = null,
) {
    init { require(providerResourceId.isPositiveProviderId()) }
}

@Immutable
data class CommentKey(
    val resource: CommentResourceRef,
    val providerCommentId: String,
) {
    init { require(providerCommentId.isNotBlank()) }
}

@Immutable
data class CommentAuthor(
    val providerUserId: String?,
    val displayName: String?,
    val avatarUrl: String?,
)

@Immutable
data class PlayerComment(
    val key: CommentKey,
    val author: CommentAuthor,
    val body: String?,
    val providerTimestamp: String?,
    val likeCount: Int,
    val replyCount: Int,
)

enum class CommentSortMode { Hot, Latest }

@Immutable
data class CommentsPage(
    val resource: CommentResourceRef,
    val comments: List<PlayerComment>,
    val totalCount: Int?,
    val cacheTimeSeconds: Int?,
    val endReached: Boolean,
)

@Immutable
data class CommentReply(
    val key: CommentKey,
    val author: CommentAuthor,
    val body: String?,
    val providerTimestamp: String?,
    val likeCount: Int,
    val repliedToUserId: String?,
    val repliedToUserName: String?,
    val repliedToContent: String?,
)

@Immutable
data class RepliesPage(
    val resource: CommentResourceRef,
    val parentCommentId: String,
    val replies: List<CommentReply>,
    val totalCount: Int?,
    val cacheTimeSeconds: Int?,
    val endReached: Boolean,
)

@Immutable
data class CommentThreadKey(
    val target: CommentsTargetKey,
    val resource: CommentResourceRef,
    val parentCommentId: String,
) {
    init { require(parentCommentId.isNotBlank()) }
}

sealed interface CommentsEligibility {
    data class Available(val mixSongId: String) : CommentsEligibility
    data object Unavailable : CommentsEligibility
}

fun commentsEligibility(song: Song): CommentsEligibility {
    val ref = RemoteCatalogRef.parseCanonicalId(song.id) ?: return CommentsEligibility.Unavailable
    return if (
        ref.provider == RemoteCatalogProvider.Kugou &&
        ref.entityKind == RemoteCatalogEntityKind.Song &&
        ref.nativeId.isPositiveProviderId()
    ) {
        CommentsEligibility.Available(ref.nativeId)
    } else {
        CommentsEligibility.Unavailable
    }
}

interface CommentsRepository {
    suspend fun load(
        target: CommentsTarget,
        sortMode: CommentSortMode,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<CommentsPage>

    suspend fun loadReplies(
        target: CommentsTarget,
        resource: CommentResourceRef,
        parentCommentId: String,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<RepliesPage>
}

internal fun String.isPositiveProviderId(): Boolean =
    toLongOrNull()?.let { it > 0L } == true
