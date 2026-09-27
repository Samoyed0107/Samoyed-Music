package com.wenking.samoyedmusic.feature.account.library.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackProviderWriteMetadata
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistTrackPresentation
import com.wenking.samoyedmusic.feature.playlist.remote.normalizeKugouPlaylistArtwork
import kotlinx.coroutines.CancellationException

internal class KugouAccountReadRepository(
    private val requestFactory: KugouAccountReadRequestFactory = KugouAccountReadRequestFactory(),
    private val pageSize: Int = 30,
    private val maxPages: Int = 200,
) : AccountReadRepository {
    init {
        require(pageSize in 1..100)
        require(maxPages in 1..1_000)
    }

    override suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot> {
        val playlists = mutableListOf<AccountPlaylistMembership>()
        val fingerprints = mutableSetOf<String>()
        var expectedTotalVersion: Long? = null
        var rawRows = 0L
        var providerTotal = Long.MAX_VALUE

        for (page in 1..maxPages) {
            val response = execute(context, requestFactory.playlists(page, pageSize))
            val parsed = when (response) {
                is AccountReadResult.Failure -> return response
                is AccountReadResult.Success -> parsePlaylistPage(response.value)
            }
            val pageValue = when (parsed) {
                is AccountReadResult.Failure -> return parsed
                is AccountReadResult.Success -> parsed.value
            }
            if (pageValue.rawRowCount > pageSize) return invalid()
            val revision = expectedTotalVersion
            if (revision == null) {
                expectedTotalVersion = pageValue.totalVersion
                providerTotal = pageValue.providerTotalCount
            } else if (revision != pageValue.totalVersion || providerTotal != pageValue.providerTotalCount) {
                return invalid()
            }
            if (pageValue.rawRowCount > 0 && !fingerprints.add(pageValue.fingerprint)) return invalid()

            playlists += pageValue.playlists
            rawRows += pageValue.rawRowCount
            if (rawRows > providerTotal) return invalid()
            if (rawRows < providerTotal && pageValue.rawRowCount < pageSize) return invalid()
            if (rawRows == providerTotal) {
                val favorites = playlists.filter { it.systemKind == AccountPlaylistSystemKind.Favorites }
                if (favorites.size > 1) return invalid()
                return AccountReadResult.Success(
                    AccountLibrarySnapshot(
                        accountIdentity = context.accountIdentity,
                        sessionGeneration = context.sessionGeneration,
                        totalVersion = expectedTotalVersion ?: pageValue.totalVersion,
                        playlists = playlists.toList(),
                        favorites = favorites.singleOrNull(),
                    ),
                )
            }
        }
        return invalid()
    }

    override suspend fun readPlaylistMembership(
        context: AuthenticatedRequestContext,
        providerListId: String,
    ): AccountReadResult<AccountPlaylistTrackSnapshot> {
        if (providerListId.isBlank()) return invalid()
        val presentations = mutableListOf<AccountPlaylistTrackPresentation>()
        val fingerprints = mutableSetOf<String>()
        var rawRows = 0
        var unresolvedRows = 0
        var providerTotal: Int? = null
        var listName: String? = null
        var expectedListVersion: Int? = null
        var snap: String? = null

        for (page in 1..maxPages) {
            val response = execute(context, requestFactory.membership(providerListId, page, pageSize, snap))
            val parsed = when (response) {
                is AccountReadResult.Failure -> return response
                is AccountReadResult.Success -> parseMembershipPage(response.value)
            }
            val pageValue = when (parsed) {
                is AccountReadResult.Failure -> return parsed
                is AccountReadResult.Success -> parsed.value
            }
            if (pageValue.rawRowCount > pageSize) return invalid()
            if (pageValue.beginIndex != null && pageValue.beginIndex != rawRows) return invalid()
            if (pageValue.page != null && pageValue.page != page) return invalid()
            if (pageValue.pageSize != null && pageValue.pageSize != pageSize) return invalid()
            val expectedTotal = providerTotal
            if (expectedTotal == null) {
                providerTotal = pageValue.providerTotalCount
                listName = pageValue.listName
            } else if (expectedTotal != pageValue.providerTotalCount) {
                return invalid()
            }
            val pageListVersion = pageValue.listVersion
            if (pageListVersion != null) {
                val expectedRevision = expectedListVersion
                if (expectedRevision == null) expectedListVersion = pageListVersion
                else if (expectedRevision != pageListVersion) return invalid()
            }
            if (pageValue.rawRowCount > 0 && !fingerprints.add(pageValue.fingerprint)) return invalid()

            pageValue.rows.forEach { row ->
                val providerPosition = rawRows + row.pagePosition
                val songNativeId = row.mixSongId
                if (songNativeId == null) {
                    unresolvedRows += 1
                } else {
                    val membership = AccountPlaylistTrackMembership(
                        canonicalSong = RemoteCatalogRef(
                            provider = RemoteCatalogProvider.Kugou,
                            entityKind = RemoteCatalogEntityKind.Song,
                            nativeId = songNativeId,
                        ),
                        providerFileId = row.fileId,
                        providerFsort = row.providerFsort,
                        collectTime = row.collectTime,
                        providerPosition = providerPosition,
                    )
                    presentations += AccountPlaylistTrackPresentation(
                        membership = membership,
                        song = row.song,
                        providerWriteMetadata = row.providerWriteMetadata,
                    )
                }
            }
            rawRows += pageValue.rawRowCount
            snap = pageValue.snap
            val total = providerTotal ?: pageValue.providerTotalCount
            if (rawRows > total) return invalid()
            if (rawRows < total && pageValue.rawRowCount < pageSize) return invalid()
            if (rawRows == total) {
                val ordered = orderMembership(presentations)
                return AccountReadResult.Success(
                    AccountPlaylistTrackSnapshot(
                        providerListId = providerListId,
                        providerTotalCount = total,
                        rawRowCount = rawRows,
                        unresolvedRowCount = unresolvedRows,
                        items = ordered.map { it.membership },
                        listName = listName,
                        presentations = ordered,
                    ),
                )
            }
        }
        return invalid()
    }

    private suspend fun execute(
        context: AuthenticatedRequestContext,
        request: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest,
    ): AccountReadResult<AuthenticatedResponse> = try {
        val response = context.executor.execute(request)
        when (response.statusCode) {
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> AccountReadResult.Failure(AccountReadFailure.StaleSession)
            429 -> AccountReadResult.Failure(AccountReadFailure.RateLimited)
            599 -> AccountReadResult.Failure(AccountReadFailure.Transport)
            in 200..299 -> AccountReadResult.Success(response)
            else -> AccountReadResult.Failure(
                AccountReadFailure.ProviderFailure(response.statusCode, "HTTP ${response.statusCode}"),
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        AccountReadResult.Failure(AccountReadFailure.Transport)
    }

    private fun parsePlaylistPage(response: AuthenticatedResponse): AccountReadResult<PlaylistPageEvidence> {
        val data = when (val envelope = parseEnvelope(response.body)) {
            is AccountReadResult.Failure -> return envelope
            is AccountReadResult.Success -> envelope.value
        }
        val totalVersion = data.longOrNull("total_ver")?.takeIf { it >= 0L } ?: return invalid()
        val listCount = data.intOrNull("list_count")?.takeIf { it >= 0 } ?: return invalid()
        val collectCount = data.intOrNull("collect_count")?.takeIf { it >= 0 } ?: return invalid()
        val providerTotal = listCount.toLong() + collectCount.toLong()

        val arrays = data.entrySet()
            .mapNotNull { (_, value) -> value.takeIf(JsonElement::isJsonArray)?.asJsonArray }
        val rows = if (providerTotal == 0L) {
            if (arrays.any(::looksLikePlaylistArray)) return invalid()
            emptyList()
        } else {
            val candidateArrays = arrays.filter(::looksLikePlaylistArray)
            val playlistArray = when {
                candidateArrays.size == 1 -> candidateArrays.single()
                candidateArrays.size > 1 -> return invalid()
                arrays.size == 1 && arrays.single().size() == 0 -> arrays.single()
                else -> return invalid()
            }
            playlistArray.toList()
        }
        val mapped = ArrayList<AccountPlaylistMembership>(rows.size)
        for (element in rows) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
            mapped += mapPlaylist(row) ?: return invalid()
        }
        return AccountReadResult.Success(
            PlaylistPageEvidence(
                totalVersion = totalVersion,
                providerTotalCount = providerTotal,
                rawRowCount = rows.size,
                playlists = mapped,
                fingerprint = rows.joinToString("\u001f") { row -> row.toString() },
            ),
        )
    }

    private fun parseMembershipPage(response: AuthenticatedResponse): AccountReadResult<MembershipPageEvidence> {
        val data = when (val envelope = parseEnvelope(response.body)) {
            is AccountReadResult.Failure -> return envelope
            is AccountReadResult.Success -> envelope.value
        }
        val count = data.intOrNull("count")?.takeIf { it >= 0 } ?: return invalid()
        val beginIndex = if (data.has("begin_idx")) {
            data.intOrNull("begin_idx")?.takeIf { it >= 0 } ?: return invalid()
        } else {
            null
        }
        val listVersion = if (data.has("list_ver")) {
            data.intOrNull("list_ver")?.takeIf { it >= 0 } ?: return invalid()
        } else null
        val providerPage = if (data.has("page")) {
            data.intOrNull("page")?.takeIf { it >= 1 } ?: return invalid()
        } else null
        val providerPageSize = if (data.has("pagesize")) {
            data.intOrNull("pagesize")?.takeIf { it in 1..100 } ?: return invalid()
        } else null
        val snap = if (data.has("snap")) {
            runCatching { data.get("snap")?.takeUnless(JsonElement::isJsonNull)?.asString }.getOrNull()
        } else null
        val items = data.get("info")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?: data.get("items")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?: return invalid()
        val rows = ArrayList<MembershipRowEvidence>(items.size())
        items.forEachIndexed { index, element ->
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
            val mixSongId = row.firstString("mixsongid", "mix_song_id")
            val embeddedSong = mixSongId?.let { mapEmbeddedMembershipSong(row, it) }
            rows += MembershipRowEvidence(
                mixSongId = mixSongId,
                fileId = row.stringOrNull("fileid"),
                providerFsort = row.firstDouble("fsort", "list_sort", "sort"),
                collectTime = row.firstLong("collect_time", "collecttime"),
                pagePosition = index,
                song = embeddedSong?.song,
                providerWriteMetadata = embeddedSong?.providerWriteMetadata,
            )
        }
        return AccountReadResult.Success(
            MembershipPageEvidence(
                providerTotalCount = count,
                beginIndex = beginIndex,
                listVersion = listVersion,
                page = providerPage,
                pageSize = providerPageSize,
                snap = snap,
                rawRowCount = items.size(),
                rows = rows,
                listName = data.stringOrNull("list_name"),
                fingerprint = items.joinToString("\u001f") { it.toString() },
            ),
        )
    }

    private fun mapEmbeddedMembershipSong(row: JsonObject, mixSongId: String): EmbeddedMembershipSongEvidence? {
        val song = row.objectOrNull("song") ?: return null
        val base = song.objectOrNull("base") ?: return null
        val nestedIdentity = song.firstString("mixsongid", "mix_song_id")
            ?: base.firstString("mixsongid", "mix_song_id")
        if (nestedIdentity != null && nestedIdentity != mixSongId) return null
        val rawTitle = base.firstString("songname", "song_name", "name") ?: return null

        val authorRows = song.get("authors")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?.mapNotNull { element -> element.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .orEmpty()
        val authorNames = authorRows.mapNotNull { author -> author.firstString("author_name", "name") }
        val artist = authorNames.takeIf { it.isNotEmpty() }?.joinToString("、")
            ?: base.firstString("author_name", "singername", "singer_name").orEmpty()
        val title = normalizeMembershipSongTitle(rawTitle, artist)
        val singleAuthor = authorRows.singleOrNull()
        val artistRef = singleAuthor?.let { author ->
            val nativeId = author.firstString("author_id", "id") ?: return@let null
            val name = author.firstString("author_name", "name") ?: return@let null
            ArtistRef(
                id = RemoteCatalogRef(
                    provider = RemoteCatalogProvider.Kugou,
                    entityKind = RemoteCatalogEntityKind.Artist,
                    nativeId = nativeId,
                ).canonicalId(),
                name = name,
            )
        }
        val albumInfo = song.objectOrNull("album_info")
        val album = albumInfo?.firstString("album_name", "name") ?: base.firstString("album_name")
        val artwork = normalizeKugouPlaylistArtwork(
            albumInfo?.firstString("cover", "sizable_cover", "imgurl") ?: base.firstString("cover"),
        )
        val quality = firstQualityInfo(song.get("quality_infos"))
        val hash = quality?.firstString("hash", "file_hash") ?: row.stringOrNull("hash")
        val durationMs = quality?.firstLong("timelen", "duration")
            ?: song.firstLong("timelen", "duration")
            ?: base.firstLong("timelen", "duration")
        if (durationMs != null && durationMs < 0L) return null
        val sizeBytes = quality?.firstLong("size", "filesize")?.takeIf { it > 0L }
        val providerBitrate = quality?.firstLong("bitrate")
            ?.takeIf { it in 0L..Int.MAX_VALUE.toLong() }
            ?.toInt()
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, mixSongId)
        val mappedSong = Song(
            id = songRef.canonicalId(),
            hash = hash,
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artwork,
            durationMs = durationMs,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = artistRef,
        )
        val providerWriteMetadata = if (hash != null && durationMs != null && sizeBytes != null && providerBitrate != null) {
            AccountPlaylistTrackProviderWriteMetadata(
                providerHash = hash,
                timelenMs = durationMs,
                sizeBytes = sizeBytes,
                providerBitrate = providerBitrate,
            )
        } else {
            null
        }
        return EmbeddedMembershipSongEvidence(mappedSong, providerWriteMetadata)
    }

    private fun parseEnvelope(body: String): AccountReadResult<JsonObject> {
        val root = try {
            JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        } catch (_: RuntimeException) {
            null
        } ?: return invalid()
        val status = root.intOrNull("status") ?: return invalid()
        val errorCode = root.intOrNull("error_code")
        val message = root.firstString("error_msg", "errmsg", "message", "msg")
        if (status != 1) {
            return AccountReadResult.Failure(mapProviderFailure(errorCode, message, root))
        }
        if (errorCode == null) return invalid()
        if (errorCode != 0) return AccountReadResult.Failure(mapProviderFailure(errorCode, message, root))
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
        return AccountReadResult.Success(data)
    }

    private fun mapProviderFailure(code: Int?, message: String?, root: JsonObject): AccountReadFailure = when (code) {
        20017 -> AccountReadFailure.SessionExpired
        20028 -> root.firstString("ssaCode", "ssa_code")
            ?.let(AccountReadFailure::RiskVerificationRequired)
            ?: AccountReadFailure.ProviderFailure(code, message)
        else -> AccountReadFailure.ProviderFailure(code, message)
    }

    private fun mapPlaylist(row: JsonObject): AccountPlaylistMembership? {
        val providerListId = row.firstString("listid", "list_id") ?: return null
        val title = row.stringOrNull("name") ?: return null
        val count = row.intOrNull("count")?.also { if (it < 0) return null }
        val canonicalPlaylist = row.stringOrNull("global_collection_id")?.let { nativeId ->
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, nativeId)
        }
        val providerType = row.intOrNull("type") ?: return null
        val providerListVersion = row.intOrNull("list_ver")?.takeIf { it >= 0 } ?: return null
        val relationship = when (providerType) {
            0 -> AccountPlaylistRelationship.Owned
            1 -> AccountPlaylistRelationship.Saved
            else -> AccountPlaylistRelationship.Unknown
        }
        val providerDefaultFlag = row.intOrNull("is_def")
        val systemKind = when (providerDefaultFlag) {
            1 -> AccountPlaylistSystemKind.DefaultCollection
            2 -> AccountPlaylistSystemKind.Favorites
            else -> AccountPlaylistSystemKind.Regular
        }
        val creator = AccountPlaylistCreatorIdentity(
            providerUserId = row.stringOrNull("list_create_userid"),
            displayName = row.firstString("list_create_username", "nickname"),
            providerListId = row.stringOrNull("list_create_listid"),
            providerGid = row.stringOrNull("list_create_gid"),
        ).takeIf { creatorIdentity ->
            creatorIdentity.providerUserId != null || creatorIdentity.displayName != null ||
                creatorIdentity.providerListId != null || creatorIdentity.providerGid != null
        }
        return AccountPlaylistMembership(
            providerListId = providerListId,
            canonicalPlaylist = canonicalPlaylist,
            relationship = relationship,
            providerType = providerType,
            providerListVersion = providerListVersion,
            title = title,
            description = row.stringOrNull("intro"),
            artworkUrl = row.stringOrNull("pic"),
            creator = creator,
            providerPrivateFlag = row.intOrNull("is_pri"),
            providerPublishFlag = row.intOrNull("is_publish"),
            trackCount = count,
            providerSort = row.longOrNull("sort"),
            createdAt = row.longOrNull("create_time"),
            updatedAt = row.longOrNull("update_time"),
            systemKind = systemKind,
            providerDefaultFlag = providerDefaultFlag,
            tags = extractTags(row.get("tags")),
        )
    }

    private fun looksLikePlaylistArray(array: JsonArray): Boolean =
        array.size() > 0 && array.all { element ->
            element.isJsonObject && element.asJsonObject.let { row ->
                row.has("listid") || row.has("list_id") || row.has("global_collection_id")
            }
        }

    private fun orderMembership(items: List<AccountPlaylistTrackPresentation>): List<AccountPlaylistTrackPresentation> = when {
        items.isEmpty() -> emptyList()
        items.all { it.membership.providerFsort != null } -> items.sortedBy { it.membership.providerFsort }
        else -> items.sortedBy { it.membership.providerPosition }
    }

    private data class PlaylistPageEvidence(
        val totalVersion: Long,
        val providerTotalCount: Long,
        val rawRowCount: Int,
        val playlists: List<AccountPlaylistMembership>,
        val fingerprint: String,
    )

    private data class MembershipPageEvidence(
        val providerTotalCount: Int,
        val beginIndex: Int?,
        val listVersion: Int?,
        val page: Int?,
        val pageSize: Int?,
        val snap: String?,
        val rawRowCount: Int,
        val rows: List<MembershipRowEvidence>,
        val listName: String?,
        val fingerprint: String,
    )

    private data class MembershipRowEvidence(
        val mixSongId: String?,
        val fileId: String?,
        val providerFsort: Double?,
        val collectTime: Long?,
        val pagePosition: Int,
        val song: Song?,
        val providerWriteMetadata: AccountPlaylistTrackProviderWriteMetadata?,
    )

    private data class EmbeddedMembershipSongEvidence(
        val song: Song,
        val providerWriteMetadata: AccountPlaylistTrackProviderWriteMetadata?,
    )
}

private fun JsonObject.stringOrNull(name: String): String? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asString?.trim()?.takeIf(String::isNotEmpty)
}.getOrNull()

private fun JsonObject.firstString(vararg names: String): String? = names.firstNotNullOfOrNull(::stringOrNull)

private fun JsonObject.objectOrNull(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt
}.getOrNull()

private fun JsonObject.longOrNull(name: String): Long? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asLong
}.getOrNull()

private fun JsonObject.firstLong(vararg names: String): Long? = names.firstNotNullOfOrNull(::longOrNull)

private fun JsonObject.doubleOrNull(name: String): Double? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asDouble?.takeIf(Double::isFinite)
}.getOrNull()

private fun JsonObject.firstDouble(vararg names: String): Double? = names.firstNotNullOfOrNull(::doubleOrNull)

private fun firstQualityInfo(element: JsonElement?): JsonObject? {
    if (element == null || element.isJsonNull) return null
    return when {
        element.isJsonArray -> element.asJsonArray.firstNotNullOfOrNull { child -> firstQualityInfo(child) }
        element.isJsonObject -> element.asJsonObject.let { objectValue ->
            if (objectValue.has("hash") || objectValue.has("timelen") || objectValue.has("size") || objectValue.has("bitrate")) {
                objectValue
            } else {
                objectValue.entrySet().firstNotNullOfOrNull { (_, child) -> firstQualityInfo(child) }
            }
        }
        else -> null
    }
}

private fun normalizeMembershipSongTitle(rawTitle: String, artist: String): String {
    if (artist.isBlank()) return rawTitle
    val prefix = "$artist - "
    if (!rawTitle.startsWith(prefix)) return rawTitle
    return rawTitle.removePrefix(prefix).trim().takeIf(String::isNotBlank) ?: rawTitle
}

private fun extractTags(element: JsonElement?): List<String> {
    if (element == null || element.isJsonNull) return emptyList()
    return when {
        element.isJsonPrimitive -> element.asString.trim().takeIf(String::isNotEmpty)?.let(::listOf).orEmpty()
        element.isJsonArray -> element.asJsonArray.flatMap(::extractTags)
        element.isJsonObject -> element.asJsonObject.firstString("name", "title", "tag")?.let(::listOf).orEmpty()
        else -> emptyList()
    }.distinct()
}

private fun <T> invalid(): AccountReadResult<T> = AccountReadResult.Failure(AccountReadFailure.InvalidResponse)
