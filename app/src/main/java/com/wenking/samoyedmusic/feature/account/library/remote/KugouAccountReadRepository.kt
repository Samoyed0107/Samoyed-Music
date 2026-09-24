package com.wenking.samoyedmusic.feature.account.library.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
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
        val items = mutableListOf<AccountPlaylistTrackMembership>()
        val fingerprints = mutableSetOf<String>()
        var rawRows = 0
        var unresolvedRows = 0
        var providerTotal: Int? = null
        var listName: String? = null

        for (page in 1..maxPages) {
            val response = execute(context, requestFactory.membership(providerListId, page, pageSize))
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
            val expectedTotal = providerTotal
            if (expectedTotal == null) {
                providerTotal = pageValue.providerTotalCount
                listName = pageValue.listName
            } else if (expectedTotal != pageValue.providerTotalCount) {
                return invalid()
            }
            if (pageValue.rawRowCount > 0 && !fingerprints.add(pageValue.fingerprint)) return invalid()

            pageValue.rows.forEach { row ->
                val providerPosition = rawRows + row.pagePosition
                val songNativeId = row.mixSongId
                if (songNativeId == null) {
                    unresolvedRows += 1
                } else {
                    items += AccountPlaylistTrackMembership(
                        canonicalSong = RemoteCatalogRef(
                            provider = RemoteCatalogProvider.Kugou,
                            entityKind = RemoteCatalogEntityKind.Song,
                            nativeId = songNativeId,
                        ),
                        providerFileId = row.fileId,
                        listSort = row.listSort,
                        collectTime = row.collectTime,
                        providerPosition = providerPosition,
                    )
                }
            }
            rawRows += pageValue.rawRowCount
            val total = providerTotal ?: pageValue.providerTotalCount
            if (rawRows > total) return invalid()
            if (rawRows < total && pageValue.rawRowCount < pageSize) return invalid()
            if (rawRows == total) {
                return AccountReadResult.Success(
                    AccountPlaylistTrackSnapshot(
                        providerListId = providerListId,
                        providerTotalCount = total,
                        rawRowCount = rawRows,
                        unresolvedRowCount = unresolvedRows,
                        items = orderMembership(items),
                        listName = listName,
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
        val items = data.get("items")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return invalid()
        val rows = ArrayList<MembershipRowEvidence>(items.size())
        items.forEachIndexed { index, element ->
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
            rows += MembershipRowEvidence(
                mixSongId = row.firstString("mixsongid", "mix_song_id"),
                fileId = row.stringOrNull("fileid"),
                listSort = row.firstLong("list_sort", "sort"),
                collectTime = row.firstLong("collect_time", "collecttime"),
                pagePosition = index,
            )
        }
        return AccountReadResult.Success(
            MembershipPageEvidence(
                providerTotalCount = count,
                beginIndex = beginIndex,
                rawRowCount = items.size(),
                rows = rows,
                listName = data.stringOrNull("list_name"),
                fingerprint = items.joinToString("\u001f") { it.toString() },
            ),
        )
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
        val providerType = row.intOrNull("type")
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

    private fun orderMembership(items: List<AccountPlaylistTrackMembership>): List<AccountPlaylistTrackMembership> = when {
        items.isEmpty() -> emptyList()
        items.all { it.listSort != null } -> items.sortedBy { it.listSort }
        else -> items.sortedBy { it.providerPosition }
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
        val rawRowCount: Int,
        val rows: List<MembershipRowEvidence>,
        val listName: String?,
        val fingerprint: String,
    )

    private data class MembershipRowEvidence(
        val mixSongId: String?,
        val fileId: String?,
        val listSort: Long?,
        val collectTime: Long?,
        val pagePosition: Int,
    )
}

private fun JsonObject.stringOrNull(name: String): String? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asString?.trim()?.takeIf(String::isNotEmpty)
}.getOrNull()

private fun JsonObject.firstString(vararg names: String): String? = names.firstNotNullOfOrNull(::stringOrNull)

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt
}.getOrNull()

private fun JsonObject.longOrNull(name: String): Long? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asLong
}.getOrNull()

private fun JsonObject.firstLong(vararg names: String): Long? = names.firstNotNullOfOrNull(::longOrNull)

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
