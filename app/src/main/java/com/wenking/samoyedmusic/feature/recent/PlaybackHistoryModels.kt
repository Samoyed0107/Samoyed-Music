package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding

internal const val PLAYBACK_HISTORY_LEGACY_SCHEMA_VERSION = 1
internal const val PLAYBACK_HISTORY_SCHEMA_VERSION = 2
internal const val PLAYBACK_HISTORY_METADATA_EVIDENCE_REVISION = 1

enum class PlaybackHistorySongIdentityKind {
    REMOTE_CATALOG,
    LOCAL_MEDIASTORE,
}

/**
 * Durable Recent authority carrier.
 *
 * V1 did not persist provider-native evidence, so UnknownLegacy must be able to exist without a
 * native identity. Fresh PRE5Q-bound rows carry an exact native identity and round-trip back into
 * [KugouRemoteBinding].
 */
data class PlaybackHistoryRemoteAuthority(
    val provenance: KugouBackendProvenance,
    val nativeIdentity: KugouNativeIdentity? = null,
) {
    fun toRemoteBindingOrNull(): KugouRemoteBinding? =
        nativeIdentity?.let { KugouRemoteBinding(provenance = provenance, nativeIdentity = it) }

    companion object {
        fun from(binding: KugouRemoteBinding): PlaybackHistoryRemoteAuthority =
            PlaybackHistoryRemoteAuthority(
                provenance = binding.provenance,
                nativeIdentity = binding.nativeIdentity,
            )
    }
}

/**
 * Narrow V2 extension seam for later proven remote metadata/native evidence.
 *
 * PRE5H never hydrates these values. The envelope is absent unless a caller already possesses
 * truthful evidence.
 */
data class PlaybackHistoryMetadataEvidenceEnvelope(
    val revision: Int = PLAYBACK_HISTORY_METADATA_EVIDENCE_REVISION,
    val albumAudioId: String? = null,
    val audioId: String? = null,
)

data class PlaybackHistorySong(
    val key: String,
    val identityKind: PlaybackHistorySongIdentityKind,
    val canonicalSongId: String? = null,
    val remoteAuthority: PlaybackHistoryRemoteAuthority? = null,
    val legacyKeyAliases: Set<String> = emptySet(),
    val metadataEvidence: PlaybackHistoryMetadataEvidenceEnvelope? = null,
    val playlistHistoryKey: String? = null,
    val albumHistoryKey: String? = null,
    val localVolumeName: String? = null,
    val localMediaStoreId: Long? = null,
    val hash: String? = null,
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long? = null,
    val quality: AudioQuality,
    val artistRefId: String? = null,
    val artistRefName: String? = null,
    val lastPlayedSequence: Long,
)

data class PlaybackHistoryPlaylist(
    val key: String,
    val title: String,
    val creator: String? = null,
    val songCount: Int? = null,
    val artworkUrl: String? = null,
    val lastPlayedSequence: Long,
)

enum class PlaybackHistoryAlbumRouteKind {
    REMOTE_CATALOG,
    LOCAL_LIBRARY,
    MANAGED_DOWNLOAD,
}

data class PlaybackHistoryAlbum(
    val key: String,
    val routeKind: PlaybackHistoryAlbumRouteKind,
    val title: String,
    val artist: String? = null,
    val songCount: Int? = null,
    val artworkUrl: String? = null,
    val lastPlayedSequence: Long,
)

data class PlaybackHistoryVideo(
    val key: String,
    val relationSongKey: String,
    val title: String,
    val artistDisplayName: String,
    val artworkUrl: String? = null,
    val durationMs: Long? = null,
    val lastPlayedSequence: Long,
)

data class PlaybackHistoryPersistentState(
    val schemaVersion: Int = PLAYBACK_HISTORY_SCHEMA_VERSION,
    val lastAssignedSequence: Long = 0L,
    val songsByKey: Map<String, PlaybackHistorySong> = emptyMap(),
    val playlistsByKey: Map<String, PlaybackHistoryPlaylist> = emptyMap(),
    val albumsByKey: Map<String, PlaybackHistoryAlbum> = emptyMap(),
    val videosByKey: Map<String, PlaybackHistoryVideo> = emptyMap(),
)

sealed interface PlaybackHistoryCollectionRecord {
    data class Playlist(val playlist: PlaybackHistoryPlaylist) : PlaybackHistoryCollectionRecord
    data class Album(val album: PlaybackHistoryAlbum) : PlaybackHistoryCollectionRecord
}

sealed interface PlaybackHistoryAudioCommand {
    data class SongOnly(val song: PlaybackHistorySong) : PlaybackHistoryAudioCommand

    /**
     * [collection] is nullable only so the repository can fail closed when a later runtime adapter
     * attempts a collection admission without proven provenance. Normal callers should always pass
     * an explicit Playlist or Album record here.
     */
    data class SongWithCollection(
        val song: PlaybackHistorySong,
        val collection: PlaybackHistoryCollectionRecord?,
    ) : PlaybackHistoryAudioCommand

    /** One qualified occurrence may carry both explicit Playlist and Album provenance. */
    data class SongWithCollections(
        val song: PlaybackHistorySong,
        val collections: List<PlaybackHistoryCollectionRecord>,
    ) : PlaybackHistoryAudioCommand
}

sealed interface PlaybackHistoryStorageCondition {
    val detail: String?

    data class ReadFailure(override val detail: String? = null) : PlaybackHistoryStorageCondition
    data class WriteFailure(override val detail: String? = null) : PlaybackHistoryStorageCondition
}

data class PlaybackHistorySnapshot(
    val state: PlaybackHistoryPersistentState,
    val storageCondition: PlaybackHistoryStorageCondition? = null,
)

sealed interface PlaybackHistoryWriteResult {
    data class Applied(
        val sequence: Long? = null,
        val removedCount: Int = 0,
    ) : PlaybackHistoryWriteResult

    data class Rejected(val reason: String) : PlaybackHistoryWriteResult
    data class StorageFailure(val condition: PlaybackHistoryStorageCondition) : PlaybackHistoryWriteResult
}
