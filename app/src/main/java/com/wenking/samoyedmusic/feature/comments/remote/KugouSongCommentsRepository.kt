package com.wenking.samoyedmusic.feature.comments.remote

import com.google.gson.JsonParser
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
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import com.wenking.samoyedmusic.diagnostics.RuntimeFinalState
import com.wenking.samoyedmusic.diagnostics.RuntimeIdentityType
import com.wenking.samoyedmusic.diagnostics.RuntimeParserOutcome

internal class KugouSongCommentsRepository(
    private val source: Source,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : CommentsRepository {
    internal interface Source {
        suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage>
        suspend fun load(
            target: CommentsTarget,
            sortMode: CommentSortMode,
            page: Int,
            pageSize: Int,
            committedResource: CommentResourceRef?,
        ): RemoteDataResult<CommentsPage> = load(target, sortMode, page, pageSize)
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
    private data class ResourceAuthorityLease(
        val generation: Long,
        val committedResource: CommentResourceRef?,
    )

    private val resourceAuthorityLock = Any()
    private val resourceByTarget = mutableMapOf<CommentsTargetKey, CommentResourceRef>()
    private val resourceGenerationByTarget = mutableMapOf<CommentsTargetKey, Long>()
    private val cache = mutableMapOf<CacheKey, CachedPage>()
    private val replyCache = mutableMapOf<ReplyCacheKey, CachedReplies>()
    private val idsByResourceAndSort = mutableMapOf<Triple<CommentsTargetKey, CommentResourceRef, CommentSortMode>, MutableSet<CommentKey>>()
    private val replyIdsByThread = mutableMapOf<Triple<CommentsTargetKey, CommentResourceRef, String>, MutableSet<CommentKey>>()

    override suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
        require(page >= 1)
        require(pageSize in 1..100)
        val targetKey = target.key()
        val authority = synchronized(resourceAuthorityLock) {
            if (page == 1) {
                val generation = (resourceGenerationByTarget[targetKey] ?: 0L) + 1L
                resourceGenerationByTarget[targetKey] = generation
                ResourceAuthorityLease(generation, resourceByTarget[targetKey])
            } else {
                val committed = resourceByTarget[targetKey]
                    ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                ResourceAuthorityLease(resourceGenerationByTarget[targetKey] ?: 0L, committed)
            }
        }
        synchronized(resourceAuthorityLock) {
            if (resourceGenerationByTarget[targetKey] == authority.generation) {
                authority.committedResource?.let { resource ->
                    cache[CacheKey(targetKey, resource, sortMode, page, pageSize)]
                        ?.takeIf { it.expiresAtMillis > nowMillis() }
                        ?.let {
                            return RemoteDataResult.Success(
                                projectPage(targetKey, sortMode, page, pageSize, it.page),
                            )
                        }
                }
            }
        }
        return when (
            val loaded = source.load(
                target = target,
                sortMode = sortMode,
                page = page,
                pageSize = pageSize,
                committedResource = authority.committedResource.takeIf { page > 1 },
            )
        ) {
            is RemoteDataResult.Failure -> loaded
            is RemoteDataResult.Success -> {
                val raw = loaded.value
                if (raw.resource.backend != target.backend) return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                synchronized(resourceAuthorityLock) {
                    if (resourceGenerationByTarget[targetKey] != authority.generation) {
                        return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                    }
                    val committed = resourceByTarget[targetKey]
                    if (page > 1 && (committed != authority.committedResource || raw.resource != committed)) {
                        return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                    }
                    if (page == 1 && committed != null && committed != raw.resource) {
                        invalidateTargetCaches(targetKey)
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
    }

    override suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int): RemoteDataResult<RepliesPage> {
        require(parentCommentId.isNotBlank())
        require(page >= 1)
        require(pageSize in 1..100)
        if (resource.backend != target.backend) return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val targetKey = target.key()
        val authority = synchronized(resourceAuthorityLock) {
            val committed = resourceByTarget[targetKey]
            if (committed != null && committed != resource) {
                return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            }
            ResourceAuthorityLease(resourceGenerationByTarget[targetKey] ?: 0L, committed)
        }
        val cacheKey = ReplyCacheKey(targetKey, resource, parentCommentId, page, pageSize)
        synchronized(resourceAuthorityLock) {
            replyCache[cacheKey]?.takeIf { it.expiresAtMillis > nowMillis() }?.let {
                return RemoteDataResult.Success(
                    projectReplies(targetKey, resource, parentCommentId, page, pageSize, it.page),
                )
            }
        }
        return when (val loaded = source.loadReplies(target, resource, parentCommentId, page, pageSize)) {
            is RemoteDataResult.Failure -> loaded
            is RemoteDataResult.Success -> {
                val raw = loaded.value
                if (raw.resource != resource || raw.parentCommentId != parentCommentId) {
                    return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                }
                synchronized(resourceAuthorityLock) {
                    if ((resourceGenerationByTarget[targetKey] ?: 0L) != authority.generation ||
                        resourceByTarget[targetKey] != authority.committedResource
                    ) {
                        return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                    }
                    raw.cacheTimeSeconds?.coerceIn(1, 300)?.let { seconds ->
                        replyCache[cacheKey] = CachedReplies(raw, nowMillis() + seconds * 1_000L)
                    }
                    RemoteDataResult.Success(
                        projectReplies(targetKey, resource, parentCommentId, page, pageSize, raw),
                    )
                }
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

    private fun invalidateTargetCaches(targetKey: CommentsTargetKey) {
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
    override suspend fun load(
        target: CommentsTarget,
        sortMode: CommentSortMode,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<CommentsPage> = load(target, sortMode, page, pageSize, committedResource = null)

    override suspend fun load(
        target: CommentsTarget,
        sortMode: CommentSortMode,
        page: Int,
        pageSize: Int,
        committedResource: CommentResourceRef?,
    ): RemoteDataResult<CommentsPage> {
        val resource = if (page > 1) {
            committedResource
                ?.takeIf { it.backend == target.backend }
                ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } else {
            val discoveryWire = httpClient.execute(factory.create(target, 1, pageSize))
            val discovery = discoveryWire.toCommentsPage(target)
            diagnoseComments("DISCOVERY", target, discoveryWire, discovery, discovery = true, ranked = false)
            when (discovery) {
                is RemoteDataResult.Failure -> return discovery
                is RemoteDataResult.Success -> discovery.value.resource
            }
        }
        val rankedWire = httpClient.execute(factory.createRanked(target, resource, sortMode, page, pageSize))
        val ranked = rankedWire.toCommentsPage(target, resource)
        diagnoseComments("RANKED", target, rankedWire, ranked, discovery = false, ranked = true)
        return ranked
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

    private fun diagnoseComments(
        stage: String,
        target: CommentsTarget,
        wire: RemoteDataResult<com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse>,
        parsed: RemoteDataResult<CommentsPage>,
        discovery: Boolean,
        ranked: Boolean,
    ) {
        val response = (wire as? RemoteDataResult.Success)?.value
        val error = (parsed as? RemoteDataResult.Failure)?.error
        response?.let { RuntimeClosureDiagnostics.commentsWireShape(stage, target.backend, it.statusCode, it.body) }
        RuntimeClosureDiagnostics.comments(
            stage = stage,
            backend = target.backend,
            targetValid = true,
            identityType = when (target.locator) {
                is CommentSongLocator.MixSongId -> RuntimeIdentityType.MIX_SONG_ID
                is CommentSongLocator.AlbumAudioId -> RuntimeIdentityType.ALBUM_AUDIO_ID
            },
            discovery = discovery,
            ranked = ranked,
            httpStatus = response?.statusCode,
            businessStatus = response?.body?.safeCommentBusinessStatus(),
            parserOutcome = when {
                wire is RemoteDataResult.Failure -> RuntimeParserOutcome.TRANSPORT_FAILURE
                parsed is RemoteDataResult.Success -> RuntimeParserOutcome.SUCCESS
                error is RemoteDataError.ProviderFailure -> RuntimeParserOutcome.PROVIDER_FAILURE
                else -> RuntimeParserOutcome.INVALID_RESPONSE
            },
            finalState = when {
                parsed is RemoteDataResult.Success && parsed.value.comments.isEmpty() -> RuntimeFinalState.EMPTY
                parsed is RemoteDataResult.Success -> RuntimeFinalState.READY
                else -> RuntimeFinalState.ERROR
            },
        )
    }
}

private fun String.safeCommentBusinessStatus(): Int? = runCatching {
    val root = JsonParser.parseString(this).takeIf { it.isJsonObject }?.asJsonObject ?: return@runCatching null
    root.get("status")?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()
}.getOrNull()

internal fun defaultKugouSongCommentsRepository(): CommentsRepository =
    KugouSongCommentsRepository(KugouSongCommentsRemoteSource())
