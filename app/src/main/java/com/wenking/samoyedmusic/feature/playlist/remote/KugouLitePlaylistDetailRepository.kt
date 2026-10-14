package com.wenking.samoyedmusic.feature.playlist.remote

import com.google.gson.*
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.playlist.*
import com.wenking.samoyedmusic.feature.search.remote.safeLitePlaylistArtwork
import android.content.Context
import java.io.StringReader

/** Original PlaylistInfoNewProtocol.b metadata schema. Detail contains no membership rows. */
internal class KugouLitePlaylistDetailResponseParser {
    fun parse(body: String, target: LitePlaylistDetailTarget): RemoteDataResult<KugouPlaylistDetailEvidence> = try {
        require(body.length <= 1_048_576)
        val root = JsonReader(StringReader(body)).use { reader ->
            reader.strictness = Strictness.STRICT
            val value = readUniqueDetailJson(reader)
            require(reader.peek() == JsonToken.END_DOCUMENT && value.isJsonObject)
            value.asJsonObject
        }
        val status = root.integer("status", true)!!
        // Original PlaylistInfoNewProtocol.b reads error_code only on its failure branch.
        // Successful envelopes may omit it; a supplied value must still be an exact integer.
        val code = root.integer("error_code", required = status != 1) ?: 0
        require(status in 0..1 && code >= 0)
        if (status != 1 || code != 0) {
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, null))
        } else {
            val rows = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray ?: error("data")
            require(rows.size() == 1 && rows[0].isJsonObject)
            val row = rows[0].asJsonObject
            require(row.integer("specialid", true) == target.specialId)
            val gid = row.text("global_collection_id")
            require(target.globalCollectionId == null || gid == target.globalCollectionId)
            val title = row.text("name")?.takeIf { it.isNotBlank() } ?: error("name")
            val count = row.integer("count", true)!!.also { require(it >= 0) }
            val tags = mutableListOf<String>()
            row.text("tags")?.takeIf(String::isNotBlank)?.let(tags::add)
            row.get("musiclib_tags")?.takeUnless { it.isJsonNull }?.let { value ->
                require(value.isJsonArray)
                value.asJsonArray.forEach { tag ->
                    require(tag.isJsonObject)
                    tag.asJsonObject.text("tag_name")?.takeIf(String::isNotBlank)?.let(tags::add)
                }
            }
            RemoteDataResult.Success(
                KugouPlaylistDetailEvidence(
                    nativeId = target.specialId.toString(), title = title,
                    description = row.text("intro"), artworkUrl = safeLitePlaylistArtwork(row.text("pic")),
                    detailCount = count, creatorName = row.text("list_create_username"),
                    creatorId = row.scalarId("list_create_userid"),
                    creatorArtworkUrl = safeLitePlaylistArtwork(row.text("create_user_pic")), tags = tags.distinct(),
                ),
            )
        }
    } catch (_: RuntimeException) {
        invalidDetail()
    } catch (_: java.io.IOException) {
        invalidDetail()
    }
}

private fun readUniqueDetailJson(reader: JsonReader, depth: Int = 0): JsonElement {
    require(depth < 64)
    return when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().apply {
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                require(!has(key))
                add(key, readUniqueDetailJson(reader, depth + 1))
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().apply {
            reader.beginArray()
            while (reader.hasNext()) add(readUniqueDetailJson(reader, depth + 1))
            reader.endArray()
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString())
        JsonToken.NUMBER -> JsonParser.parseString(reader.nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
        else -> error("Unexpected JSON token")
    }
}

private fun JsonObject.integer(key: String, required: Boolean = false): Int? {
    val value = get(key) ?: return null.also { require(!required) }
    require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber)
    require(value.asString.matches(Regex("-?(0|[1-9][0-9]*)")))
    return value.asString.toInt()
}
private fun JsonObject.text(key: String): String? = get(key)?.takeUnless { it.isJsonNull }?.let {
    require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
    it.asString
}
private fun JsonObject.scalarId(key: String): String? = get(key)?.takeUnless { it.isJsonNull }?.let {
    require(it.isJsonPrimitive && (it.asJsonPrimitive.isNumber || it.asJsonPrimitive.isString))
    it.asString.also { id -> require(id.matches(Regex("0|[1-9][0-9]*")) && id.toLongOrNull() != null) }
}

/** Separate external endpoint authority. No Standard list data or invented Detail.songs fallback. */
internal fun interface LitePlaylistMembershipSource {
    suspend fun load(target: LitePlaylistDetailTarget): RemoteDataResult<LitePlaylistMembership>
}

internal data class LitePlaylistMembership(
    val specialId: Int,
    val total: Int,
    val songs: List<Song>,
)

internal class KugouLitePlaylistDetailRepository(
    private val currentContext: () -> LitePlaylistDetailContext?,
    private val membershipSource: LitePlaylistMembershipSource?,
    private val http: KugouHttpClient = KugouHttpClient(newKugouLitePlaylistDetailHttpClient()),
    private val factory: KugouLitePlaylistDetailRequestFactory = KugouLitePlaylistDetailRequestFactory(),
    private val parser: KugouLitePlaylistDetailResponseParser = KugouLitePlaylistDetailResponseParser(),
) : RemotePlaylistRepository {
    override suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail> {
        val target = LitePlaylistDetailTarget.fromSearchId(canonicalPlaylistId) ?: return invalidDetail()
        if (currentContext() == null) return unavailable("LITE_PLAYLIST_OWNED_RUNTIME_UNAVAILABLE")
        // A nonempty Detail response cannot supply Song rows. Require the dependency before POST.
        val membership = membershipSource ?: return unavailable("LITE_PLAYLIST_MEMBERSHIP_RUNTIME_UNAVAILABLE")
        val detail = when (val result = loadMetadata(target)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        val tracks = when (val result = membership.load(target)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        if (tracks.specialId != target.specialId || tracks.total != detail.detailCount || tracks.total < 0 ||
            tracks.songs.size != tracks.total || tracks.songs.distinctBy(Song::id).size != tracks.songs.size ||
            tracks.songs.any { song ->
                val ref = RemoteCatalogRef.parseCanonicalId(song.id)
                ref?.provider != RemoteCatalogProvider.Kugou || ref.entityKind != RemoteCatalogEntityKind.Song
            }
        ) return invalidDetail()
        return RemoteDataResult.Success(
            PlaylistDetail(
                PlaylistSummary(
                    id = canonicalPlaylistId, title = detail.title, songCount = detail.detailCount,
                    description = detail.description, origin = PlaylistOrigin.RemoteCatalog,
                    writeOwnership = PlaylistWriteOwnership.ReadOnly,
                ),
                creator = detail.creatorName, description = detail.description, tags = detail.tags,
                tracks = tracks.songs,
                // Lite media authority is not established by metadata/membership fixtures.
                downloadCapabilities = emptyList(), artworkUrl = detail.artworkUrl,
                creatorArtworkUrl = detail.creatorArtworkUrl, creatorId = detail.creatorId,
                sourceTrackCount = tracks.total, creatorVerified = false,
            ),
        )
    }

    /**
     * Production metadata-only route for Lite public playlists. Membership remains
     * independently fail-closed: no Song rows, playback authority, or membership
     * endpoint is implied by a successful Detail response.
     */
    internal suspend fun loadMetadataPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail> {
        val target = LitePlaylistDetailTarget.fromSearchId(canonicalPlaylistId) ?: return invalidDetail()
        val detail = when (val result = loadMetadata(target)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        return RemoteDataResult.Success(
            PlaylistDetail(
                playlist = PlaylistSummary(
                    id = canonicalPlaylistId,
                    title = detail.title,
                    songCount = detail.detailCount,
                    description = detail.description,
                    origin = PlaylistOrigin.RemoteCatalog,
                    writeOwnership = PlaylistWriteOwnership.ReadOnly,
                ),
                creator = detail.creatorName,
                description = detail.description,
                tags = detail.tags,
                tracks = emptyList(),
                downloadCapabilities = emptyList(),
                artworkUrl = detail.artworkUrl,
                creatorArtworkUrl = detail.creatorArtworkUrl,
                creatorId = detail.creatorId,
                sourceTrackCount = detail.detailCount,
                creatorVerified = false,
            ),
        )
    }

    /**
     * Independently reportable metadata-only vertical. This does not claim membership,
     * Song rows, playback, or permission to contact the public Provider.
     */
    internal suspend fun loadMetadata(target: LitePlaylistDetailTarget): RemoteDataResult<KugouPlaylistDetailEvidence> {
        val context = currentContext() ?: return unavailable("LITE_PLAYLIST_OWNED_RUNTIME_UNAVAILABLE")
        val request = try { factory.create(target, context) } catch (_: IllegalArgumentException) { return invalidDetail() }
        val response = when (val result = http.execute(request)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        if (response.statusCode !in 200..299) return RemoteDataResult.Failure(
            when (response.statusCode) {
                401 -> RemoteDataError.AuthRequired
                403 -> RemoteDataError.AccessDenied
                404 -> RemoteDataError.NotFound
                429 -> RemoteDataError.RateLimited
                else -> RemoteDataError.ProviderFailure(response.statusCode, null)
            },
        )
        return parser.parse(response.body, target)
    }
}

/** Real owned identity is observed read-only; Membership remains a separate admission gate. */
internal fun defaultKugouLitePlaylistDetailRepository(
    context: Context? = null,
    http: KugouHttpClient = KugouHttpClient(newKugouLitePlaylistDetailHttpClient()),
    factory: KugouLitePlaylistDetailRequestFactory = KugouLitePlaylistDetailRequestFactory(),
): KugouLitePlaylistDetailRepository {
    val owned = context?.applicationContext?.let(::LitePlaylistOwnedRuntime)
    return KugouLitePlaylistDetailRepository(
        currentContext = { owned?.currentDetailContext() },
        membershipSource = null,
        http = http,
        factory = factory,
    )
}

private fun unavailable(reason: String): RemoteDataResult.Failure =
    RemoteDataResult.Failure(RemoteDataError.Unknown(reason))
private fun <T> invalidDetail(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
