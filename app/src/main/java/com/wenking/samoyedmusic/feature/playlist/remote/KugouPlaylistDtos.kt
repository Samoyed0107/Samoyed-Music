package com.wenking.samoyedmusic.feature.playlist.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class KugouPlaylistDetailEvidence(
    val nativeId: String,
    val title: String,
    val description: String?,
    val artworkUrl: String?,
    val detailCount: Int,
    val creatorName: String?,
    val creatorId: String?,
    val creatorArtworkUrl: String?,
    val tags: List<String>,
)

internal data class KugouPlaylistTrackPage(
    val beginIndex: Int,
    val pageSize: Int,
    val totalCount: Int,
    val rawRowCount: Int,
    val songs: List<Song>,
    val rawPageFingerprint: String,
)

private data class KugouPlaylistDetailEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: List<KugouPlaylistDetailDto>?,
)

private data class KugouPlaylistDetailDto(
    @SerializedName("global_collection_id") val globalCollectionId: String?,
    val name: String?,
    val intro: String?,
    val pic: String?,
    val count: Int?,
    @SerializedName("list_create_userid") val creatorUserId: String?,
    @SerializedName("list_create_username") val creatorUsername: String?,
    @SerializedName("create_user_pic") val creatorPicture: String?,
    val tags: JsonElement?,
    @SerializedName("musiclib_tags") val musiclibTags: JsonElement?,
)

private data class KugouPlaylistTracksEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: KugouPlaylistTracksDataDto?,
)

private data class KugouPlaylistTracksDataDto(
    @SerializedName("begin_idx") val beginIndex: Int?,
    val pagesize: Int?,
    val count: Int?,
    val songs: List<KugouPlaylistTrackDto>?,
    val info: List<KugouPlaylistTrackDto>?,
)

private data class KugouPlaylistTrackDto(
    val mixsongid: String?,
    val hash: String?,
    val name: String?,
    val singerinfo: List<KugouPlaylistSingerDto>?,
    val albuminfo: KugouPlaylistAlbumDto?,
    @SerializedName("album_id") val albumId: String?,
    val timelen: Long?,
    val cover: String?,
    @SerializedName("trans_param") val transParam: KugouPlaylistTransParamDto?,
    val shield: Int?,
    val fileid: String?,
    @SerializedName("audio_id") val audioId: String?,
    @SerializedName("album_audio_id") val albumAudioId: String?,
)

private data class KugouPlaylistSingerDto(
    val id: String?,
    val singerid: String?,
    val name: String?,
    val singername: String?,
)

private data class KugouPlaylistAlbumDto(
    val id: String?,
    @SerializedName("album_id") val albumId: String?,
    val name: String?,
    @SerializedName("album_name") val albumName: String?,
)

private data class KugouPlaylistTransParamDto(
    @SerializedName("union_cover") val unionCover: String?,
)

internal class KugouPlaylistDetailResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String, expectedNativeId: String): RemoteDataResult<KugouPlaylistDetailEvidence> {
        val envelope = parseJson<KugouPlaylistDetailEnvelopeDto>(body)
            ?: return invalid()
        providerFailure(envelope.errorCode, envelope.errorMessage)?.let { return it }
        if (envelope.status != 1) return invalid()
        val detail = envelope.data?.singleOrNull() ?: return invalid()
        val nativeId = detail.globalCollectionId?.takeIf(String::isNotBlank) ?: return invalid()
        if (nativeId != expectedNativeId) return invalid()
        val title = detail.name?.takeIf(String::isNotBlank) ?: return invalid()
        val count = detail.count?.takeIf { it >= 0 } ?: return invalid()
        val tags = (extractTags(detail.tags) + extractTags(detail.musiclibTags)).distinct()
        return RemoteDataResult.Success(
            KugouPlaylistDetailEvidence(
                nativeId = nativeId,
                title = title,
                description = detail.intro?.takeIf(String::isNotBlank),
                artworkUrl = normalizeKugouPlaylistArtwork(detail.pic),
                detailCount = count,
                creatorName = detail.creatorUsername?.takeIf(String::isNotBlank),
                creatorId = detail.creatorUserId?.takeIf(String::isNotBlank),
                creatorArtworkUrl = normalizeKugouPlaylistArtwork(detail.creatorPicture),
                tags = tags,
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

internal class KugouPlaylistTracksResponseParser(
    private val gson: Gson = Gson(),
    private val liteAnonymous: Boolean = false,
) {
    fun parse(body: String): RemoteDataResult<KugouPlaylistTrackPage> = parse(body) { _, _, _, _, _ -> }

    internal fun parse(body: String, unsafeDiagnostic: (LiteMembershipDiagnosticSink.Stage, Int?, Int?, Int?, Int?) -> Unit): RemoteDataResult<KugouPlaylistTrackPage> {
        fun emit(stage: LiteMembershipDiagnosticSink.Stage, code: Int? = null, raw: Int? = null,
                 mapped: Int? = null, status: Int? = null) {
            runCatching { unsafeDiagnostic(stage, code, raw, mapped, status) }
        }
        fun reject(stage: LiteMembershipDiagnosticSink.Stage): RemoteDataResult<KugouPlaylistTrackPage> {
            emit(stage)
            return invalid()
        }
        // Diagnostic evidence is independent of DTO coercion and nested page decoding.
        // Never use this projection to decide the business parser result.
        val diagnosticNumbers = try {
            require(body.length <= 1_048_576)
            val root = JsonParser.parseString(body).asJsonObject
            fun integer(name: String): Int? {
                val value = root.get(name) ?: return null
                if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
                val token = value.asString
                if (!token.matches(Regex("-?(0|[1-9][0-9]*)"))) return null
                return token.toIntOrNull()?.takeIf { it >= 0 }
            }
            integer("error_code") to integer("status")
        } catch (_: RuntimeException) { null to null }
        emit(LiteMembershipDiagnosticSink.Stage.PROVIDER_ENVELOPE,
            code = diagnosticNumbers.first, status = diagnosticNumbers.second)
        val envelope = try {
            gson.fromJson(body, KugouPlaylistTracksEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            null
        } catch (_: RuntimeException) {
            null
        } ?: return reject(LiteMembershipDiagnosticSink.Stage.ENVELOPE_SCHEMA)
        providerFailure(envelope.errorCode, envelope.errorMessage)?.let {
            emit(if (it.error is RemoteDataError.ProviderFailure) LiteMembershipDiagnosticSink.Stage.PROVIDER_FAILURE
                 else LiteMembershipDiagnosticSink.Stage.ENVELOPE_SCHEMA,
                 diagnosticNumbers.first)
            return it
        }
        if (envelope.status != 1) return reject(LiteMembershipDiagnosticSink.Stage.ENVELOPE_SCHEMA)
        val data = envelope.data ?: return reject(LiteMembershipDiagnosticSink.Stage.ENVELOPE_SCHEMA)
        val beginIndex = data.beginIndex?.takeIf { it >= 0 } ?: return reject(LiteMembershipDiagnosticSink.Stage.INVALID_PAGE_FIELDS)
        val pageSize = data.pagesize?.takeIf { it > 0 } ?: return reject(LiteMembershipDiagnosticSink.Stage.INVALID_PAGE_FIELDS)
        val totalCount = data.count?.takeIf { it >= 0 } ?: return reject(LiteMembershipDiagnosticSink.Stage.INVALID_PAGE_FIELDS)
        // R13 observed data.songs; original BillsDetailProtocol also has data.info.
        // Do not change Standard response admission with a Lite-specific fallback.
        val rows = data.songs ?: (if (liteAnonymous) data.info else null)
            ?: return reject(LiteMembershipDiagnosticSink.Stage.ENVELOPE_SCHEMA)
        if (rows.size > pageSize || beginIndex > totalCount) return reject(LiteMembershipDiagnosticSink.Stage.INVALID_PAGE_FIELDS)

        val songs = ArrayList<Song>(rows.size)
        for (row in rows) {
            val mapped = try { mapSong(row) } catch (error: NullPointerException) {
                emit(LiteMembershipDiagnosticSink.Stage.ROW_SCHEMA_EXCEPTION)
                throw error
            }
            when (mapped) {
                TrackMapping.Identityless -> Unit
                TrackMapping.Invalid -> return reject(LiteMembershipDiagnosticSink.Stage.ROW_MAPPING_REJECTION)
                is TrackMapping.Mapped -> songs += mapped.song
            }
        }
        if (songs.size != rows.size) emit(LiteMembershipDiagnosticSink.Stage.IDENTITYLESS_ROWS,
            raw = rows.size, mapped = songs.size)
        return RemoteDataResult.Success(
            KugouPlaylistTrackPage(
                beginIndex = beginIndex,
                pageSize = pageSize,
                totalCount = totalCount,
                rawRowCount = rows.size,
                songs = songs,
                rawPageFingerprint = rows.joinToString(separator = "\u001f") { row ->
                    listOf(row.mixsongid, row.fileid, row.hash, row.name, row.shield?.toString())
                        .joinToString(separator = "\u001e") { it.orEmpty() }
                },
            ),
        )
    }

    private fun mapSong(dto: KugouPlaylistTrackDto): TrackMapping {
        val mixSongId = dto.mixsongid?.takeIf(String::isNotBlank) ?: return TrackMapping.Identityless
        val rawTitle = dto.name?.takeIf(String::isNotBlank) ?: return TrackMapping.Invalid
        val durationMs = dto.timelen?.let { if (it < 0L) return TrackMapping.Invalid else it }
        val singers = dto.singerinfo.orEmpty()
        val artist = singers.mapNotNull { singer ->
            singer.name?.takeIf(String::isNotBlank) ?: singer.singername?.takeIf(String::isNotBlank)
        }.joinToString(separator = "、")
        val title = normalizeKugouPlaylistTrackTitle(rawTitle, artist)
        val singleSinger = singers.singleOrNull()
        val artistRef = singleSinger?.let { singer ->
            val nativeId = (singer.id ?: singer.singerid)?.takeIf(String::isNotBlank) ?: return@let null
            val name = (singer.name ?: singer.singername)?.takeIf(String::isNotBlank) ?: return@let null
            ArtistRef(
                id = RemoteCatalogRef(
                    provider = RemoteCatalogProvider.Kugou,
                    entityKind = RemoteCatalogEntityKind.Artist,
                    nativeId = nativeId,
                ).canonicalId(),
                name = name,
            )
        }
        val album = dto.albuminfo?.let { info ->
            info.name?.takeIf(String::isNotBlank) ?: info.albumName?.takeIf(String::isNotBlank)
        }
        val songRef = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = mixSongId,
        )
        return TrackMapping.Mapped(
            Song(
                id = songRef.canonicalId(),
                hash = dto.hash?.takeIf(String::isNotBlank),
                title = title,
                artist = artist,
                album = album,
                artworkUrl = normalizeKugouPlaylistArtwork(
                    dto.cover?.takeIf(String::isNotBlank)
                        ?: dto.transParam?.unionCover?.takeIf(String::isNotBlank),
                ),
                durationMs = durationMs,
                quality = if (liteAnonymous) AudioQuality.Unknown else AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Unresolved,
                artistRef = artistRef,
                providerAlbumId = (dto.albumId ?: dto.albuminfo?.albumId ?: dto.albuminfo?.id)
                    ?.trim()?.takeIf(String::isNotEmpty),
                providerAudioId = dto.audioId?.trim()?.takeIf(String::isNotEmpty),
                // MV relation authority must come from an explicit Provider AlbumAudioID.
                // Never substitute MixSong/native identity for this field.
                providerAlbumAudioId = dto.albumAudioId
                    ?.trim()
                    ?.takeIf { it.matches(Regex("[1-9][0-9]*")) },
            ),
        )
    }

    private sealed interface TrackMapping {
        data object Identityless : TrackMapping
        data object Invalid : TrackMapping
        data class Mapped(val song: Song) : TrackMapping
    }
}

private fun normalizeKugouPlaylistTrackTitle(rawTitle: String, artist: String): String {
    if (artist.isBlank()) return rawTitle
    val prefix = "$artist - "
    if (!rawTitle.startsWith(prefix)) return rawTitle
    return rawTitle.removePrefix(prefix).trim().takeIf(String::isNotBlank) ?: rawTitle
}

internal fun normalizeKugouPlaylistArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val sized = source.replace("{size}", "400")
    val url = sized.toHttpUrlOrNull() ?: return null
    return when {
        url.isHttps -> url.toString()
        url.host.equals("imge.kugou.com", ignoreCase = true) ->
            url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}

private fun extractTags(element: JsonElement?): List<String> {
    if (element == null || element.isJsonNull) return emptyList()
    if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
        return listOfNotNull(element.asString.takeIf(String::isNotBlank))
    }
    if (!element.isJsonArray) return emptyList()
    return element.asJsonArray.mapNotNull { entry ->
        when {
            entry.isJsonPrimitive && entry.asJsonPrimitive.isString -> entry.asString.takeIf(String::isNotBlank)
            entry.isJsonObject -> entry.asJsonObject.get("name")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
                ?.takeIf(String::isNotBlank)
            else -> null
        }
    }
}

private fun providerFailure(code: Int?, message: String?): RemoteDataResult.Failure? {
    val resolvedCode = code ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    return if (resolvedCode == 0) {
        null
    } else {
        RemoteDataResult.Failure(
            RemoteDataError.ProviderFailure(resolvedCode, message?.takeIf(String::isNotBlank)),
        )
    }
}

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
