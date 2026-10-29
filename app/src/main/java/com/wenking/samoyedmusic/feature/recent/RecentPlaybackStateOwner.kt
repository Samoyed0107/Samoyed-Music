package com.wenking.samoyedmusic.feature.recent

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.playback.AudioPlaybackAlbumContext
import com.wenking.samoyedmusic.playback.AudioPlaybackCollectionContext
import com.wenking.samoyedmusic.playback.AudioPlaybackPlaylistContext
import com.wenking.samoyedmusic.playback.PlaybackRecentContext

data class ProductionRecentSongEntry(
    val key: String,
    val song: Song,
    val localAssetKey: MediaStoreAssetKey?,
    val lastPlayedSequence: Long,
    val canonicalSongId: String? = null,
    val remoteBinding: KugouRemoteBinding? = null,
    val recentContext: PlaybackRecentContext? = null,
) {
    val historyEntryId: String get() = key
}

data class ProductionRecentPlaylistEntry(
    val key: String,
    val playlist: PlaylistSummary,
    val title: String,
    val creator: String?,
    val artworkUrl: String?,
    val lastPlayedSequence: Long,
)

data class ProductionRecentAlbumEntry(
    val key: String,
    val routeKind: PlaybackHistoryAlbumRouteKind,
    val title: String,
    val artist: String?,
    val songCount: Int?,
    val artworkUrl: String?,
    val lastPlayedSequence: Long,
)

data class ProductionRecentVideoEntry(
    val key: String,
    val relationSongKey: String,
    val title: String,
    val artistDisplayName: String,
    val artworkUrl: String?,
    val durationMs: Long?,
    val lastPlayedSequence: Long,
)

data class ProductionRecentPlaybackProjection(
    val songs: List<ProductionRecentSongEntry> = emptyList(),
    val playlists: List<ProductionRecentPlaylistEntry> = emptyList(),
    val albums: List<ProductionRecentAlbumEntry> = emptyList(),
    val videos: List<ProductionRecentVideoEntry> = emptyList(),
) {
    val recentSongCount: Int get() = songs.size
}

fun PlaybackHistorySnapshot.toProductionRecentPlaybackProjection(): ProductionRecentPlaybackProjection =
    ProductionRecentPlaybackProjection(
        songs = state.songsByKey.values
            .sortedRecent(PlaybackHistorySong::lastPlayedSequence, PlaybackHistorySong::key)
            .map { entry ->
            val canonicalSongId = if (entry.identityKind == PlaybackHistorySongIdentityKind.REMOTE_CATALOG) {
                entry.canonicalSongId ?: entry.key
            } else {
                null
            }
            ProductionRecentSongEntry(
                key = entry.key,
                song = Song(
                    id = canonicalSongId ?: entry.key,
                    hash = entry.hash,
                    title = entry.title,
                    artist = entry.artist,
                    album = entry.album,
                    artworkUrl = entry.artworkUrl,
                    durationMs = entry.durationMs,
                    quality = entry.quality,
                    playbackAccess = if (entry.identityKind == PlaybackHistorySongIdentityKind.REMOTE_CATALOG) {
                        PlaybackAccess.Unresolved
                    } else {
                        PlaybackAccess.Free
                    },
                    artistRef = entry.artistRefId?.let { id -> ArtistRef(id, requireNotNull(entry.artistRefName)) },
                    providerAlbumAudioId = entry.metadataEvidence?.albumAudioId,
                    providerAudioId = entry.metadataEvidence?.audioId,
                ),
                localAssetKey = if (entry.identityKind == PlaybackHistorySongIdentityKind.LOCAL_MEDIASTORE) {
                    MediaStoreAssetKey(requireNotNull(entry.localVolumeName), requireNotNull(entry.localMediaStoreId))
                } else {
                    null
                },
                lastPlayedSequence = entry.lastPlayedSequence,
                canonicalSongId = canonicalSongId,
                remoteBinding = if (canonicalSongId != null) {
                    entry.remoteAuthority.toPlaybackBindingForRecentReplay(canonicalSongId)
                } else {
                    null
                },
                recentContext = entry.toRecentContext(state),
            )
        },
        playlists = state.playlistsByKey.values
            .sortedRecent(PlaybackHistoryPlaylist::lastPlayedSequence, PlaybackHistoryPlaylist::key)
            .map { entry ->
            ProductionRecentPlaylistEntry(
                key = entry.key,
                playlist = PlaylistSummary(
                    id = entry.key,
                    title = entry.title,
                    songCount = entry.songCount,
                    description = entry.creator,
                    origin = PlaylistOrigin.RecentPlayback,
                    writeOwnership = PlaylistWriteOwnership.ReadOnly,
                ),
                title = entry.title,
                creator = entry.creator,
                artworkUrl = entry.artworkUrl,
                lastPlayedSequence = entry.lastPlayedSequence,
            )
        },
        albums = state.albumsByKey.values
            .sortedRecent(PlaybackHistoryAlbum::lastPlayedSequence, PlaybackHistoryAlbum::key)
            .map { entry ->
            ProductionRecentAlbumEntry(
                key = entry.key,
                routeKind = entry.routeKind,
                title = entry.title,
                artist = entry.artist,
                songCount = entry.songCount,
                artworkUrl = entry.artworkUrl,
                lastPlayedSequence = entry.lastPlayedSequence,
            )
        },
        videos = state.videosByKey.values
            .sortedRecent(PlaybackHistoryVideo::lastPlayedSequence, PlaybackHistoryVideo::key)
            .map { entry ->
            ProductionRecentVideoEntry(
                key = entry.key,
                relationSongKey = entry.relationSongKey,
                title = entry.title,
                artistDisplayName = entry.artistDisplayName,
                artworkUrl = entry.artworkUrl,
                durationMs = entry.durationMs,
                lastPlayedSequence = entry.lastPlayedSequence,
            )
        },
    )

private fun PlaybackHistorySong.toRecentContext(
    state: PlaybackHistoryPersistentState,
): PlaybackRecentContext? {
    val playlist = playlistHistoryKey?.let(state.playlistsByKey::get)?.let { row ->
        val ref = RemoteCatalogRef.parseCanonicalId(row.key)
            ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Playlist }
            ?: return null
        AudioPlaybackPlaylistContext(
            playlistRef = ref,
            title = row.title,
            creator = row.creator,
            songCount = row.songCount,
            artworkUrl = row.artworkUrl,
        )
    }
    val album = albumHistoryKey?.let(state.albumsByKey::get)?.let { row ->
        val ref = RemoteCatalogRef.parseCanonicalId(row.key)
            ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Album }
            ?: return null
        AudioPlaybackAlbumContext(
            albumRef = ref,
            title = row.title,
            artist = row.artist,
            songCount = row.songCount,
            artworkUrl = row.artworkUrl,
        )
    }
    if (playlist == null && album == null) return null
    return PlaybackRecentContext(
        collection = AudioPlaybackCollectionContext(playlist = playlist, album = album),
    )
}

private fun <T> Collection<T>.sortedRecent(
    sequence: (T) -> Long,
    key: (T) -> String,
): List<T> = sortedWith(compareByDescending(sequence).thenBy(key))

private fun PlaybackHistoryRemoteAuthority?.toPlaybackBindingForRecentReplay(
    canonicalSongId: String,
): KugouRemoteBinding? {
    this ?: return null
    toRemoteBindingOrNull()?.let { return it }
    if (provenance != KugouBackendProvenance.UnknownLegacy) return null
    val ref = RemoteCatalogRef.parseCanonicalId(canonicalSongId)
        ?.takeIf {
            it.provider == RemoteCatalogProvider.Kugou &&
                it.entityKind == RemoteCatalogEntityKind.Song
        }
        ?: return null
    return KugouRemoteBinding(
        provenance = KugouBackendProvenance.UnknownLegacy,
        nativeIdentity = KugouNativeIdentity(
            KugouNativeIdentityRole.MIX_SONG_ID,
            ref.nativeId,
        ),
    )
}

@Stable
class RecentPlaybackStateOwner(
    private val repository: PlaybackHistoryRepository,
) : AutoCloseable {
    var snapshot: PlaybackHistorySnapshot by mutableStateOf(repository.snapshot())
        private set

    private val subscription = repository.observe { updated -> snapshot = updated }

    val projection: ProductionRecentPlaybackProjection
        get() = snapshot.toProductionRecentPlaybackProjection()

    val recentSongCount: Int
        get() = projection.recentSongCount

    fun removeSongs(keys: Collection<String>): PlaybackHistoryWriteResult = repository.removeSongs(keys)

    override fun close() {
        subscription.close()
    }
}
