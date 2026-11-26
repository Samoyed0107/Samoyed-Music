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
import com.wenking.samoyedmusic.BuildConfig
import android.util.Log
import java.io.StringReader
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import com.wenking.samoyedmusic.feature.playlist.remote.LiteMembershipDiagnosticSink.Stage as stage

/** Original PlaylistInfoNewProtocol.b metadata schema. Detail contains no membership rows. */
internal class KugouLitePlaylistDetailResponseParser {
    fun parse(body: String, target: LitePlaylistDetailTarget): RemoteDataResult<KugouPlaylistDetailEvidence> =
        parse(body, target) { }

    internal fun parse(body: String, target: LitePlaylistDetailTarget, unsafeDiagnostic: (String) -> Unit): RemoteDataResult<KugouPlaylistDetailEvidence> {
        val diagnostic: (String) -> Unit = { message -> runCatching { unsafeDiagnostic(message) }; Unit }
        var stage = "JSON_ENVELOPE"
        return try {
        require(body.length <= 1_048_576)
        val root = JsonReader(StringReader(body)).use { reader ->
            reader.strictness = Strictness.STRICT
            val value = readUniqueDetailJson(reader)
            require(reader.peek() == JsonToken.END_DOCUMENT && value.isJsonObject)
            value.asJsonObject
        }
        diagnostic("fields=status:${root.kind("status")},error_code:${root.kind("error_code")},data:${root.kind("data")}")
        stage = "PROVIDER_STATUS"
        val status = root.integer("status", true)!!
        // Original PlaylistInfoNewProtocol.b reads error_code only on its failure branch.
        // Successful envelopes may omit it; a supplied value must still be an exact integer.
        val code = root.integer("error_code", required = status != 1) ?: 0
        require(status in 0..1 && code >= 0)
        diagnostic("provider_status=$status error_code=$code")
        if (status != 1 || code != 0) {
            diagnostic("rejection=PROVIDER_BUSINESS_FAILURE")
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, null))
        } else {
            stage = "DATA_SHAPE"
            val rows = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray ?: error("data")
            require(rows.size() == 1 && rows[0].isJsonObject)
            val row = rows[0].asJsonObject
            diagnostic("fields=row:object,specialid:${row.kind("specialid")},name:${row.kind("name")},count:${row.kind("count")},global_collection_id:${row.kind("global_collection_id")},musiclib_tags:${row.kind("musiclib_tags")}")
            stage = "METADATA_FIELDS"
            require(row.integer("specialid", true) == target.specialId)
            val gid = row.optionalText("global_collection_id")
            require(target.globalCollectionId == null || gid == null || gid == target.globalCollectionId)
            val title = row.text("name")?.takeIf { it.isNotBlank() } ?: error("name")
            val count = row.integer("count", true)!!.also { require(it >= 0) }
            val tags = mutableListOf<String>()
            // Optional presentation metadata must never invalidate otherwise
            // well-formed playlist identity/title/count returned by Provider.
            row.optionalText("tags")?.takeIf(String::isNotBlank)?.let(tags::add)
            row.get("musiclib_tags")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.forEach { tag ->
                    if (tag.isJsonObject) {
                        tag.asJsonObject.optionalText("tag_name")
                            ?.takeIf(String::isNotBlank)?.let(tags::add)
                    }
                }
            RemoteDataResult.Success(
                KugouPlaylistDetailEvidence(
                    nativeId = target.specialId.toString(), title = title,
                    description = row.optionalText("intro"), artworkUrl = safeLitePlaylistArtwork(row.optionalText("pic")),
                    detailCount = count, creatorName = row.optionalText("list_create_username"),
                    creatorId = runCatching { row.scalarId("list_create_userid") }.getOrNull(),
                    creatorArtworkUrl = safeLitePlaylistArtwork(row.optionalText("create_user_pic")), tags = tags.distinct(),
                ),
            )
        }
        } catch (_: RuntimeException) {
            diagnostic("rejection=$stage")
            invalidDetail()
        } catch (_: java.io.IOException) {
            diagnostic("rejection=$stage")
            invalidDetail()
        }
    }
}

private fun JsonObject.kind(name: String): String = when (val value = get(name)) {
    null -> "absent"
    is JsonNull -> "null"
    is JsonArray -> "array"
    is JsonObject -> "object"
    is JsonPrimitive -> when {
        value.isString -> "string"
        value.isBoolean -> "boolean"
        else -> "number"
    }
    else -> "unknown"
}

/** Only constant labels, types and validated integers may enter this debug channel. */
internal class LitePlaylistDetailDiagnosticSink(
    private val enabled: Boolean = BuildConfig.DEBUG,
    private val output: (String) -> Unit = { line -> runCatching { Log.d("SAMOYED_PLAYLIST_DETAIL_DIAG", line) }; Unit },
) {
    fun emit(id: Long, message: String) {
        if (enabled) runCatching { output("correlation_id=$id profile=LITE_529 endpoint=PLAYLIST_DETAIL_METADATA $message") }
    }
}

private val detailDiagnosticIds = AtomicLong()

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
/** Badly typed optional presentation fields are absent, not fatal to a valid playlist. */
private fun JsonObject.optionalText(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
private fun JsonObject.scalarId(key: String): String? = get(key)?.takeUnless { it.isJsonNull }?.let {
    require(it.isJsonPrimitive && (it.asJsonPrimitive.isNumber || it.asJsonPrimitive.isString))
    it.asString.also { id -> require(id.matches(Regex("0|[1-9][0-9]*")) && id.toLongOrNull() != null) }
}

/** Separate external endpoint authority. No Standard list data or invented Detail.songs fallback. */
internal fun interface LitePlaylistMembershipSource {
    suspend fun load(target: LitePlaylistDetailTarget): RemoteDataResult<LitePlaylistMembership>

    suspend fun loadIncrementally(
        target: LitePlaylistDetailTarget,
        onPartial: (LitePlaylistMembership) -> Unit,
    ): RemoteDataResult<LitePlaylistMembership> = load(target)

    suspend fun resumeIncrementally(
        target: LitePlaylistDetailTarget,
        partial: LitePlaylistMembership,
        onPartial: (LitePlaylistMembership) -> Unit,
    ): RemoteDataResult<LitePlaylistMembership> = loadIncrementally(target, onPartial)
}

internal data class LitePlaylistMembership(
    val specialId: Int,
    val total: Int,
    val songs: List<Song>,
    val pagesComplete: Boolean = true,
    val rawRowsLoaded: Int = if (pagesComplete) total else songs.size,
    val pageFingerprints: Set<String> = emptySet(),
)

internal class KugouLitePlaylistDetailRepository(
    private val currentContext: () -> LitePlaylistDetailContext?,
    private val membershipSource: LitePlaylistMembershipSource?,
    private val http: KugouHttpClient = KugouHttpClient(newKugouLitePlaylistDetailHttpClient()),
    private val factory: KugouLitePlaylistDetailRequestFactory = KugouLitePlaylistDetailRequestFactory(),
    private val parser: KugouLitePlaylistDetailResponseParser = KugouLitePlaylistDetailResponseParser(),
    private val diagnostics: LitePlaylistDetailDiagnosticSink = LitePlaylistDetailDiagnosticSink(),
    private val membershipDiagnostics: LiteMembershipDiagnosticSink = LiteMembershipAttempt.productionSink,
) : RemotePlaylistRepository {
    override suspend fun loadSelectedPlaylist(
        canonicalPlaylistId: String,
        snapshot: LitePlaylistSearchSnapshot?,
    ): RemoteDataResult<PlaylistDetail> =
        loadSelectedPlaylistIncrementally(canonicalPlaylistId, snapshot, onPartial = {})

    override suspend fun loadSelectedPlaylistIncrementally(
        canonicalPlaylistId: String,
        snapshot: LitePlaylistSearchSnapshot?,
        onPartial: (PlaylistDetail) -> Unit,
    ): RemoteDataResult<PlaylistDetail> {
        val trace = LiteMembershipAttempt(sink = membershipDiagnostics)
        trace.emit(0, stage.SELECTED_START)
        if (snapshot?.matches(canonicalPlaylistId) != true) {
            trace.emit(0, stage.SELECTED_UNAVAILABLE)
            return invalidDetail()
        }
        val target = LitePlaylistDetailTarget.fromSearchId(canonicalPlaylistId) ?: run {
            trace.emit(0, stage.SELECTED_UNAVAILABLE)
            return invalidDetail()
        }
        val summary = snapshot.summary()
        var latestPartial: PlaylistDetail? = null
        val result = try {
            withContext(coroutineContext + trace) {
                membershipSource?.loadIncrementally(target) { membership ->
                    if (validMembership(target, membership)) {
                        val partial = summary.withMembership(membership)
                        latestPartial = partial
                        onPartial(partial)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: RuntimeException) {
            trace.emit(0, stage.SELECTED_EXCEPTION)
            throw error
        }
        if (result is RemoteDataResult.Failure && latestPartial != null) {
            trace.emit(0, stage.SELECTED_UNAVAILABLE)
            return result
        }
        val membership = (result as? RemoteDataResult.Success)?.value
            ?: return RemoteDataResult.Success(
                latestPartial ?: summary.copy(songListUnavailable = true, tracksComplete = false),
            ).also { trace.emit(0, stage.SELECTED_UNAVAILABLE) }
        if (!validMembership(target, membership)) {
            trace.emit(0, stage.REPOSITORY_VALIDATION)
            trace.emit(0, stage.SELECTED_UNAVAILABLE)
            return RemoteDataResult.Success(
                latestPartial ?: summary.copy(songListUnavailable = true, tracksComplete = false),
            )
        }
        trace.emit(
            0,
            if (membership.total == 0) stage.VERIFIED_EMPTY else stage.SELECTED_ACCEPTED,
            total = membership.total,
            raw = membership.songs.size,
            mapped = membership.songs.size,
        )
        return RemoteDataResult.Success(summary.withMembership(membership))
    }

    override suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail> =
        loadPlaylistIncrementally(canonicalPlaylistId, onPartial = {})

    override suspend fun loadPlaylistIncrementally(
        canonicalPlaylistId: String,
        onPartial: (PlaylistDetail) -> Unit,
    ): RemoteDataResult<PlaylistDetail> {
        val target = LitePlaylistDetailTarget.fromSearchId(canonicalPlaylistId) ?: return invalidDetail()
        val metadata = when (val result = loadMetadataPlaylist(canonicalPlaylistId)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        onPartial(metadata)
        var latestPartial: PlaylistDetail? = null
        val result = membershipSource?.loadIncrementally(target) { membership ->
            if (validMembership(target, membership)) {
                val partial = metadata.withMembership(membership)
                latestPartial = partial
                onPartial(partial)
            }
        }
        if (result is RemoteDataResult.Failure && latestPartial != null) return result
        val rows = (result as? RemoteDataResult.Success)?.value
            ?: return RemoteDataResult.Success(
                latestPartial ?: metadata.copy(songListUnavailable = true, tracksComplete = false),
            )
        if (!validMembership(target, rows)) {
            return RemoteDataResult.Success(
                latestPartial ?: metadata.copy(songListUnavailable = true, tracksComplete = false),
            )
        }
        return RemoteDataResult.Success(metadata.withMembership(rows))
    }

    override suspend fun resumePlaylistIncrementally(
        canonicalPlaylistId: String,
        partial: PlaylistDetail,
        snapshot: LitePlaylistSearchSnapshot?,
        onPartial: (PlaylistDetail) -> Unit,
    ): RemoteDataResult<PlaylistDetail> {
        val target = LitePlaylistDetailTarget.fromSearchId(canonicalPlaylistId) ?: return invalidDetail()
        if (partial.id != canonicalPlaylistId || partial.providerPagesComplete ||
            partial.providerRawRowsLoaded <= 0
        ) return invalidDetail()
        val total = partial.providerReportedSongCount ?: return invalidDetail()
        if (partial.providerRawRowsLoaded >= total || partial.tracks.size > partial.providerRawRowsLoaded) {
            return invalidDetail()
        }
        val base = if (snapshot != null) {
            if (!snapshot.matches(canonicalPlaylistId)) return invalidDetail()
            snapshot.summary()
        } else {
            when (val metadata = loadMetadataPlaylist(canonicalPlaylistId)) {
                is RemoteDataResult.Failure -> return metadata
                is RemoteDataResult.Success -> metadata.value
            }
        }
        val seed = LitePlaylistMembership(
            specialId = target.specialId,
            total = total,
            songs = partial.tracks,
            pagesComplete = false,
            rawRowsLoaded = partial.providerRawRowsLoaded,
            pageFingerprints = partial.providerPageFingerprints,
        )
        val source = membershipSource ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val result = source.resumeIncrementally(target, seed) { membership ->
            if (validMembership(target, membership)) {
                onPartial(base.withMembership(membership))
            }
        }
        return when (result) {
            is RemoteDataResult.Failure -> {
                val drift = (result.error as? RemoteDataError.Unknown)?.detail ==
                    "LITE_PLAYLIST_TOTAL_DRIFT"
                if (!drift) {
                    result
                } else {
                    // One bounded authoritative restart is allowed for Provider total shrink/drift.
                    // The prior Content remains visible until a newly validated page is emitted.
                    when (
                        val revalidated = source.loadIncrementally(target) { membership ->
                            if (validMembership(target, membership)) {
                                onPartial(base.withMembership(membership))
                            }
                        }
                    ) {
                        is RemoteDataResult.Failure -> revalidated
                        is RemoteDataResult.Success -> {
                            if (!validMembership(target, revalidated.value)) invalidDetail()
                            else RemoteDataResult.Success(base.withMembership(revalidated.value))
                        }
                    }
                }
            }
            is RemoteDataResult.Success -> {
                if (!validMembership(target, result.value)) invalidDetail()
                else RemoteDataResult.Success(base.withMembership(result.value))
            }
        }
    }

    private fun validMembership(
        target: LitePlaylistDetailTarget,
        membership: LitePlaylistMembership,
    ): Boolean =
        membership.specialId == target.specialId &&
            membership.total >= 0 &&
            membership.songs.size <= membership.total &&
            membership.songs.distinctBy(Song::id).size == membership.songs.size &&
            membership.songs.none { song ->
                val ref = RemoteCatalogRef.parseCanonicalId(song.id)
                ref?.provider != RemoteCatalogProvider.Kugou ||
                    ref.entityKind != RemoteCatalogEntityKind.Song
            }

    private fun PlaylistDetail.withMembership(membership: LitePlaylistMembership): PlaylistDetail =
        copy(
            tracks = membership.songs,
            sourceTrackCount = membership.songs.size,
            downloadCapabilities = emptyList(),
            songListUnavailable = false,
            tracksComplete = membership.pagesComplete &&
                membership.songs.size == membership.rawRowsLoaded,
            providerReportedSongCount = membership.total,
            providerRawRowsLoaded = membership.rawRowsLoaded,
            providerPagesComplete = membership.pagesComplete,
            providerResumeCursor = if (membership.pagesComplete) null else membership.rawRowsLoaded,
            providerPageFingerprints = membership.pageFingerprints,
        )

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
                tracksComplete = detail.detailCount == 0,
            ),
        )
    }

    /**
     * Independently reportable metadata-only vertical. This does not claim membership,
     * Song rows, playback, or permission to contact the public Provider.
     */
    internal suspend fun loadMetadata(target: LitePlaylistDetailTarget): RemoteDataResult<KugouPlaylistDetailEvidence> {
        val id = detailDiagnosticIds.incrementAndGet()
        fun emit(message: String) = diagnostics.emit(id, message)
        fun fail(error: RemoteDataError): RemoteDataResult.Failure {
            emit("final_error=${error.javaClass.simpleName}")
            return RemoteDataResult.Failure(error)
        }
        val context = currentContext()
        emit("context_available=${context != null} registered_dfid_present=${context?.dfid?.let { it != "-" && it.isNotBlank() } == true}")
        if (context == null) return fail(RemoteDataError.Unknown("LITE_PLAYLIST_OWNED_RUNTIME_UNAVAILABLE"))
        val request = try { factory.create(target, context) } catch (_: IllegalArgumentException) { return fail(RemoteDataError.InvalidResponse) }
        val response = when (val result = http.execute(request)) {
            is RemoteDataResult.Failure -> return fail(result.error)
            is RemoteDataResult.Success -> result.value
        }
        emit("http_status=${response.statusCode}")
        if (response.statusCode !in 200..299) return fail(
            when (response.statusCode) {
                401 -> RemoteDataError.AuthRequired
                403 -> RemoteDataError.AccessDenied
                404 -> RemoteDataError.NotFound
                429 -> RemoteDataError.RateLimited
                else -> RemoteDataError.ProviderFailure(response.statusCode, null)
            },
        )
        val parsed = parser.parse(response.body, target, ::emit)
        emit("final_error=${when (parsed) { is RemoteDataResult.Success -> "NONE"; is RemoteDataResult.Failure -> parsed.error.javaClass.simpleName }}")
        return parsed
    }
}

/** Real owned identity is observed read-only; Membership remains a separate admission gate. */
internal fun defaultKugouLitePlaylistDetailRepository(
    context: Context? = null,
    http: KugouHttpClient = KugouHttpClient(newKugouLitePlaylistDetailHttpClient()),
    factory: KugouLitePlaylistDetailRequestFactory = KugouLitePlaylistDetailRequestFactory(),
    membershipSource: LitePlaylistMembershipSource = KugouLitePlaylistMembershipSource(
        currentContext = { null },
        anonymousPublic = true,
    ),
): KugouLitePlaylistDetailRepository {
    val owned = context?.applicationContext?.let(::LitePlaylistOwnedRuntime)
    return KugouLitePlaylistDetailRepository(
        currentContext = { owned?.currentDetailContext() },
        membershipSource = membershipSource,
        http = http,
        factory = factory,
    )
}

private fun unavailable(reason: String): RemoteDataResult.Failure =
    RemoteDataResult.Failure(RemoteDataError.Unknown(reason))
private fun <T> invalidDetail(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
