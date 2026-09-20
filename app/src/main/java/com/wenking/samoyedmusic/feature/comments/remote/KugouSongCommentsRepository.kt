package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.comments.CommentKey
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.CommentsRepository
import com.wenking.samoyedmusic.feature.comments.commentsEligibility

internal class KugouSongCommentsRepository(
    private val source: Source,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : CommentsRepository {
    internal fun interface Source { suspend fun load(mixSongId: String, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> }
    private data class CacheKey(val resource: CommentResourceRef, val sort: CommentSortMode, val page: Int, val size: Int)
    private data class Cached(val page: CommentsPage, val expiresAtMillis: Long)
    private val cache = mutableMapOf<CacheKey, Cached>()
    private val resourceBySong = mutableMapOf<String, CommentResourceRef>()
    private val idsBySongAndSort = mutableMapOf<Pair<String, CommentSortMode>, MutableSet<CommentKey>>()

    override suspend fun load(song: Song, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
        val mixSongId = (commentsEligibility(song) as? com.wenking.samoyedmusic.feature.comments.CommentsEligibility.Available)?.mixSongId
            ?: return RemoteDataResult.Failure(RemoteDataError.NotFound)
        require(page >= 1); require(pageSize in 1..100)
        resourceBySong[mixSongId]?.let { resource -> cache[CacheKey(resource, sortMode, page, pageSize)]?.takeIf { it.expiresAtMillis > nowMillis() }?.let { return RemoteDataResult.Success(it.page) } }
        return when (val loaded = source.load(mixSongId, sortMode, page, pageSize)) {
            is RemoteDataResult.Failure -> loaded
            is RemoteDataResult.Success -> {
                val raw = loaded.value
                resourceBySong[mixSongId] = raw.resource
                val seen = idsBySongAndSort.getOrPut(mixSongId to sortMode) { linkedSetOf() }
                if (page == 1) seen.clear()
                val newRows = raw.comments.filter { seen.add(it.key) }
                val end = raw.endReached || raw.comments.isEmpty() || raw.comments.size < pageSize || (raw.comments.isNotEmpty() && newRows.isEmpty())
                val projected = raw.copy(comments = newRows, endReached = end)
                raw.cacheTimeSeconds?.coerceIn(1, 300)?.let { seconds -> cache[CacheKey(raw.resource, sortMode, page, pageSize)] = Cached(projected, nowMillis() + seconds * 1_000L) }
                RemoteDataResult.Success(projected)
            }
        }
    }
}

internal class KugouSongCommentsRemoteSource(
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    private val factory: KugouSongCommentsRequestFactory = KugouSongCommentsRequestFactory(KugouAnonymousContext()),
    private val parser: KugouSongCommentsResponseParser = KugouSongCommentsResponseParser(),
) : KugouSongCommentsRepository.Source {
    override suspend fun load(mixSongId: String, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
        val resolved = httpClient.execute(factory.create(mixSongId, sortMode, page, pageSize)).toCommentsPage()
        val lookupPage = when (resolved) {
            is RemoteDataResult.Failure -> return resolved
            is RemoteDataResult.Success -> resolved.value
        }
        return httpClient.execute(factory.createRanked(lookupPage.resource, sortMode, page, pageSize)).toCommentsPage()
    }
    private fun RemoteDataResult<com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse>.toCommentsPage(): RemoteDataResult<CommentsPage> = when (this) {
        is RemoteDataResult.Failure -> this
        is RemoteDataResult.Success -> when (value.statusCode) {
            in 200..299 -> parser.parse(value.body)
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
