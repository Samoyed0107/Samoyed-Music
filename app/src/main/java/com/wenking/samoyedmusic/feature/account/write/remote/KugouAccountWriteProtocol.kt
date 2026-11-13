package com.wenking.samoyedmusic.feature.account.write.remote

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSongProvenance
import com.wenking.samoyedmusic.feature.account.write.CreatePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.CollectAlbumCommand
import com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectV5Candidate
import com.wenking.samoyedmusic.feature.account.write.SavePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.verifiedLitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.account.write.FavoriteLatencyLog
import java.util.Locale

internal val ACCOUNT_WRITE_ADD_LIST_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-add-list")
internal val ACCOUNT_WRITE_DELETE_LIST_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-delete-list")
internal val ACCOUNT_WRITE_ADD_SONGS_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-add-songs")
internal val ACCOUNT_WRITE_DELETE_SONGS_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-delete-songs")
internal val ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE = AuthenticatedRequestPurpose("account-write-cloudlist-modify-list-v4-rename")
internal const val ACCOUNT_WRITE_ADD_SONGS_ENDPOINT = "/cloudlist.service/v7/add_song"
internal const val ACCOUNT_WRITE_DELETE_SONGS_ENDPOINT = "/cloudlist.service/v5/delete_songs"
internal const val ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT = "/cloudlist.service/v4/modify_list"

internal data class AccountWriteDestinationContext(
    val providerListId: String,
    val providerListVersion: Int,
    val providerType: Int,
) {
    init {
        require(providerListId.isNotBlank())
        require(providerListVersion >= 0)
    }
}

internal data class AccountWriteDeleteContext(
    val providerListId: Long,
    val totalVersion: Long,
    val providerType: Int,
) {
    init {
        require(providerListId > 0L)
        require(totalVersion >= 0L)
        require(providerType >= 0)
    }
}

internal data class AccountWriteRenameContext(
    val providerListId: Int,
    val totalVersion: Long,
    val providerType: Int,
    val newName: String,
    val sort: Int,
    val tags: String,
    val intro: String,
    val isPrivate: Boolean,
    val isMutual: Boolean,
) {
    init {
        require(providerListId > 0)
        require(totalVersion >= 0L)
        require(providerType == 0)
        require(newName.isNotBlank())
    }
}

internal data class AccountWriteAddOccurrence(
    val song: AccountWriteSong,
    val providerFsort: Double,
) {
    init {
        require(providerFsort.isFinite())
    }
}

internal class KugouAccountWriteRequestFactory(
    private val gson: Gson = Gson(),
) {
    fun createPlaylist(command: CreatePlaylistCommand): AuthenticatedRequest = AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE,
        endpoint = "/cloudlist.service/v5/add_list",
        method = "POST",
        body = gson.toJson(addListBody(
            name = command.name,
            type = 0,
            providerPrivateFlag = command.providerPrivateFlag,
            sourceGid = "",
        )),
    )

    fun savePlaylist(command: SavePlaylistCommand): AuthenticatedRequest = AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE,
        endpoint = "/cloudlist.service/v5/add_list",
        method = "POST",
        body = gson.toJson(addListBody(
            name = command.name,
            type = 1,
            providerPrivateFlag = command.providerPrivateFlag,
            sourceGid = command.canonicalPlaylist.nativeId,
        ).apply {
            // A structured collection GID carries the original owner/list identity.
            // Keep it distinct from the account membership allocated by this Save.
            val gid = command.canonicalPlaylist.nativeId
            verifiedLitePlaylistSourceIdentity(gid.split('_').getOrNull(2), null, gid)?.let { source ->
                addProperty("list_create_userid", source.creatorUserId.toLong())
                addProperty("list_create_listid", source.sourceListId.toLong())
            }
        }),
    )

    fun collectAlbum(command: CollectAlbumCommand): AuthenticatedRequest = AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE,
        endpoint = "/cloudlist.service/v5/add_list",
        method = "POST",
        body = AlbumCollectV5Candidate(
            albumCatalogId = command.canonicalAlbum.nativeId.toLong(),
            artistProviderId = command.artistProviderId,
            albumName = command.albumName,
        ).semanticBody(),
    )

    fun renamePlaylist(context: AccountWriteRenameContext): AuthenticatedRequest = AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE,
        endpoint = ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT,
        method = "POST",
        body = gson.toJson(JsonObject().apply {
            addProperty("total_ver", context.totalVersion)
            addProperty("listid", context.providerListId)
            addProperty("type", context.providerType)
            addProperty("name", context.newName)
            addProperty("sort", context.sort)
            addProperty("is_pri", context.isPrivate)
            addProperty("is_mutual", context.isMutual)
            addProperty("support_pub", 1)
            addProperty("tags", context.tags)
            addProperty("intro", context.intro)
        }),
    )

    fun deletePlaylist(target: AccountWriteDeleteContext): AuthenticatedRequest = deleteList(target)

    fun unsavePlaylist(target: AccountWriteDeleteContext): AuthenticatedRequest = deleteList(target)

    fun addSong(
        destination: AccountWriteDestinationContext,
        song: AccountWriteSong,
        providerFsort: Double,
    ): AuthenticatedRequest = addSongs(
        destination,
        listOf(AccountWriteAddOccurrence(song, providerFsort)),
    )

    fun addSongs(
        destination: AccountWriteDestinationContext,
        occurrences: List<AccountWriteAddOccurrence>,
    ): AuthenticatedRequest {
        require(occurrences.isNotEmpty())
        val listId = requireNotNull(destination.providerListId.toIntOrNull()) {
            "ACCOUNT-W V7 add_song requires an Int provider listid."
        }
        val scenes = occurrences.map { deriveAccountAddScene(it.song.provenance) }.distinct()
        require(scenes.size == 1) { "ACCOUNT-W add_song batch requires one request-level scene." }
        val data = JsonArray().apply {
            occurrences.forEach { occurrence ->
                val song = occurrence.song
                val mixSongId = requireNotNull(song.canonicalSong.nativeId.toLongOrNull()?.takeIf { it > 0L }) {
                    "ACCOUNT-W V7 add_song requires a positive Long canonical MixSongID."
                }
                val timelen = requireNotNull(song.timelenMs) { "ACCOUNT-W add_song requires provider timelen." }
                val size = requireNotNull(song.sizeBytes) { "ACCOUNT-W add_song requires provider size." }
                val rawBitrate = requireNotNull(song.providerBitrate) { "ACCOUNT-W add_song requires provider bitrate." }
                add(JsonObject().apply {
                    addProperty("name", song.name)
                    addProperty("hash", normalizeAccountAddV7Hash(song.providerHash))
                    addProperty("mixsongid", mixSongId)
                    addProperty("timelen", timelen)
                    addProperty("size", size)
                    addProperty("fsort", occurrence.providerFsort)
                    addProperty("bitrate", normalizeAccountAddBitrate(rawBitrate))
                })
            }
        }
        return AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = ACCOUNT_WRITE_ADD_SONGS_PURPOSE,
            endpoint = ACCOUNT_WRITE_ADD_SONGS_ENDPOINT,
            method = "POST",
            body = gson.toJson(JsonObject().apply {
                addProperty("listid", listId)
                addProperty("list_ver", destination.providerListVersion)
                addProperty("type", destination.providerType)
                addProperty("scene", scenes.single())
                addProperty("mode", 1)
                addProperty("slow_upload", 1)
                add("data", data)
            }),
        )
    }

    fun deleteSongs(destination: AccountWriteDestinationContext, providerFileIds: List<String>): AuthenticatedRequest {
        require(providerFileIds.isNotEmpty())
        val listId = requireNotNull(destination.providerListId.toIntOrNull()) {
            "ACCOUNT-W V5 delete_songs requires an Int provider listid."
        }
        require(listId != 0) { "ACCOUNT-W V5 delete_songs requires a nonzero Int provider listid." }
        val fileIds = providerFileIds.map { providerFileId ->
            requireNotNull(providerFileId.toIntOrNull()) {
                "ACCOUNT-W V5 delete_songs requires Int provider fileids."
            }.also { require(it > 0) { "ACCOUNT-W V5 delete_songs requires positive Int provider fileids." } }
        }
        val data = JsonArray().apply {
            fileIds.forEach { providerFileId ->
                add(JsonObject().apply { addProperty("fileid", providerFileId) })
            }
        }
        return AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = ACCOUNT_WRITE_DELETE_SONGS_PURPOSE,
            endpoint = ACCOUNT_WRITE_DELETE_SONGS_ENDPOINT,
            method = "POST",
            body = gson.toJson(JsonObject().apply {
                addProperty("listid", listId)
                addProperty("list_ver", destination.providerListVersion)
                addProperty("type", destination.providerType)
                addProperty("scene", "false,2")
                add("data", data)
            }),
        )
    }

    private fun addListBody(
        name: String,
        type: Int,
        providerPrivateFlag: Int,
        sourceGid: String,
    ): JsonObject = JsonObject().apply {
        addProperty("total_ver", 0)
        addProperty("name", name)
        addProperty("type", type)
        addProperty("source", 1)
        addProperty("is_pri", providerPrivateFlag)
        addProperty("list_create_userid", 0)
        addProperty("list_create_listid", 0)
        addProperty("list_create_gid", sourceGid)
        addProperty("from_shupinmv", 0)
    }

    private fun deleteList(target: AccountWriteDeleteContext): AuthenticatedRequest {
        return AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = ACCOUNT_WRITE_DELETE_LIST_PURPOSE,
            endpoint = ACCOUNT_DELETE_LIST_SECURE_URL,
            method = "POST",
            body = gson.toJson(JsonObject().apply {
                addProperty("listid", target.providerListId)
                addProperty("total_ver", target.totalVersion)
                addProperty("type", target.providerType)
            }),
        )
    }
}

internal const val ACCOUNT_DELETE_LIST_SECURE_URL = "https://gateway.kugou.com/v2/delete_list"

private fun normalizeAccountAddV7Hash(hash: String): String {
    val lowercase = hash.lowercase(Locale.getDefault())
    // Standard 20.8.0 xl1.b.A: only the .m4a suffix enables literal replacement.
    return if (lowercase.endsWith(".m4a", ignoreCase = true)) lowercase.replace(".m4a", "") else lowercase
}

internal fun normalizeAccountAddBitrate(rawBitrate: Int): Int {
    val normalized = if (rawBitrate > Short.MAX_VALUE.toInt()) rawBitrate / 1_000 else rawBitrate
    return normalized.takeIf { it in 1..Short.MAX_VALUE.toInt() } ?: 128
}

internal fun deriveAccountAddScene(provenance: AccountWriteSongProvenance?): String {
    val source = provenance?.globalCollectionId ?: provenance?.source
    return "false;${source ?: "null"}"
}

internal sealed interface KugouWriteResponseResult {
    data class Accepted(val providerListId: String? = null) : KugouWriteResponseResult
    data class Rejected(val failure: AccountWriteFailure) : KugouWriteResponseResult
    data object UnknownAcknowledgement : KugouWriteResponseResult
}

internal class KugouAccountWriteResponseParser {
    /** Native add-list success carries info.code=1 and the saved membership's listid. */
    fun parsePlaylistSave(response: AuthenticatedResponse): KugouWriteResponseResult {
        if (response.statusCode !in 200..299) return parse(response, requireProviderListId = true)
        val root = runCatching {
            JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        }.getOrNull() ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val data = root.objectOrNull("data")
        val info = data?.objectOrNull("info")
        FavoriteLatencyLog.emit {
            "playlist_save_ack status=${root.strictAckIntOrNull("status")} " +
                "code=${root.firstStrictAckInt("code", "error_code")} " +
                "topId=${root.has("listid") || root.has("list_id")} " +
                "dataId=${data?.has("listid") == true || data?.has("list_id") == true} " +
                "infoPresent=${info != null} infoCode=${info?.strictAckIntOrNull("code")} " +
                "infoId=${info?.has("listid") == true}"
        }
        val status = root.strictAckIntOrNull("status") ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        val code = root.firstStrictAckInt("code", "error_code")
        for (name in listOf("code", "error_code").filter(root::has)) {
            val explicitCode = root.strictAckIntOrNull(name) ?: return KugouWriteResponseResult.UnknownAcknowledgement
            if (explicitCode != 0) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val infoCode = info?.strictAckIntOrNull("code")
        if (code == null && infoCode != 1) return KugouWriteResponseResult.UnknownAcknowledgement
        if (info != null && infoCode == null) return KugouWriteResponseResult.UnknownAcknowledgement
        if (infoCode != null && infoCode != 1) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }

        val ids = mutableListOf<String>()
        fun collectIds(container: JsonObject?, vararg names: String): Boolean {
            container ?: return true
            names.filter(container::has).forEach { name ->
                val raw = container.firstString(name) ?: return false
                val normalized = raw.toLongOrNull()?.takeIf { it > 0L }?.toString() ?: return false
                ids += normalized
            }
            return true
        }
        if (!collectIds(root, "listid", "list_id") ||
            !collectIds(data, "listid", "list_id") ||
            !collectIds(info, "listid", "list_id")
        ) return KugouWriteResponseResult.UnknownAcknowledgement
        val distinctIds = ids.distinct()
        if (distinctIds.size > 1) return KugouWriteResponseResult.UnknownAcknowledgement
        // Legacy outer success can be reconciled by Root, but does not authorize an ACK-bound delete.
        val nativeMembershipId = if (infoCode == 1 &&
            (info?.has("listid") == true || info?.has("list_id") == true)
        ) distinctIds.singleOrNull() else null
        return KugouWriteResponseResult.Accepted(nativeMembershipId)
    }

    /** Album add-list ACK; counters/version are optional synchronization metadata. */
    fun parseAlbumCollect(response: AuthenticatedResponse): KugouWriteResponseResult {
        val resource = runCatching { JsonParser.parseString(response.body).asJsonObject }
            .getOrNull()?.objectOrNull("data")?.objectOrNull("info")
        val resourceCode = resource?.strictAckIntOrNull("code")
        if (resourceCode != null && resourceCode != 1)
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        val native = parsePlaylistSave(response)
        if (native !is KugouWriteResponseResult.Accepted || native.providerListId != null) return native
        val legacy = parse(response, requireProviderListId = true)
        if (legacy is KugouWriteResponseResult.Accepted) return legacy
        // info.code=1 is a resource ACK even when its optional membership ID is absent.
        val root = runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrNull()
        return if (root?.objectOrNull("data")?.objectOrNull("info")?.strictAckIntOrNull("code") == 1)
            native else KugouWriteResponseResult.UnknownAcknowledgement
    }

    fun parseAlbumUncollect(response: AuthenticatedResponse): KugouWriteResponseResult {
        val envelope = parse(response, requireProviderListId = false)
        if (envelope !is KugouWriteResponseResult.Accepted) return envelope
        val root = runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrNull()
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        for (name in listOf("code", "error_code").filter(root::has)) {
            val code = root.strictAckIntOrNull(name) ?: return KugouWriteResponseResult.UnknownAcknowledgement
            if (code != 0) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val info = root.objectOrNull("data")?.get("info") ?: return envelope
        val rows = when {
            info.isJsonArray -> info.asJsonArray.toList()
            info.isJsonObject -> listOf(info)
            else -> return KugouWriteResponseResult.UnknownAcknowledgement
        }
        for (element in rows) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return KugouWriteResponseResult.UnknownAcknowledgement
            if (!row.has("code")) continue
            val code = row.strictAckIntOrNull("code") ?: return KugouWriteResponseResult.UnknownAcknowledgement
            if (code != 1) return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        return envelope
    }

    fun parseCreate(response: AuthenticatedResponse): KugouWriteResponseResult {
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession)
        }
        if (response.statusCode !in 200..299) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val root = runCatching {
            JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        }.getOrNull() ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val status = root.strictAckIntOrNull("status")
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val code = root.firstStrictAckInt("code", "error_code")
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1 || code != 0) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val providerListId = root.firstString("listid", "list_id")
            ?: root.objectOrNull("data")?.firstString("listid", "list_id")
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (providerListId.toLongOrNull()?.let { it <= 0L } == true) {
            return KugouWriteResponseResult.UnknownAcknowledgement
        }
        return KugouWriteResponseResult.Accepted(providerListId)
    }

    fun parseRenameV4(response: AuthenticatedResponse): KugouWriteResponseResult {
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession)
        }
        val root = runCatching {
            JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        }.getOrNull() ?: return KugouWriteResponseResult.UnknownAcknowledgement
        val status = root.strictAckIntOrNull("status")
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (status != 1) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val infoCode = root.objectOrNull("data")
            ?.objectOrNull("info")
            ?.strictAckIntOrNull("code")
            ?: return KugouWriteResponseResult.UnknownAcknowledgement
        if (response.statusCode != 200) {
            return if (infoCode == 1) {
                KugouWriteResponseResult.UnknownAcknowledgement
            } else {
                KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
            }
        }
        return if (infoCode == 1) {
            KugouWriteResponseResult.Accepted()
        } else {
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
    }

    fun parseAddSongV7(response: AuthenticatedResponse): KugouWriteResponseResult {
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession)
        }
        if (response.statusCode !in 200..299) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val bodyBytes = response.bodyBytes
            ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        val decoded = try {
            KugouAddSongV7WireDecoder.decode(bodyBytes)
        } catch (_: IllegalArgumentException) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        }
        return if (decoded.status == 1L) {
            KugouWriteResponseResult.Accepted()
        } else {
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
    }

    fun parseDeleteSongsV5(response: AuthenticatedResponse): KugouWriteResponseResult {
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession)
        }
        if (response.statusCode !in 200..299) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val bodyBytes = response.bodyBytes
            ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        val decoded = try {
            KugouDeleteSongsV5WireDecoder.decode(bodyBytes)
        } catch (_: IllegalArgumentException) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        }
        return if (decoded.status == 1L) {
            KugouWriteResponseResult.Accepted()
        } else {
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
    }

    fun parse(response: AuthenticatedResponse, requireProviderListId: Boolean): KugouWriteResponseResult {
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession)
        }
        if (response.statusCode !in 200..299) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }
        val root = try {
            JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        } catch (_: RuntimeException) {
            null
        } ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)

        val status = root.intOrNull("status")
            ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        val code = root.firstInt("code", "error_code")
            ?: return KugouWriteResponseResult.Rejected(AccountWriteFailure.InvalidResponse)
        if (status != 1 || code != 0) {
            return KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure)
        }

        val providerListId = root.firstString("listid", "list_id")
            ?: root.objectOrNull("data")?.firstString("listid", "list_id")
        if (requireProviderListId) {
            // Provider may have committed a non-idempotent create despite an ACK
            // without an assigned id. This is uncertain, not a proven rejection.
            val positiveId = providerListId?.takeIf { id -> id.toLongOrNull()?.let { it > 0L } ?: true }
                ?: return KugouWriteResponseResult.UnknownAcknowledgement
            return KugouWriteResponseResult.Accepted(positiveId)
        }
        return KugouWriteResponseResult.Accepted(providerListId)
    }
}

private fun JsonObject.objectOrNull(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.firstString(vararg names: String): String? = names.firstNotNullOfOrNull { name ->
    runCatching { get(name)?.takeUnless(JsonElement::isJsonNull)?.asString?.trim()?.takeIf(String::isNotEmpty) }.getOrNull()
}

private fun JsonObject.firstInt(vararg names: String): Int? = names.firstNotNullOfOrNull { name -> intOrNull(name) }

private fun JsonObject.firstStrictAckInt(vararg names: String): Int? =
    names.firstNotNullOfOrNull { name -> strictAckIntOrNull(name) }

private fun JsonObject.strictAckIntOrNull(name: String): Int? {
    val primitive = get(name)
        ?.takeUnless(JsonElement::isJsonNull)
        ?.takeIf(JsonElement::isJsonPrimitive)
        ?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: return null
    val raw = primitive.asString
    if (!ACK_INTEGER.matches(raw)) return null
    return raw.toIntOrNull()
}

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt
}.getOrNull()

private val ACK_INTEGER = Regex("-?(?:0|[1-9][0-9]*)")
