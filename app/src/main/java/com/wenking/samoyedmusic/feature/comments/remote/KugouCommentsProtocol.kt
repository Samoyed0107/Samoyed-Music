package com.wenking.samoyedmusic.feature.comments.remote

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestSigner
import com.wenking.samoyedmusic.data.remote.kugou.kugouAndroidHeaders
import com.wenking.samoyedmusic.feature.comments.CommentAuthor
import com.wenking.samoyedmusic.feature.comments.CommentKey
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.PlayerComment
import java.net.URLDecoder
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.Buffer

internal const val KUGOU_SONG_COMMENT_CODE = "fc4be23b4e972707f36b8a828a93ba8a"
private const val COMMENTS_URL = "https://gateway.kugou.com/mcomment/v1/cmtlist"
private const val HOT_URL = "https://gateway.kugou.com/mcomment/r/v1/rank/topliked"
private const val LATEST_URL = "https://gateway.kugou.com/mcomment/r/v1/rank/newest"

internal class KugouSongCommentsRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(mixSongId: String, sortMode: CommentSortMode, page: Int, pageSize: Int): Request =
        createRequest(COMMENTS_URL, baseParameters(mixSongId, page, pageSize).apply { put("sort", sortMode.name.lowercase()) })

    fun createRanked(resource: CommentResourceRef, sortMode: CommentSortMode, page: Int, pageSize: Int): Request {
        val url = when (sortMode) { CommentSortMode.Hot -> HOT_URL; CommentSortMode.Latest -> LATEST_URL }
        return createRequest(url, baseParameters(resource.providerResourceId, page, pageSize).apply {
            remove("mixsongid"); put("childrenid", resource.providerResourceId)
        })
    }

    private fun baseParameters(mixSongId: String, page: Int, pageSize: Int): LinkedHashMap<String, String> {
        require(mixSongId.isNotBlank())
        require(page >= 1)
        require(pageSize in 1..100)
        val clientTime = clockSeconds().toString()
        return linkedMapOf(
            "appid" to KUGOU_APP_ID, "clientver" to KUGOU_CLIENT_VERSION, "clienttime" to clientTime,
            "mid" to context.mid, "dfid" to context.dfid, "uuid" to context.uuid, "userid" to "0",
            "mixsongid" to mixSongId, "need_show_image" to "1", "p" to page.toString(),
            "pagesize" to pageSize.toString(), "show_classify" to "1", "show_hotword_list" to "1",
            "extdata" to "0", "code" to KUGOU_SONG_COMMENT_CODE,
        )
    }

    private fun createRequest(url: String, parameters: LinkedHashMap<String, String>): Request {
        val clientTime = checkNotNull(parameters["clienttime"])
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val body = FormBody.Builder().apply { parameters.forEach { (key, value) -> add(key, value) } }.build()
        return Request.Builder().url(url.toHttpUrl()).post(body)
            .kugouAndroidHeaders(router = "mcomment.kugou.com", context = context, clientTime = clientTime).build()
    }
}

internal fun Request.bodyText(): Map<String, String> {
    val buffer = Buffer(); body?.writeTo(buffer)
    return buffer.readUtf8().split('&').filter(String::isNotBlank).associate { part ->
        val (key, value) = part.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
    }
}

internal class KugouSongCommentsResponseParser {
    fun parse(body: String): RemoteDataResult<CommentsPage> {
        return try {
        val root = JsonParser.parseString(body).asJsonObject
        val status = root.int("status") ?: return invalid()
        val errorCode = root.int("err_code") ?: return invalid()
        if (errorCode != 0) return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, root.string("error") ?: root.string("err_msg")))
        if (status != 1) return invalid()
        val data = root.objectOrSelf("data")
        val resource = (data.string("childrenid") ?: root.string("childrenid") ?: data.string("special_child_id"))?.takeIf(String::isNotBlank) ?: return invalid()
        val rows = data.array("list") ?: data.array("comments") ?: root.array("list") ?: return invalid()
        val mapped = rows.mapNotNull { element -> mapRow(element.asJsonObject, CommentResourceRef(resource)) }
        if (rows.size() > 0 && mapped.isEmpty()) return invalid()
        val total = (data.int("count") ?: root.int("count"))?.takeIf { it >= 0 }
        val cache = (data.int("cache_time") ?: root.int("cache_time"))?.takeIf { it > 0 }
        RemoteDataResult.Success(CommentsPage(CommentResourceRef(resource), mapped, total, cache, rows.isEmpty()))
        } catch (_: RuntimeException) { invalid() }
    }

    private fun mapRow(row: JsonObject, resource: CommentResourceRef): PlayerComment? {
        val id = row.string("id")?.takeIf(String::isNotBlank) ?: return null
        val hidden = row.int("is_hidden_cmt") == 1 || row.int("is_publish") == 0 || row.int("status")?.let { it < 0 } == true
        val like = row.objectOrNull("like")
        return PlayerComment(
            key = CommentKey(resource, id),
            author = CommentAuthor(row.string("user_id")?.takeIf(String::isNotBlank), row.string("user_name")?.takeIf(String::isNotBlank), row.string("user_pic")?.takeIf(String::isNotBlank)),
            body = if (hidden) null else row.string("content")?.takeIf(String::isNotBlank),
            providerTimestamp = row.string("addtime")?.takeIf(String::isNotBlank),
            likeCount = like?.int("count")?.coerceAtLeast(0) ?: 0,
            replyCount = (row.int("reply_num") ?: row.int("comments_num") ?: 0).coerceAtLeast(0),
        )
    }

    private fun JsonObject.objectOrSelf(name: String): JsonObject = objectOrNull(name) ?: this
    private fun JsonObject.objectOrNull(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.array(name: String) = get(name)?.takeIf { it.isJsonArray }?.asJsonArray
    private fun JsonObject.string(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonObject.int(name: String): Int? = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
    private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
}
