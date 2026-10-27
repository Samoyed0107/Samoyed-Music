package com.wenking.samoyedmusic.feature.account.rank

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

/** Provider boards; independent of the synthetic Stage-1 screen model. */
enum class ListeningRankPeriod(val listType: Int) {
    RecentWeek(0),
    Cumulative(1),
}

/** The provider array position supplies the ordinal. No per-song play count is known. */
data class ListeningRankEntry(
    val ordinal: Int,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val hash: String?,
    val quality: AudioQuality,
    val artworkUrl: String?,
    val providerAlbumAudioId: String?,
    val providerAudioId: String?,
    val providerAlbumId: String?,
    val canonicalSong: Song?,
    val backend: KugouBackend = KugouBackend.STANDARD,
) {
    constructor(ordinal: Int, song: Song) : this(
        ordinal = ordinal,
        title = song.title,
        artist = song.artist,
        album = song.album,
        durationMs = song.durationMs,
        hash = song.hash,
        quality = song.quality,
        artworkUrl = song.artworkUrl,
        providerAlbumAudioId = song.providerAlbumAudioId,
        providerAudioId = song.providerAudioId,
        providerAlbumId = song.providerAlbumId,
        canonicalSong = song,
        backend = KugouBackend.STANDARD,
    )

    init {
        require(ordinal > 0)
        require(title.isNotBlank())
        require(canonicalSong != null || !providerAlbumAudioId.isNullOrBlank()) {
            "Listening Rank entry requires canonical MixSongID identity or provider AlbumAudioID identity."
        }
    }

    /** Compatibility projection. Provider-native AlbumAudioID-only rows truthfully expose no Song. */
    val song: Song? get() = canonicalSong

    val canonicalMixSongId: String?
        get() = canonicalSong
            ?.let { RemoteCatalogRef.parseCanonicalId(it.id) }
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
            ?.nativeId
}

data class ListeningRankSnapshot(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val period: ListeningRankPeriod,
    val entries: List<ListeningRankEntry>,
    val accountPlayTotal: Long?,
    val dataDate: String?,
)

sealed interface ListeningRankLoadResult {
    data class Success(val snapshot: ListeningRankSnapshot) : ListeningRankLoadResult
    data class Failure(val error: RemoteDataError) : ListeningRankLoadResult
    /** Auth's generation-guarded executor rejected the request; never publish this as a feature error. */
    data object Stale : ListeningRankLoadResult
}
