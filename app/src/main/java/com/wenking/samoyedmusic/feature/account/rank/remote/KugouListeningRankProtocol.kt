package com.wenking.samoyedmusic.feature.account.rank.remote

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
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
        fun request(period: ListeningRankPeriod): AuthenticatedRequest = AuthenticatedRequest(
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
        val total = data.long(totalField)
        if (data.has(totalField) && (total == null || total < 0)) return invalid()
        val entries = ArrayList<ListeningRankEntry>(rows.size())
        for (index in 0 until rows.size()) {
            val row = rows[index].takeIf { it.isJsonObject }?.asJsonObject ?: return invalid()
            if (index == 0) PlaybackVipRankDiagnostics.emit(rankRowStructuralFingerprint(row))
            val song = song(row) ?: return invalid()
            entries += ListeningRankEntry(index + 1, song)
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

    private fun song(row: JsonObject): Song? {
        val info = if (row.has("info")) row.get("info").takeIf { it.isJsonObject }?.asJsonObject ?: return null else row
        val nativeId = canonicalNativeId(row, info) ?: return null
        val artist = info.firstText("SingerName", "singername", "singer", "artist").orEmpty()
        val rawTitle = info.firstText("SongName", "OriSongName", "songname", "name", "FileName", "filename") ?: return null
        val title = rawTitle.removePrefix("$artist - ").trim().takeIf(String::isNotEmpty) ?: return null
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        val album = info.firstText("AlbumName", "album_name", "albumname")
        return Song(
            id = songRef.canonicalId(),
            hash = info.firstText("Hash", "hash"),
            title = title,
            artist = artist,
            album = album,
            artworkUrl = null,
            durationMs = null,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved,
            providerAlbumAudioId = nativeId,
        )
    }

    private fun canonicalNativeId(row: JsonObject, info: JsonObject): String? {
        val aliases = listOf("mixsongid", "mix_song_id", "mxid", "MixSongID", "album_audio_id")
        var agreedId: Long? = null
        for (source in if (info === row) listOf(row) else listOf(row, info)) {
            for (alias in aliases) {
                if (!source.has(alias)) continue
                val candidate = source.long(alias)?.takeIf { it > 0 } ?: return null
                if (agreedId != null && agreedId != candidate) return null
                agreedId = candidate
            }
        }
        return agreedId?.toString()
    }

    private fun JsonObject.firstText(vararg keys: String): String? = keys.firstNotNullOfOrNull { text(it) }
    private fun JsonObject.text(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber) }
        ?.asString?.trim()?.takeIf(String::isNotEmpty)
    private fun JsonObject.long(key: String): Long? = text(key)?.toLongOrNull()
    private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
}
