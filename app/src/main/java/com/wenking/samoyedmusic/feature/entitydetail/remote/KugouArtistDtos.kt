package com.wenking.samoyedmusic.feature.entitydetail.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.entitydetail.ArtistAlbumSummary
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class KugouArtistDetailEvidence(
    val nativeId: String,
    val name: String,
    val artworkUrl: String?,
    val introduction: String?,
    val followerCount: Long?,
    val songCount: Int?,
    val albumCount: Int?,
    val mvCount: Int?,
)

internal data class KugouArtistSongEvidence(
    val song: Song,
    val albumCanonicalId: String?,
    val artistRefs: List<ArtistRef>,
)

internal data class KugouArtistSongPageEvidence(
    val totalCount: Int,
    val rawRowCount: Int,
    val rawPageFingerprint: String,
    val songs: List<KugouArtistSongEvidence>,
)

internal data class KugouArtistAlbumPageEvidence(
    val totalCount: Int,
    val rawRowCount: Int,
    val rawPageFingerprint: String,
    val albums: List<ArtistAlbumSummary>,
)

private data class KugouArtistDetailEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    val errmsg: String?,
    val msg: String?,
    val data: JsonObject?,
)

private data class KugouArtistDetailDto(
    @SerializedName("author_id") val authorId: JsonElement?,
    @SerializedName("author_name") val authorName: String?,
    @SerializedName("sizable_avatar") val sizableAvatar: String?,
    val intro: String?,
    val fansnums: Long?,
    @SerializedName("song_count") val songCount: Int?,
    @SerializedName("album_count") val albumCount: Int?,
    @SerializedName("mv_count") val mvCount: Int?,
)

private data class KugouArtistSongsEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    val errmsg: String?,
    val data: KugouArtistSongsDataDto?,
)

private data class KugouArtistSongsDataDto(
    val total: Int?,
    val songs: List<KugouArtistSongDto>?,
)

private data class KugouArtistSongDto(
    @SerializedName("album_audio_id") val albumAudioId: JsonElement?,
    @SerializedName("audio_id") val audioId: JsonElement?,
    @SerializedName("audio_name") val audioName: String?,
    @SerializedName("author_name") val authorName: String?,
    @SerializedName("author_id") val authorId: JsonElement?,
    val authors: List<KugouArtistAuthorDto>?,
    @SerializedName("album_id") val albumId: JsonElement?,
    @SerializedName("album_info") val albumInfo: JsonElement?,
    @SerializedName("audio_info") val audioInfo: KugouArtistAudioInfoDto?,
)

// Optional album metadata must not make a valid artist song fail Gson deserialization.
private fun JsonElement?.artistAlbumText(field: String): String? =
    this?.takeIf { it.isJsonObject }?.asJsonObject?.get(field)
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private data class KugouArtistAuthorDto(
    @SerializedName("author_id") val authorId: JsonElement?,
    @SerializedName("author_name") val authorName: String?,
    val base: KugouArtistAuthorBaseDto?,
)

private data class KugouArtistAuthorBaseDto(
    @SerializedName("author_id") val authorId: JsonElement?,
    @SerializedName("author_name") val authorName: String?,
)

private data class KugouArtistAudioInfoDto(
    val hash: String?,
    val timelength: Long?,
)

private data class KugouArtistAlbumsEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    val errmsg: String?,
    val total: Int?,
    val data: List<KugouArtistAlbumDto>?,
)

private data class KugouArtistAlbumDto(
    @SerializedName("album_id") val albumId: JsonElement?,
    @SerializedName("album_name") val albumName: String?,
    @SerializedName("publish_date") val publishDate: String?,
    @SerializedName("sizable_cover") val sizableCover: String?,
    @SerializedName("author_name") val authorName: String?,
    val authors: List<KugouArtistAlbumAuthorDto>?,
    val intro: String?,
)

private data class KugouArtistAlbumAuthorDto(
    @SerializedName("author_id") val authorId: JsonElement?,
    @SerializedName("author_name") val authorName: String?,
)

internal class KugouArtistDetailResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String, expectedNativeId: String): RemoteDataResult<KugouArtistDetailEvidence?> {
        val envelope = parseJson<KugouArtistDetailEnvelopeDto>(body) ?: return invalid()
        providerFailure(envelope.errorCode, envelope.errmsg ?: envelope.msg)?.let { return it }
        if (envelope.status != 1) return invalid()
        val data = envelope.data ?: return invalid()
        if (data.entrySet().isEmpty()) return RemoteDataResult.Success(null)
        val dto = try {
            gson.fromJson(data, KugouArtistDetailDto::class.java)
        } catch (_: RuntimeException) {
            null
        } ?: return invalid()
        val nativeId = dto.authorId.opaqueId() ?: return invalid()
        if (nativeId != expectedNativeId) return invalid()
        val name = dto.authorName?.takeIf(String::isNotBlank) ?: return invalid()
        if (listOfNotNull(dto.songCount, dto.albumCount, dto.mvCount).any { it < 0 }) return invalid()
        if (dto.fansnums != null && dto.fansnums < 0L) return invalid()
        return RemoteDataResult.Success(
            KugouArtistDetailEvidence(
                nativeId = nativeId,
                name = name,
                artworkUrl = normalizeKugouArtistArtwork(dto.sizableAvatar),
                introduction = dto.intro?.takeIf(String::isNotBlank),
                followerCount = dto.fansnums,
                songCount = dto.songCount,
                albumCount = dto.albumCount,
                mvCount = dto.mvCount,
            ),
        )
    }

    private inline fun <reified T> parseJson(body: String): T? = try {
        gson.fromJson(body, T::class.java)
    } catch (_: JsonParseException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

internal class KugouArtistSongsResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String, pageSize: Int): RemoteDataResult<KugouArtistSongPageEvidence> {
        val envelope = parseJson<KugouArtistSongsEnvelopeDto>(body) ?: return invalid()
        providerFailure(envelope.errorCode, envelope.errmsg)?.let { return it }
        if (envelope.status != 1) return invalid()
        val data = envelope.data ?: return invalid()
        val total = data.total?.takeIf { it >= 0 } ?: return invalid()
        val rows = data.songs ?: return invalid()
        if (rows.size > pageSize || rows.size > total) return invalid()
        val rawPageFingerprint = rawMembershipFingerprint(
            gson,
            rows.map(::songRawMembershipKey),
        )
        val mapped = ArrayList<KugouArtistSongEvidence>(rows.size)
        for (row in rows) {
            when (val result = mapSong(row)) {
                SongMapping.Identityless -> Unit
                SongMapping.Invalid -> return invalid()
                is SongMapping.Mapped -> mapped += result.value
            }
        }
        return RemoteDataResult.Success(
            KugouArtistSongPageEvidence(
                totalCount = total,
                rawRowCount = rows.size,
                rawPageFingerprint = rawPageFingerprint,
                songs = mapped,
            ),
        )
    }

    private fun mapSong(dto: KugouArtistSongDto): SongMapping {
        val nativeSongId = dto.albumAudioId.opaqueId() ?: return SongMapping.Identityless
        val title = dto.audioName?.takeIf(String::isNotBlank) ?: return SongMapping.Invalid
        val durationMs = dto.audioInfo?.timelength?.let { if (it < 0L) return SongMapping.Invalid else it }
        val artistRefs = dto.authors.orEmpty().mapNotNull { author ->
            val nativeId = (author.authorId ?: author.base?.authorId).opaqueId() ?: return@mapNotNull null
            val name = (author.authorName ?: author.base?.authorName)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            ArtistRef(
                id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, nativeId).canonicalId(),
                name = name,
            )
        }
        val fallbackArtistRef = if (artistRefs.isEmpty()) {
            val nativeId = dto.authorId.opaqueId()
            val name = dto.authorName?.takeIf(String::isNotBlank)
            if (nativeId != null && name != null) {
                listOf(
                    ArtistRef(
                        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, nativeId).canonicalId(),
                        name = name,
                    ),
                )
            } else {
                emptyList()
            }
        } else {
            artistRefs
        }
        val artistName = dto.authorName?.takeIf(String::isNotBlank)
            ?: fallbackArtistRef.joinToString(separator = "、", transform = ArtistRef::name)
        val albumCanonicalId = dto.albumId.opaqueId()?.let { albumNativeId ->
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, albumNativeId).canonicalId()
        }
        val song = Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeSongId).canonicalId(),
            hash = dto.audioInfo?.hash?.takeIf(String::isNotBlank),
            title = title,
            artist = artistName,
            album = dto.albumInfo.artistAlbumText("album_name")?.takeIf(String::isNotBlank),
            artworkUrl = com.wenking.samoyedmusic.data.remote.kugou.normalizeKugouImageUrl(dto.albumInfo.artistAlbumText("cover")),
            durationMs = durationMs,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = fallbackArtistRef.singleOrNull(),
            providerAlbumAudioId = nativeSongId,
            providerAudioId = dto.audioId.opaqueId(),
            providerAlbumId = dto.albumId.opaqueId(),
        )
        return SongMapping.Mapped(KugouArtistSongEvidence(song, albumCanonicalId, fallbackArtistRef))
    }

    private inline fun <reified T> parseJson(body: String): T? = try {
        gson.fromJson(body, T::class.java)
    } catch (_: JsonParseException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private sealed interface SongMapping {
        data object Identityless : SongMapping
        data object Invalid : SongMapping
        data class Mapped(val value: KugouArtistSongEvidence) : SongMapping
    }
}

internal class KugouArtistAlbumsResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String, pageSize: Int): RemoteDataResult<KugouArtistAlbumPageEvidence> {
        val envelope = parseJson<KugouArtistAlbumsEnvelopeDto>(body) ?: return invalid()
        providerFailure(envelope.errorCode, envelope.errmsg)?.let { return it }
        if (envelope.status != 1) return invalid()
        val total = envelope.total?.takeIf { it >= 0 } ?: return invalid()
        val rows = envelope.data ?: return invalid()
        if (rows.size > pageSize || rows.size > total) return invalid()
        val rawPageFingerprint = rawMembershipFingerprint(
            gson,
            rows.map(::albumRawMembershipKey),
        )
        val albums = ArrayList<ArtistAlbumSummary>(rows.size)
        for (row in rows) {
            val nativeId = row.albumId.opaqueId() ?: continue
            val title = row.albumName?.takeIf(String::isNotBlank) ?: return invalid()
            val artistRefs = row.authors.orEmpty().mapNotNull { author ->
                val authorId = author.authorId.opaqueId() ?: return@mapNotNull null
                val authorName = author.authorName?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                ArtistRef(
                    RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, authorId).canonicalId(),
                    authorName,
                )
            }
            albums += ArtistAlbumSummary(
                id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, nativeId).canonicalId(),
                title = title,
                year = row.publishDate?.takeIf(String::isNotBlank),
                artistName = row.authorName?.takeIf(String::isNotBlank),
                artworkUrl = normalizeKugouArtistArtwork(row.sizableCover),
                artistRefs = artistRefs,
                description = row.intro?.takeIf(String::isNotBlank),
            )
        }
        return RemoteDataResult.Success(
            KugouArtistAlbumPageEvidence(
                totalCount = total,
                rawRowCount = rows.size,
                rawPageFingerprint = rawPageFingerprint,
                albums = albums,
            ),
        )
    }

    private inline fun <reified T> parseJson(body: String): T? = try {
        gson.fromJson(body, T::class.java)
    } catch (_: JsonParseException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

internal fun normalizeKugouArtistArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty)?.replace("{size}", "400") ?: return null
    val url = source.toHttpUrlOrNull() ?: return null
    if (url.host.lowercase() !in setOf("singerimg.kugou.com", "imge.kugou.com")) return null
    return when {
        url.isHttps -> url.toString()
        url.scheme == "http" -> url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}

private fun songRawMembershipKey(dto: KugouArtistSongDto): String =
    dto.albumAudioId.opaqueId()?.let { "SONG:ALBUM_AUDIO:$it" }
        ?: dto.audioId.opaqueId()?.let { "SONG:AUDIO:$it" }
        ?: dto.audioInfo?.hash
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { "SONG:HASH:$it" }
        ?: "SONG:UNKNOWN"

private fun albumRawMembershipKey(dto: KugouArtistAlbumDto): String =
    dto.albumId.opaqueId()?.let { "ALBUM:$it" } ?: "ALBUM:UNKNOWN"

private fun rawMembershipFingerprint(gson: Gson, orderedMembershipKeys: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(gson.toJson(orderedMembershipKeys).toByteArray(StandardCharsets.UTF_8))
    val hex = CharArray(digest.size * 2)
    val alphabet = "0123456789abcdef"
    digest.forEachIndexed { index, byte ->
        val value = byte.toInt() and 0xff
        hex[index * 2] = alphabet[value ushr 4]
        hex[index * 2 + 1] = alphabet[value and 0x0f]
    }
    return String(hex)
}

private fun JsonElement?.opaqueId(): String? {
    if (this == null || isJsonNull || !isJsonPrimitive) return null
    val primitive = asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    return primitive.asString.trim().takeIf(String::isNotEmpty)
}

private fun providerFailure(code: Int?, message: String?): RemoteDataResult.Failure? {
    val resolvedCode = code ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    return if (resolvedCode == 0) null else RemoteDataResult.Failure(
        RemoteDataError.ProviderFailure(resolvedCode, message?.takeIf(String::isNotBlank)),
    )
}

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
