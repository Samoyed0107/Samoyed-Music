package com.wenking.samoyedmusic.feature.entitydetail.remote

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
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
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

internal data class KugouAlbumDetailEvidence(
    val nativeId: String,
    val title: String,
    val publishDate: String?,
    val artistDisplay: String,
    val artistRefs: List<ArtistRef>,
    val artworkUrl: String?,
    val introduction: String?,
    val language: String?,
)

internal data class KugouAlbumSongPageEvidence(
    val totalCount: Int,
    val rawRowCount: Int,
    val rawPageFingerprint: String,
    val songs: List<KugouAlbumSongEvidence>,
)

internal data class KugouAlbumSongEvidence(
    val song: Song,
    val artistRefs: List<ArtistRef>,
)

private data class KugouAlbumDetailDto(
    @SerializedName("album_id") val albumId: JsonElement?,
    @SerializedName("album_name") val albumName: String?,
    @SerializedName("publish_date") val publishDate: String?,
    @SerializedName("sizable_cover") val sizableCover: String?,
    val intro: String?,
    val language: String?,
    @SerializedName("author_name") val authorName: String?,
    val authors: List<KugouAlbumAuthorDto>?,
)

private data class KugouAlbumAuthorDto(
    @SerializedName("author_id") val authorId: JsonElement?,
    @SerializedName("author_name") val authorName: String?,
)

private data class KugouAlbumSongDto(
    val base: KugouAlbumSongBaseDto?,
    @SerializedName("audio_id") val audioId: JsonElement?,
    @SerializedName("audio_info") val audioInfo: KugouAlbumAudioInfoDto?,
    val authors: List<KugouAlbumAuthorDto>?,
    @SerializedName("album_info") val albumInfo: KugouAlbumInfoDto?,
)

private data class KugouAlbumSongBaseDto(
    @SerializedName("album_audio_id") val albumAudioId: JsonElement?,
    @SerializedName("audio_name") val audioName: String?,
    @SerializedName("author_name") val authorName: String?,
)

private data class KugouAlbumAudioInfoDto(
    val hash: String?,
    val duration: Long?,
)

private data class KugouAlbumInfoDto(
    @SerializedName("album_name") val albumName: String?,
    @SerializedName("sizable_cover") val sizableCover: String?,
)

internal class KugouAlbumDetailResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String, expectedNativeId: String): RemoteDataResult<KugouAlbumDetailEvidence?> {
        val root = parseRoot(body) ?: return invalid()
        providerFailure(root)?.let { return it }
        if (root.statusValue() != 1) return invalid()
        val rows = root.detailRows() ?: return invalid()
        if (rows.size() == 0) return RemoteDataResult.Success(null)
        if (rows.size() != 1) return invalid()
        val dto = try {
            gson.fromJson(rows[0], KugouAlbumDetailDto::class.java)
        } catch (_: RuntimeException) {
            null
        } ?: return invalid()
        val nativeId = dto.albumId.opaqueId() ?: return invalid()
        if (nativeId != expectedNativeId) return invalid()
        val title = dto.albumName?.trim()?.takeIf(String::isNotEmpty) ?: return invalid()
        val artistRefs = dto.authors.toArtistRefs()
        val artistDisplay = dto.authorName?.trim()?.takeIf(String::isNotEmpty)
            ?: artistRefs.joinToString(separator = "、", transform = ArtistRef::name)
        return RemoteDataResult.Success(
            KugouAlbumDetailEvidence(
                nativeId = nativeId,
                title = title,
                publishDate = dto.publishDate?.trim()?.takeIf(String::isNotEmpty),
                artistDisplay = artistDisplay,
                artistRefs = artistRefs,
                artworkUrl = normalizeKugouArtistArtwork(dto.sizableCover),
                introduction = dto.intro?.trim()?.takeIf(String::isNotEmpty),
                language = dto.language?.trim()?.takeIf(String::isNotEmpty),
            ),
        )
    }
}

internal class KugouAlbumSongsResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String, pageSize: Int): RemoteDataResult<KugouAlbumSongPageEvidence> {
        val root = parseRoot(body) ?: return invalid()
        providerFailure(root)?.let { return it }
        if (root.statusValue() != 1) return invalid()
        val data = root.getAsJsonObjectOrNull("data") ?: return invalid()
        val total = (data.intValue("total") ?: root.intValue("total"))?.takeIf { it >= 0 } ?: return invalid()
        val rows = data.firstArray("data", "songs", "info") ?: return invalid()
        if (rows.size() > pageSize || rows.size() > total) return invalid()

        val membershipKeys = ArrayList<String>(rows.size())
        val songs = ArrayList<KugouAlbumSongEvidence>(rows.size())
        rows.forEach { element ->
            val dto = try {
                gson.fromJson(element, KugouAlbumSongDto::class.java)
            } catch (_: RuntimeException) {
                null
            } ?: return invalid()
            membershipKeys += dto.base?.albumAudioId.opaqueId()?.let { "SONG:ALBUM_AUDIO:$it" } ?: "SONG:UNKNOWN"
            when (val mapped = mapSong(dto)) {
                AlbumSongMapping.Identityless -> Unit
                AlbumSongMapping.Invalid -> return invalid()
                is AlbumSongMapping.Mapped -> songs += mapped.value
            }
        }
        return RemoteDataResult.Success(
            KugouAlbumSongPageEvidence(
                totalCount = total,
                rawRowCount = rows.size(),
                rawPageFingerprint = stableRawMembershipFingerprint(membershipKeys),
                songs = songs,
            ),
        )
    }

    private fun mapSong(dto: KugouAlbumSongDto): AlbumSongMapping {
        val base = dto.base ?: return AlbumSongMapping.Identityless
        val nativeSongId = base.albumAudioId.opaqueId() ?: return AlbumSongMapping.Identityless
        val title = base.audioName?.trim()?.takeIf(String::isNotEmpty) ?: return AlbumSongMapping.Invalid
        val durationMs = dto.audioInfo?.duration?.let { if (it < 0L) return AlbumSongMapping.Invalid else it }
        val artistRefs = dto.authors.toArtistRefs()
        val artistDisplay = base.authorName?.trim()?.takeIf(String::isNotEmpty)
            ?: artistRefs.joinToString(separator = "、", transform = ArtistRef::name)
        return AlbumSongMapping.Mapped(
            KugouAlbumSongEvidence(
                song = Song(
                    id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeSongId).canonicalId(),
                    hash = dto.audioInfo?.hash?.trim()?.takeIf(String::isNotEmpty),
                    title = title,
                    artist = artistDisplay,
                    album = dto.albumInfo?.albumName?.trim()?.takeIf(String::isNotEmpty),
                    artworkUrl = normalizeKugouArtistArtwork(dto.albumInfo?.sizableCover),
                    durationMs = durationMs,
                    quality = AudioQuality.Standard,
                    playbackAccess = PlaybackAccess.Unresolved,
                    artistRef = artistRefs.singleOrNull(),
                    providerAlbumAudioId = nativeSongId,
                    providerAudioId = dto.audioId.opaqueId(),
                ),
                artistRefs = artistRefs,
            ),
        )
    }

    private sealed interface AlbumSongMapping {
        data object Identityless : AlbumSongMapping
        data object Invalid : AlbumSongMapping
        data class Mapped(val value: KugouAlbumSongEvidence) : AlbumSongMapping
    }
}

private fun List<KugouAlbumAuthorDto>?.toArtistRefs(): List<ArtistRef> = orEmpty().mapNotNull { author ->
    val nativeId = author.authorId.opaqueId() ?: return@mapNotNull null
    val name = author.authorName?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
    ArtistRef(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, nativeId).canonicalId(),
        name = name,
    )
}

private fun parseRoot(body: String): JsonObject? = try {
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
} catch (_: JsonParseException) {
    null
} catch (_: RuntimeException) {
    null
}

private fun JsonObject.detailRows(): JsonArray? {
    val data = get("data") ?: return null
    if (data.isJsonArray) return data.asJsonArray
    if (!data.isJsonObject) return null
    val dataObject = data.asJsonObject
    dataObject.firstArray("data", "albums", "info")?.let { return it }
    if (dataObject.size() == 0) return JsonArray()
    if (dataObject.has("album_id")) return JsonArray().apply { add(dataObject) }
    return null
}

private fun JsonObject.firstArray(vararg names: String): JsonArray? = names.firstNotNullOfOrNull { name ->
    get(name)?.takeIf(JsonElement::isJsonArray)?.asJsonArray
}

private fun JsonObject.getAsJsonObjectOrNull(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.statusValue(): Int? = intValue("status")

private fun JsonObject.intValue(name: String): Int? = try {
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
} catch (_: RuntimeException) {
    null
}

private fun JsonElement?.opaqueId(): String? {
    if (this == null || isJsonNull || !isJsonPrimitive) return null
    val primitive = asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    return primitive.asString.trim().takeIf(String::isNotEmpty)
}

private fun providerFailure(root: JsonObject): RemoteDataResult.Failure? {
    val code = root.intValue("error_code") ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    if (code == 0) return null
    val message = listOf("errmsg", "msg")
        .firstNotNullOfOrNull { key -> root.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf(String::isNotBlank) }
    return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, message))
}

private fun stableRawMembershipFingerprint(orderedMembershipKeys: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(Gson().toJson(orderedMembershipKeys).toByteArray(StandardCharsets.UTF_8))
    val alphabet = "0123456789abcdef"
    val hex = CharArray(digest.size * 2)
    digest.forEachIndexed { index, byte ->
        val value = byte.toInt() and 0xff
        hex[index * 2] = alphabet[value ushr 4]
        hex[index * 2 + 1] = alphabet[value and 0x0f]
    }
    return String(hex)
}

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
