package com.wenking.samoyedmusic.feature.account.rank.remote

import com.wenking.samoyedmusic.data.remote.kugou.normalizeKugouImageUrl
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.diagnostics.RankPlaybackDiagnosticRegistry
import com.wenking.samoyedmusic.diagnostics.rankRowStructuralFingerprint
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankSnapshot

/** Feature semantics only. The later Auth policy owns all identity, credentials and signing. */
internal class KugouListeningRankProtocol {
    companion object {
        fun request(
            period: ListeningRankPeriod,
            backend: KugouBackend = KugouBackend.STANDARD,
        ): AuthenticatedRequest = AuthenticatedRequest(
            backend = backend,
            purpose = AuthenticatedRequestPurpose("listening-rank-read"),
            endpoint = "https://listenservice.kugou.com/v3/get_list",
            method = "POST",
            query = mapOf("list_type" to period.listType.toString()),
        )
    }

    fun parse(body: String, context: AuthenticatedRequestContext, period: ListeningRankPeriod): RemoteDataResult<ListeningRankSnapshot> {
        return try {
        val root = JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: return invalid()
        val status = root.long("status") ?: return invalid()
        val code = root.long("error_code") ?: root.long("err_code") ?: return invalid()
        if (code != 0L || status != 1L) {
            return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(
                code.takeIf { it != 0L }?.toInt(), root.text("error") ?: root.text("errmsg") ?: root.text("error_msg"),
            ))
        }
        val data = if (root.has("data")) {
            root.get("data").takeIf { it.isJsonObject }?.asJsonObject ?: return invalid()
        } else root
        val rows = data.get("lists")?.takeIf { it.isJsonArray }?.asJsonArray ?: return invalid()
        if (rows.size() > 120) return invalid()
        val echo = data.long("list_type")
        if (data.has("list_type") && echo != period.listType.toLong()) return invalid()
        val totalField = if (period == ListeningRankPeriod.RecentWeek) "total_week" else "total_history"
        val periodTotal = data.long(totalField)
        if (data.has(totalField) && (periodTotal == null || periodTotal < 0)) return invalid()
        val liteTotal = data.long("listen_total")
        if (data.has("listen_total") && (liteTotal == null || liteTotal < 0)) return invalid()
        val total = periodTotal ?: liteTotal
        val entries = ArrayList<ListeningRankEntry>(rows.size())
        for (index in 0 until rows.size()) {
            val row = rows[index].takeIf { it.isJsonObject }?.asJsonObject ?: return invalid()
            if (index == 0) PlaybackVipRankDiagnostics.emit(rankRowStructuralFingerprint(row))
            val entry = entry(row, index + 1, context.sessionNamespace.backend) ?: return invalid()
            entries += entry
        }
        RemoteDataResult.Success(ListeningRankSnapshot(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            period = period,
            entries = entries,
            accountPlayTotal = total,
            dataDate = data.text("data_date"),
        ))
        } catch (_: RuntimeException) {
            invalid()
        }
    }

    private fun entry(row: JsonObject, ordinal: Int, backend: KugouBackend): ListeningRankEntry? {
        val info = if (row.has("info")) row.get("info").takeIf { it.isJsonObject }?.asJsonObject ?: return null else row
        val identity = identityEvidence(row, info) ?: return null
        val albumId = when (val parsed = agreedPositiveId(row, info, listOf("AlbumID", "album_id"))) {
            ParsedProviderId.Invalid -> return null
            is ParsedProviderId.Valid -> parsed.value
        }
        val artist = firstTextAcross(row, info, "SingerName", "singername", "singer", "artist").orEmpty()
        val rawTitle = firstTextAcross(row, info, "SongName", "OriSongName", "songname", "name", "FileName", "filename") ?: return null
        val title = rawTitle.removePrefix("$artist - ").trim().takeIf(String::isNotEmpty) ?: return null
        val album = firstTextAcross(row, info, "AlbumName", "album_name", "albumname")
        val hash = firstTextAcross(row, info, "FileHash", "Hash", "hash")
            ?: firstTextAcross(row, info, "hash_128")
        if (identity.mixSongId == null && hash.isNullOrBlank()) return null
        val durationMs = durationMsAcross(row, info)
        val artworkUrl = sequenceOf("Image", "image", "img", "album_sizable_cover", "sizable_cover")
            .flatMap { field -> sequenceOf(row.firstText(field), info.firstText(field)) }
            .mapNotNull(::normalizeKugouImageUrl)
            .firstOrNull()
        val quality = AudioQuality.Unknown
        val canonicalSong = identity.mixSongId?.let { mixSongId ->
            val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, mixSongId)
            Song(
                id = songRef.canonicalId(),
                hash = hash,
                title = title,
                artist = artist,
                album = album,
                artworkUrl = artworkUrl,
                durationMs = durationMs,
                quality = quality,
                playbackAccess = PlaybackAccess.Unresolved,
                providerAlbumAudioId = identity.albumAudioId,
                providerAudioId = identity.audioId,
                providerAlbumId = albumId,
            )
        }
        return ListeningRankEntry(
            ordinal = ordinal,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            hash = hash,
            quality = quality,
            artworkUrl = artworkUrl,
            providerAlbumAudioId = identity.albumAudioId,
            providerAudioId = identity.audioId,
            providerAlbumId = albumId,
            canonicalSong = canonicalSong,
            backend = backend,
        )
    }

    private fun identityEvidence(row: JsonObject, info: JsonObject): RankIdentityEvidence? {
        val mixSongId = when (val parsed = agreedPositiveId(row, info, listOf("mixsongid", "mix_song_id", "mxid", "MixSongID"))) {
            ParsedProviderId.Invalid -> return null
            is ParsedProviderId.Valid -> parsed.value
        }
        val albumAudioId = when (val parsed = agreedPositiveId(row, info, listOf("album_audio_id"))) {
            ParsedProviderId.Invalid -> return null
            is ParsedProviderId.Valid -> parsed.value
        }
        val audioId = when (val parsed = agreedPositiveId(row, info, listOf("audio_id"))) {
            ParsedProviderId.Invalid -> return null
            is ParsedProviderId.Valid -> parsed.value
        }
        if (mixSongId == null && albumAudioId == null) return null
        return RankIdentityEvidence(mixSongId, albumAudioId, audioId)
    }

    private fun agreedPositiveId(row: JsonObject, info: JsonObject, aliases: List<String>): ParsedProviderId {
        var agreedId: Long? = null
        for (source in if (info === row) listOf(row) else listOf(row, info)) {
            for (alias in aliases) {
                if (!source.has(alias)) continue
                val candidate = source.long(alias)?.takeIf { it > 0 } ?: return ParsedProviderId.Invalid
                if (agreedId != null && agreedId != candidate) return ParsedProviderId.Invalid
                agreedId = candidate
            }
        }
        return ParsedProviderId.Valid(agreedId?.toString())
    }

    private fun firstTextAcross(row: JsonObject, info: JsonObject, vararg keys: String): String? {
        for (source in if (info === row) listOf(row) else listOf(row, info)) {
            source.firstText(*keys)?.let { return it }
        }
        return null
    }

    private fun durationMsAcross(row: JsonObject, info: JsonObject): Long? {
        for (source in if (info === row) listOf(row) else listOf(row, info)) {
            for (key in listOf("Duration", "duration", "timelen", "timelength")) {
                if (!source.has(key)) continue
                val value = source.long(key)?.takeIf { it >= 0L } ?: return null
                return when {
                    value <= 86_400L -> value * 1_000L
                    value >= 100_000L -> value
                    else -> null
                }
            }
        }
        return null
    }

    private data class RankIdentityEvidence(
        val mixSongId: String?,
        val albumAudioId: String?,
        val audioId: String?,
    )

    private sealed interface ParsedProviderId {
        data object Invalid : ParsedProviderId
        data class Valid(val value: String?) : ParsedProviderId
    }

    private fun JsonObject.firstText(vararg keys: String): String? = keys.firstNotNullOfOrNull { text(it) }
    private fun JsonObject.text(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber) }
        ?.asString?.trim()?.takeIf(String::isNotEmpty)
    private fun JsonObject.long(key: String): Long? = text(key)?.toLongOrNull()
    private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
}
