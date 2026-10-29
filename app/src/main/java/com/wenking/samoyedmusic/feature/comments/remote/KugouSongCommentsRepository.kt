package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.comments.CommentKey
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.CommentsRepository
import com.wenking.samoyedmusic.feature.comments.CommentsTarget
import com.wenking.samoyedmusic.feature.comments.CommentsTargetKey
import com.wenking.samoyedmusic.feature.comments.RepliesPage
import com.wenking.samoyedmusic.feature.comments.key

internal class KugouSongCommentsRepository(
    private val source: Source,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : CommentsRepository {
    internal interface Source {
        suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage>
        suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int): RemoteDataResult<RepliesPage>
    }

    private data class CacheKey(
        val target: CommentsTargetKey,
        val resource: CommentResourceRef,
        val sort: CommentSortMode,
        val page: Int,
        val size: Int,
    )
    private data class ReplyCacheKey(
        val target: CommentsTargetKey,
        val resource: CommentResourceRef,
        val parentCommentId: String,
        val page: Int,
        val size: Int,
    )
    private data class CachedPage(val page: CommentsPage, val expiresAtMillis: Long)
    private data class CachedReplies(val page: RepliesPage, val expiresAtMillis: Long)

    private val resourceByTarget = mutableMapOf<CommentsTargetKey, CommentResourceRef>()
    private val cache = mutableMapOf<CacheKey, CachedPage>()
    private val replyCache = mutableMapOf<ReplyCacheKey, CachedReplies>()
    private val idsByResourceAndSort = mutableMapOf<Triple<CommentsTargetKey, CommentResourceRef, CommentSortMode>, MutableSet<CommentKey>>()
    private val replyIdsByThread = mutableMapOf<Triple<CommentsTargetKey, CommentResourceRef, String>, MutableSet<CommentKey>>()

    override suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
        require(page >= 1)
        require(pageSize in 1..100)
        val targetKey = target.key()
        resourceByTarget[targetKey]?.let { resource ->
            cache[CacheKey(targetKey, resource, sortMode, page, pageSize)]
                ?.takeIf { it.expiresAtMillis > nowMillis() }
                ?.let { return RemoteDataResult.Success(projectPage(targetKey, sortMode, page, pageSize, it.page)) }
        }
        return when (val loaded = source.load(target, sortMode, page, pageSize)) {
            is RemoteDataResult.Failure -> loaded
            is RemoteDataResult.Success -> {
                val raw = loaded.value
                if (raw.resource.backend != target.backend) return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                val previousResource = resourceByTarget[targetKey]
                if (page > 1 && previousResource != null && previousResource != raw.resource) {
                    return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                }
                if (page == 1 && previousResource != null && previousResource != raw.resource) {
                    invalidateTarget(targetKey)
                }
                resourceByTarget[targetKey] = raw.resource
                raw.cacheTimeSeconds?.coerceIn(1, 300)?.let { seconds ->
                    cache[CacheKey(targetKey, raw.resource, sortMode, page, pageSize)] =
                        CachedPage(raw, nowMillis() + seconds * 1_000L)
                }
                RemoteDataResult.Success(projectPage(targetKey, sortMode, page, pageSize, raw))
            }
        }
    }

    override suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int): RemoteDataResult<RepliesPage> {
        require(parentCommentId.isNotBlank())
        require(page >= 1)
        require(pageSize in 1..100)
        if (resource.backend != target.backend) return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val targetKey = target.key()
        val cacheKey = ReplyCacheKey(targetKey, resource, parentCommentId, page, pageSize)
        replyCache[cacheKey]?.takeIf { it.expiresAtMillis > nowMillis() }?.let {
            return RemoteDataResult.Success(projectReplies(targetKey, resource, parentCommentId, page, pageSize, it.page))
        }
        return when (val loaded = source.loadReplies(target, resource, parentCommentId, page, pageSize)) {
            is RemoteDataResult.Failure -> loaded
            is RemoteDataResult.Success -> {
                val raw = loaded.value
                if (raw.resource != resource || raw.parentCommentId != parentCommentId) {
                    return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                }
                raw.cacheTimeSeconds?.coerceIn(1, 300)?.let { seconds ->
                    replyCache[cacheKey] = CachedReplies(raw, nowMillis() + seconds * 1_000L)
                }
                RemoteDataResult.Success(projectReplies(targetKey, resource, parentCommentId, page, pageSize, raw))
            }
        }
    }

    private fun projectPage(
        targetKey: CommentsTargetKey,
        sortMode: CommentSortMode,
        page: Int,
        pageSize: Int,
        raw: CommentsPage,
    ): CommentsPage {
        val seen = idsByResourceAndSort.getOrPut(Triple(targetKey, raw.resource, sortMode)) { linkedSetOf() }
        if (page == 1) seen.clear()
        val rows = raw.comments.filter { seen.add(it.key) }
        return raw.copy(
            comments = rows,
            endReached = raw.endReached ||
                raw.comments.isEmpty() ||
                raw.comments.size < pageSize ||
                (raw.comments.isNotEmpty() && rows.isEmpty()),
        )
    }

    private fun projectReplies(
        targetKey: CommentsTargetKey,
        resource: CommentResourceRef,
        parentCommentId: String,
        page: Int,
        pageSize: Int,
        raw: RepliesPage,
    ): RepliesPage {
        val seen = replyIdsByThread.getOrPut(Triple(targetKey, resource, parentCommentId)) { linkedSetOf() }
        if (page == 1) seen.clear()
        val rows = raw.replies.filter { seen.add(it.key) }
        return raw.copy(
            replies = rows,
            endReached = raw.endReached ||
                raw.replies.isEmpty() ||
                raw.replies.size < pageSize ||
                (raw.replies.isNotEmpty() && rows.isEmpty()),
        )
    }

    private fun invalidateTarget(targetKey: CommentsTargetKey) {
        resourceByTarget.remove(targetKey)
        cache.keys.removeAll { it.target == targetKey }
        replyCache.keys.removeAll { it.target == targetKey }
        idsByResourceAndSort.keys.removeAll { it.first == targetKey }
        replyIdsByThread.keys.removeAll { it.first == targetKey }
    }
}

internal class KugouSongCommentsRemoteSource(
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    private val factory: KugouSongCommentsRequestFactory = KugouSongCommentsRequestFactory(KugouAnonymousContext()),
    private val parser: KugouSongCommentsResponseParser = KugouSongCommentsResponseParser(),
) : KugouSongCommentsRepository.Source {
    private val pinnedResources = mutableMapOf<CommentsTargetKey, CommentResourceRef>()

    override suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
        val targetKey = target.key()
        val pinned = synchronized(pinnedResources) { pinnedResources[targetKey] }
        val resource = if (page > 1 && pinned != null) {
            pinned
        } else {
            val discovery = httpClient.execute(factory.create(target, 1, pageSize)).toCommentsPage(target)
            when (discovery) {
                is RemoteDataResult.Failure -> return discovery
                is RemoteDataResult.Success -> discovery.value.resource.also { discovered ->
                    synchronized(pinnedResources) { pinnedResources[targetKey] = discovered }
                }
            }
        }
        return httpClient.execute(factory.createRanked(target, resource, sortMode, page, pageSize))
            .toCommentsPage(target, resource)
    }

    override suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int): RemoteDataResult<RepliesPage> =
        when (val response = httpClient.execute(factory.createReplies(target, resource, parentCommentId, page, pageSize))) {
            is RemoteDataResult.Failure -> response
            is RemoteDataResult.Success -> when (response.value.statusCode) {
                in 200..299 -> parser.parseReplies(response.value.body, target.backend, resource, parentCommentId)
                401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
                403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
                404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
                429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
                else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.value.statusCode}"))
            }
        }

    private fun RemoteDataResult<com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse>.toCommentsPage(
        target: CommentsTarget,
        fallbackResource: CommentResourceRef? = null,
    ): RemoteDataResult<CommentsPage> = when (this) {
        is RemoteDataResult.Failure -> this
        is RemoteDataResult.Success -> when (value.statusCode) {
            in 200..299 -> parser.parse(value.body, target.backend, fallbackResource)
            401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
            404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
            429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
            else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${value.statusCode}"))
        }
    }
}

internal fun defaultKugouSongCommentsRepository(): CommentsRepository =
    KugouSongCommentsRepository(KugouSongCommentsRemoteSource())
