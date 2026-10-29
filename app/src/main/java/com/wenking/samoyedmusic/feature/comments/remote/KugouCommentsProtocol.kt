package com.wenking.samoyedmusic.feature.comments.remote

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfile
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.feature.comments.CommentAuthor
import com.wenking.samoyedmusic.feature.comments.CommentKey
import com.wenking.samoyedmusic.feature.comments.CommentReply
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.CommentsTarget
import com.wenking.samoyedmusic.feature.comments.PlayerComment
import com.wenking.samoyedmusic.feature.comments.RepliesPage
import com.wenking.samoyedmusic.feature.comments.isPositiveProviderId
import java.net.URLDecoder
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okio.Buffer

internal const val KUGOU_SONG_COMMENT_CODE = "fc4be23b4e972707f36b8a828a93ba8a"
private const val COMMENTS_URL = "https://gateway.kugou.com/mcomment/v1/cmtlist"
private const val HOT_URL = "https://gateway.kugou.com/mcomment/r/v1/rank/topliked"
private const val LATEST_URL = "https://gateway.kugou.com/mcomment/r/v1/rank/newest"
private const val FLOOR_URL = "https://gateway.kugou.com/mcomment/v1/hot_replylist"

internal fun commentsRequestProfile(backend: KugouBackend): KugouRequestProfile = when (backend) {
    KugouBackend.STANDARD -> KugouRequestProfiles.STANDARD_COMMENTS_1005_20489
    KugouBackend.LITE -> KugouRequestProfiles.LITE_COMMENTS_3116_11590
}

internal class KugouSongCommentsRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(target: CommentsTarget, page: Int, pageSize: Int): Request =
        createRequest(
            url = COMMENTS_URL,
            profile = commentsRequestProfile(target.backend),
            parameters = baseParameters(target, page, pageSize),
        )

    fun createRanked(
        target: CommentsTarget,
        resource: CommentResourceRef,
        sortMode: CommentSortMode,
        page: Int,
        pageSize: Int,
    ): Request {
        require(resource.backend == null || resource.backend == target.backend)
        require(resource.providerResourceId.isPositiveProviderId())
        val url = when (sortMode) {
            CommentSortMode.Hot -> HOT_URL
            CommentSortMode.Latest -> LATEST_URL
        }
        return createRequest(
            url = url,
            profile = commentsRequestProfile(target.backend),
            parameters = baseParameters(target, page, pageSize).apply {
                remove("mixsongid")
                put("childrenid", resource.providerResourceId)
            },
        )
    }

    fun createReplies(
        target: CommentsTarget,
        resource: CommentResourceRef,
        parentCommentId: String,
        page: Int,
        pageSize: Int,
    ): Request {
        require(parentCommentId.isNotBlank())
        require(resource.backend == null || resource.backend == target.backend)
        require(resource.providerResourceId.isPositiveProviderId())
        return createRequest(
            url = FLOOR_URL,
            profile = commentsRequestProfile(target.backend),
            parameters = baseParameters(target, page, pageSize).apply {
                put("childrenid", resource.providerResourceId)
                put("tid", parentCommentId)
            },
        )
    }

    private fun baseParameters(
        target: CommentsTarget,
        page: Int,
        pageSize: Int,
    ): LinkedHashMap<String, String> {
        require(page >= 1)
        require(pageSize in 1..100)
        val profile = commentsRequestProfile(target.backend)
        val clientTime = clockSeconds().toString()
        return linkedMapOf(
            "appid" to profile.appId,
            "clientver" to profile.clientVersion,
            "clienttime" to clientTime,
            "mid" to context.mid,
            "dfid" to context.dfid,
            "uuid" to context.uuid,
            "userid" to "0",
            "mixsongid" to target.locator.value,
            "need_show_image" to "1",
            "p" to page.toString(),
            "pagesize" to pageSize.toString(),
            "show_classify" to "1",
            "show_hotword_list" to "1",
            "extdata" to "0",
            "code" to KUGOU_SONG_COMMENT_CODE,
        )
    }

    private fun createRequest(
        url: String,
        profile: KugouRequestProfile,
        parameters: LinkedHashMap<String, String>,
    ): Request {
        val clientTime = checkNotNull(parameters["clienttime"])
        parameters["signature"] = profile.sign(parameters)
        val body = FormBody.Builder().apply {
            parameters.forEach { (key, value) -> add(key, value) }
        }.build()
        return Request.Builder()
            .url(url.toHttpUrl())
            .post(body)
            .kugouAndroidHeaders(
                router = "mcomment.kugou.com",
                context = context,
                clientTime = clientTime,
            )
            .build()
    }
}

internal fun Request.bodyText(): Map<String, String> {
    val buffer = Buffer()
    body?.writeTo(buffer)
    return buffer.readUtf8()
        .split('&')
        .filter(String::isNotBlank)
        .associate { part ->
            val (key, value) = part.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
        }
}

internal class KugouSongCommentsResponseParser {
    fun parse(
        body: String,
        backend: KugouBackend,
        fallbackResource: CommentResourceRef? = null,
    ): RemoteDataResult<CommentsPage> {
        return try {
        val root = JsonParser.parseString(body).asJsonObject
        val failure = validateEnvelope(root)
        if (failure != null) return failure
        val data = root.objectOrSelf("data")
        val resourceId = (
            data.string("childrenid") ?:
                root.string("childrenid") ?:
                data.string("special_child_id") ?:
                fallbackResource?.providerResourceId
            )?.takeIf(String::isPositiveProviderId) ?: return invalid()
        val resource = CommentResourceRef(resourceId, backend)
        if (fallbackResource != null &&
            (fallbackResource.providerResourceId != resourceId ||
                (fallbackResource.backend != null && fallbackResource.backend != backend))
        ) return invalid()
        val rows = data.array("list") ?: data.array("comments") ?: root.array("list") ?: return invalid()
        val mapped = rows.mapNotNull { element -> mapRow(element.asJsonObject, resource) }
        if (rows.size() > 0 && mapped.isEmpty()) return invalid()
        val total = (data.int("count") ?: root.int("count"))?.takeIf { it >= 0 }
        val cache = (data.int("cache_time") ?: root.int("cache_time"))?.takeIf { it > 0 }
        RemoteDataResult.Success(
            CommentsPage(
                resource = resource,
                comments = mapped,
                totalCount = total,
                cacheTimeSeconds = cache,
                endReached = rows.isEmpty(),
            ),
        )
        } catch (_: RuntimeException) {
            invalid()
        }
    }

    fun parseReplies(
        body: String,
        backend: KugouBackend,
        resource: CommentResourceRef,
        parentCommentId: String,
    ): RemoteDataResult<RepliesPage> {
        return try {
        val root = JsonParser.parseString(body).asJsonObject
        val failure = validateEnvelope(root)
        if (failure != null) return failure
        val data = root.objectOrSelf("data")
        val responseResource = (
            data.string("childrenid") ?:
                root.string("childrenid") ?:
                data.string("special_child_id") ?:
                resource.providerResourceId
            ).takeIf(String::isPositiveProviderId) ?: return invalid()
        if (responseResource != resource.providerResourceId) return invalid()
        val qualifiedResource = CommentResourceRef(responseResource, backend)
        val rows = data.array("list") ?: data.array("comments") ?: root.array("list") ?: return invalid()
        val mapped = rows.mapNotNull { element -> mapReply(element.asJsonObject, qualifiedResource) }
        if (rows.size() > 0 && mapped.isEmpty()) return invalid()
        val total = (data.int("count") ?: root.int("count"))?.takeIf { it >= 0 }
        val cache = (data.int("cache_time") ?: root.int("cache_time"))?.takeIf { it > 0 }
        RemoteDataResult.Success(
            RepliesPage(
                resource = qualifiedResource,
                parentCommentId = parentCommentId,
                replies = mapped,
                totalCount = total,
                cacheTimeSeconds = cache,
                endReached = rows.isEmpty(),
            ),
        )
        } catch (_: RuntimeException) {
            invalid()
        }
    }

    private fun validateEnvelope(root: JsonObject): RemoteDataResult.Failure? {
        val status = root.int("status") ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val errorCode = root.int("err_code") ?: root.int("error_code")
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(
                    errorCode,
                    root.string("error") ?: root.string("err_msg"),
                ),
            )
        }
        if (status != 1) return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        return null
    }

    private fun mapRow(row: JsonObject, resource: CommentResourceRef): PlayerComment? {
        val id = row.string("id")?.takeIf(String::isNotBlank) ?: return null
        val hidden = row.int("is_hidden_cmt") == 1 ||
            row.int("is_publish") == 0 ||
            row.int("status")?.let { it < 0 } == true
        val like = row.objectOrNull("like")
        return PlayerComment(
            key = CommentKey(resource, id),
            author = CommentAuthor(
                row.string("user_id")?.takeIf(String::isNotBlank),
                row.string("user_name")?.takeIf(String::isNotBlank),
                row.string("user_pic")?.takeIf(String::isNotBlank),
            ),
            body = if (hidden) null else row.string("content")?.takeIf(String::isNotBlank),
            providerTimestamp = row.string("addtime")?.takeIf(String::isNotBlank),
            likeCount = like?.int("count")?.coerceAtLeast(0) ?: 0,
            replyCount = (row.int("reply_num") ?: row.int("comments_num") ?: 0).coerceAtLeast(0),
        )
    }

    private fun mapReply(row: JsonObject, resource: CommentResourceRef): CommentReply? {
        val id = row.string("id")?.takeIf(String::isNotBlank) ?: return null
        val hidden = row.int("is_hidden_cmt") == 1 ||
            row.int("is_publish") == 0 ||
            row.int("status")?.let { it < 0 } == true
        val like = row.objectOrNull("like")
        return CommentReply(
            key = CommentKey(resource, id),
            author = CommentAuthor(
                row.string("user_id")?.takeIf(String::isNotBlank),
                row.string("user_name")?.takeIf(String::isNotBlank),
                row.string("user_pic")?.takeIf(String::isNotBlank),
            ),
            body = if (hidden) null else row.string("content")?.takeIf(String::isNotBlank),
            providerTimestamp = row.string("addtime")?.takeIf(String::isNotBlank),
            likeCount = like?.int("count")?.coerceAtLeast(0) ?: 0,
            repliedToUserId = row.string("puser_id")?.takeIf(String::isNotBlank),
            repliedToUserName = row.string("puser")?.takeIf(String::isNotBlank),
            repliedToContent = row.string("pcontent")?.takeIf(String::isNotBlank),
        )
    }

    private fun JsonObject.objectOrSelf(name: String): JsonObject = objectOrNull(name) ?: this
    private fun JsonObject.objectOrNull(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.array(name: String) =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray
    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonObject.int(name: String): Int? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
    private fun <T> invalid(): RemoteDataResult<T> =
        RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
}
