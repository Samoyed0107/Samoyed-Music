package com.wenking.samoyedmusic.feature.account.write.remote

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_DELETE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNSAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_ADD_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_DELETE_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_SAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_COLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNCOLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteContract
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity
import java.util.Locale

internal data class LiteV4SavePlaylistCommand(
    val name: String,
    val totalVersion: Long,
    val source: LitePlaylistSourceIdentity,
) {
    init {
        require(name.isNotBlank())
        require(totalVersion >= 0L)
    }
}

internal data class LiteV3DeleteListCommand(
    val providerListId: String,
    val totalVersion: Long,
    val providerType: Int,
    val contract: LiteAccountCollectionWriteContract,
) {
    init {
        require(providerListId.toIntOrNull()?.let { it > 0 } == true)
        require(totalVersion >= 0L)
        require(
            (contract == LITE_V3_DELETE_OWNED_CONTRACT && providerType == 0) ||
                (contract == LITE_V3_UNSAVE_PLAYLIST_CONTRACT && providerType == 1) ||
                (contract == LITE_V3_UNCOLLECT_ALBUM_CONTRACT && providerType == 1),
        )
    }
}

internal data class LiteV4AddSongOccurrence(
    val song: AccountWriteSong,
    val sort: Int,
) {
    init {
        require(sort >= 0)
        require(song.canonicalSong.nativeId.toLongOrNull()?.let { it > 0L } == true)
    }
}

internal data class LiteV4SongDestination(
    val providerListId: String,
    val providerListVersion: Int,
    val providerType: Int,
) {
    init {
        require(providerListId.toIntOrNull()?.let { it > 0 } == true)
        require(providerListVersion >= 0)
        require(providerType >= 0)
    }
}

internal data class LiteV4DeleteSongMember(
    val providerFileId: String,
) {
    init {
        require(providerFileId.toIntOrNull()?.let { it > 0 } == true)
    }
}

internal class KugouLiteAccountCollectionWriteRequestFactory {
    fun collectAlbum(
        source: LiteAlbumSource2Candidate,
        totalVersion: Long,
    ): AuthenticatedRequest = AuthenticatedRequest(
        backend = KugouBackend.LITE,
        purpose = LITE_V4_COLLECT_ALBUM_CONTRACT.purpose,
        endpoint = LITE_V4_COLLECT_ALBUM_CONTRACT.endpoint,
        method = "POST",
        body = source.proposalBody(totalVersion),
    )

    fun savePlaylist(command: LiteV4SavePlaylistCommand): AuthenticatedRequest =
        AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = LITE_V4_SAVE_PLAYLIST_CONTRACT.purpose,
            endpoint = LITE_V4_SAVE_PLAYLIST_CONTRACT.endpoint,
            method = "POST",
            body = JsonObject().apply {
                addProperty("total_ver", command.totalVersion)
                addProperty("name", command.name)
                addProperty("type", 1)
                addProperty("source", 1)
                addProperty("list_create_userid", command.source.creatorUserId)
                if (command.source.sourceGlobalId != null) {
                    addProperty("list_create_listid", 0)
                } else {
                    addProperty("list_create_listid", command.source.sourceListId)
                }
                command.source.sourceGlobalId?.let { addProperty("list_create_gid", it) }
            }.toString(),
        )

    fun deleteList(command: LiteV3DeleteListCommand): AuthenticatedRequest =
        AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = command.contract.purpose,
            endpoint = command.contract.endpoint,
            method = "POST",
            body = JsonObject().apply {
                addProperty("listid", command.providerListId)
                addProperty("total_ver", command.totalVersion)
                addProperty("type", command.providerType)
            }.toString(),
        )

    fun addSongs(
        destination: LiteV4SongDestination,
        occurrences: List<LiteV4AddSongOccurrence>,
    ): AuthenticatedRequest {
        require(occurrences.isNotEmpty() && occurrences.size <= 300)
        return AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = LITE_V4_ADD_SONGS_CONTRACT.purpose,
            endpoint = LITE_V4_ADD_SONGS_CONTRACT.endpoint,
            method = "POST",
            body = JsonObject().apply {
                addProperty("listid", destination.providerListId)
                addProperty("list_ver", destination.providerListVersion)
                addProperty("type", destination.providerType)
                add("data", JsonArray().apply {
                    occurrences.forEach { occurrence ->
                        val song = occurrence.song
                        add(JsonObject().apply {
                            addProperty("number", 1)
                            addProperty("name", song.name + "|mp3")
                            addProperty("hash", song.providerHash.lowercase(Locale.ROOT))
                            addProperty("size", song.sizeBytes ?: 0L)
                            addProperty("sort", occurrence.sort)
                            addProperty("timelen", song.timelenMs ?: 0L)
                            addProperty("bitrate", song.providerBitrate ?: 0)
                            addProperty("album_id", song.providerAlbumId ?: "0")
                            addProperty("mixsongid", song.canonicalSong.nativeId)
                        })
                    }
                })
            }.toString(),
        )
    }

    fun deleteSongs(
        destination: LiteV4SongDestination,
        members: List<LiteV4DeleteSongMember>,
    ): AuthenticatedRequest {
        require(members.isNotEmpty())
        require(members.map { it.providerFileId }.distinct().size == members.size)
        return AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = LITE_V4_DELETE_SONGS_CONTRACT.purpose,
            endpoint = LITE_V4_DELETE_SONGS_CONTRACT.endpoint,
            method = "POST",
            body = JsonObject().apply {
                addProperty("listid", destination.providerListId)
                addProperty("list_ver", destination.providerListVersion)
                addProperty("type", destination.providerType)
                add("data", JsonArray().apply {
                    members.forEach { member ->
                        add(JsonObject().apply { addProperty("fileid", member.providerFileId) })
                    }
                })
            }.toString(),
        )
    }
}
