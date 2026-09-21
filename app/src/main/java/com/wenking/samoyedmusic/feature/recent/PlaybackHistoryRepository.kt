package com.wenking.samoyedmusic.feature.recent

import android.content.Context
import com.google.gson.Gson
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

interface PlaybackHistoryRepository {
    fun snapshot(): PlaybackHistorySnapshot
    fun recordAudio(command: PlaybackHistoryAudioCommand): PlaybackHistoryWriteResult
    fun recordVideo(video: PlaybackHistoryVideo): PlaybackHistoryWriteResult
    fun removeSongs(keys: Collection<String>): PlaybackHistoryWriteResult
    fun observe(observer: (PlaybackHistorySnapshot) -> Unit): AutoCloseable
}

class AtomicFilePlaybackHistoryRepository private constructor(
    private val stateFile: PlaybackHistoryStateFile,
    private val codec: PlaybackHistoryDiskCodec,
) : PlaybackHistoryRepository {
    private val observers = linkedSetOf<(PlaybackHistorySnapshot) -> Unit>()
    private val pendingPublications = ArrayDeque<RepositoryPublication>()
    private val publicationDraining = AtomicBoolean(false)

    constructor(context: Context, gson: Gson = Gson()) : this(
        stateFile = AndroidAtomicPlaybackHistoryStateFile(playbackHistoryStorageFile(context)),
        codec = PlaybackHistoryDiskCodec(gson),
    )

    internal constructor(stateFile: PlaybackHistoryStateFile, gson: Gson = Gson()) : this(
        stateFile = stateFile,
        codec = PlaybackHistoryDiskCodec(gson),
    )

    override fun snapshot(): PlaybackHistorySnapshot = processStateLock.withLock { readSnapshotLocked() }

    override fun recordAudio(command: PlaybackHistoryAudioCommand): PlaybackHistoryWriteResult {
        val song = when (command) {
            is PlaybackHistoryAudioCommand.SongOnly -> command.song
            is PlaybackHistoryAudioCommand.SongWithCollection -> command.song
            is PlaybackHistoryAudioCommand.SongWithCollections -> command.song
        }
        validateIncomingSong(song)?.let { return PlaybackHistoryWriteResult.Rejected(it) }
        val collections = when (command) {
            is PlaybackHistoryAudioCommand.SongOnly -> emptyList()
            is PlaybackHistoryAudioCommand.SongWithCollection -> {
                val explicit = command.collection
                    ?: return PlaybackHistoryWriteResult.Rejected("Collection admission requires explicit canonical provenance.")
                validateCollection(explicit)?.let { return PlaybackHistoryWriteResult.Rejected(it) }
                listOf(explicit)
            }
            is PlaybackHistoryAudioCommand.SongWithCollections -> {
                if (command.collections.isEmpty()) {
                    return PlaybackHistoryWriteResult.Rejected("Collection admission requires explicit canonical provenance.")
                }
                command.collections.forEach { explicit ->
                    validateCollection(explicit)?.let { return PlaybackHistoryWriteResult.Rejected(it) }
                }
                if (command.collections.count { it is PlaybackHistoryCollectionRecord.Playlist } > 1 ||
                    command.collections.count { it is PlaybackHistoryCollectionRecord.Album } > 1
                ) {
                    return PlaybackHistoryWriteResult.Rejected("One playback occurrence may carry at most one Playlist and one Album provenance record.")
                }
                command.collections
            }
        }

        return mutate { original ->
            val base = ensureSequenceCapacity(original)
            val sequence = base.lastAssignedSequence + 1L
            var updated = base.copy(
                lastAssignedSequence = sequence,
                songsByKey = base.songsByKey + (song.key to song.copy(lastPlayedSequence = sequence)),
            )
            collections.forEach { collection ->
                updated = when (collection) {
                    is PlaybackHistoryCollectionRecord.Playlist -> updated.copy(
                        playlistsByKey = updated.playlistsByKey +
                            (collection.playlist.key to collection.playlist.copy(lastPlayedSequence = sequence)),
                    )
                    is PlaybackHistoryCollectionRecord.Album -> updated.copy(
                        albumsByKey = updated.albumsByKey +
                            (collection.album.key to collection.album.copy(lastPlayedSequence = sequence)),
                    )
                }
            }
            MutationCandidate(updated, PlaybackHistoryWriteResult.Applied(sequence = sequence))
        }
    }

    override fun recordVideo(video: PlaybackHistoryVideo): PlaybackHistoryWriteResult {
        validateVideo(video)?.let { return PlaybackHistoryWriteResult.Rejected(it) }
        return mutate { original ->
            val base = ensureSequenceCapacity(original)
            val sequence = base.lastAssignedSequence + 1L
            MutationCandidate(
                state = base.copy(
                    lastAssignedSequence = sequence,
                    videosByKey = base.videosByKey + (video.key to video.copy(lastPlayedSequence = sequence)),
                ),
                result = PlaybackHistoryWriteResult.Applied(sequence = sequence),
            )
        }
    }

    override fun removeSongs(keys: Collection<String>): PlaybackHistoryWriteResult {
        val requested = keys.toSet()
        if (requested.isEmpty()) return PlaybackHistoryWriteResult.Applied(removedCount = 0)
        return mutate(writeWhenUnchanged = false) { state ->
            val retained = state.songsByKey - requested
            val removed = state.songsByKey.size - retained.size
            MutationCandidate(
                state = if (removed == 0) state else state.copy(songsByKey = retained),
                result = PlaybackHistoryWriteResult.Applied(removedCount = removed),
            )
        }
    }

    override fun observe(observer: (PlaybackHistorySnapshot) -> Unit): AutoCloseable {
        processStateLock.withLock {
            observers += observer
            enqueuePublicationLocked(
                snapshot = readSnapshotLocked(),
                callbacks = listOf(observer),
            )
        }
        drainPublications()
        return AutoCloseable { processStateLock.withLock { observers -= observer } }
    }

    private fun mutate(
        writeWhenUnchanged: Boolean = true,
        transform: (PlaybackHistoryPersistentState) -> MutationCandidate,
    ): PlaybackHistoryWriteResult {
        val result = processStateLock.withLock {
            val current = readSnapshotLocked().state
            val candidate = transform(current)
            if (!writeWhenUnchanged && candidate.state == current) return@withLock candidate.result
            validatePersistentState(candidate.state)
            try {
                stateFile.write(codec.encode(candidate.state))
            } catch (error: Exception) {
                val failure = PlaybackHistoryStorageCondition.WriteFailure(error.message)
                enqueuePublicationLocked(PlaybackHistorySnapshot(current, failure))
                return@withLock PlaybackHistoryWriteResult.StorageFailure(failure)
            }
            enqueuePublicationLocked(PlaybackHistorySnapshot(candidate.state))
            candidate.result
        }
        drainPublications()
        return result
    }

    private fun enqueuePublicationLocked(
        snapshot: PlaybackHistorySnapshot,
        callbacks: List<(PlaybackHistorySnapshot) -> Unit> = observers.toList(),
    ) {
        if (callbacks.isNotEmpty()) {
            pendingPublications.addLast(RepositoryPublication(snapshot, callbacks))
        }
    }

    private fun drainPublications() {
        if (!publicationDraining.compareAndSet(false, true)) return
        while (true) {
            try {
                while (true) {
                    val publication = processStateLock.withLock { pendingPublications.pollFirst() } ?: break
                    publication.callbacks.forEach { callback ->
                        runCatching { callback(publication.snapshot) }
                    }
                }
            } finally {
                publicationDraining.set(false)
            }

            val hasPending = processStateLock.withLock { pendingPublications.isNotEmpty() }
            if (!hasPending || !publicationDraining.compareAndSet(false, true)) return
        }
    }

    private fun readSnapshotLocked(): PlaybackHistorySnapshot {
        val payload = try {
            stateFile.read()
        } catch (error: Exception) {
            return PlaybackHistorySnapshot(
                PlaybackHistoryPersistentState(),
                PlaybackHistoryStorageCondition.ReadFailure(error.message),
            )
        } ?: return PlaybackHistorySnapshot(PlaybackHistoryPersistentState())

        return try {
            val state = codec.decode(payload)
            validatePersistentState(state)
            PlaybackHistorySnapshot(state)
        } catch (error: Exception) {
            PlaybackHistorySnapshot(
                PlaybackHistoryPersistentState(),
                PlaybackHistoryStorageCondition.ReadFailure(error.message),
            )
        }
    }

    private data class MutationCandidate(
        val state: PlaybackHistoryPersistentState,
        val result: PlaybackHistoryWriteResult,
    )

    private data class RepositoryPublication(
        val snapshot: PlaybackHistorySnapshot,
        val callbacks: List<(PlaybackHistorySnapshot) -> Unit>,
    )

    private companion object {
        val processStateLock = ReentrantLock()
    }
}

object ProductionPlaybackHistoryRepositoryProvider {
    @Volatile
    private var instance: PlaybackHistoryRepository? = null

    fun get(context: Context): PlaybackHistoryRepository = instance ?: synchronized(this) {
        instance ?: AtomicFilePlaybackHistoryRepository(context.applicationContext).also { instance = it }
    }

    internal fun resetForTests() {
        synchronized(this) { instance = null }
    }
}

private fun validateIncomingSong(song: PlaybackHistorySong): String? {
    if (song.key.isBlank()) return "Song history key must be nonblank."
    if (song.title.isBlank() || song.artist.isBlank()) return "Song history metadata requires title and artist."
    if (song.durationMs != null && song.durationMs < 0L) return "Song duration must not be negative."
    if ((song.artistRefId == null) != (song.artistRefName == null)) return "Artist reference ID and name must be supplied together."
    return when (song.identityKind) {
        PlaybackHistorySongIdentityKind.REMOTE_CATALOG -> {
            if (!song.key.isCanonicalRemote(RemoteCatalogEntityKind.Song)) "Remote Song history requires canonical Song identity."
            else if (song.localVolumeName != null || song.localMediaStoreId != null) "Remote Song history cannot carry MediaStore identity fields."
            else null
        }
        PlaybackHistorySongIdentityKind.LOCAL_MEDIASTORE -> {
            val volume = song.localVolumeName?.takeIf(String::isNotBlank)
                ?: return "Local Song history requires MediaStore volume identity."
            val mediaId = song.localMediaStoreId?.takeIf { it >= 0L }
                ?: return "Local Song history requires MediaStore numeric identity."
            val expected = canonicalLocalSongId(MediaStoreAssetKey(volume, mediaId))
            if (song.key != expected) "Local Song history key must equal canonical MediaStore identity." else null
        }
    }
}

private fun validateCollection(collection: PlaybackHistoryCollectionRecord): String? = when (collection) {
    is PlaybackHistoryCollectionRecord.Playlist -> validatePlaylist(collection.playlist)
    is PlaybackHistoryCollectionRecord.Album -> validateAlbum(collection.album)
}

private fun validatePlaylist(playlist: PlaybackHistoryPlaylist): String? = when {
    !playlist.key.isCanonicalRemote(RemoteCatalogEntityKind.Playlist) ->
        "Recent Playlist membership requires canonical remote Playlist identity."
    playlist.title.isBlank() -> "Playlist history title must be nonblank."
    playlist.songCount != null && playlist.songCount < 0 -> "Playlist songCount must not be negative."
    else -> null
}

private val LOCAL_ALBUM_ID = Regex("^local-album-[0-9a-f]{24}$")
private val DOWNLOAD_ALBUM_ID = Regex("^download-album-[0-9a-f]{24}$")

private fun validateAlbum(album: PlaybackHistoryAlbum): String? {
    if (album.title.isBlank()) return "Album history title must be nonblank."
    if (album.songCount != null && album.songCount < 0) return "Album songCount must not be negative."
    val identityValid = when (album.routeKind) {
        PlaybackHistoryAlbumRouteKind.REMOTE_CATALOG -> album.key.isCanonicalRemote(RemoteCatalogEntityKind.Album)
        PlaybackHistoryAlbumRouteKind.LOCAL_LIBRARY -> LOCAL_ALBUM_ID.matches(album.key)
        PlaybackHistoryAlbumRouteKind.MANAGED_DOWNLOAD -> DOWNLOAD_ALBUM_ID.matches(album.key)
    }
    return if (identityValid) null else "Album history identity does not match its route kind."
}

private fun validateVideo(video: PlaybackHistoryVideo): String? = when {
    !video.key.isCanonicalRemote(RemoteCatalogEntityKind.Video) -> "Video history requires canonical Video identity."
    !video.relationSongKey.isCanonicalRemote(RemoteCatalogEntityKind.Song) ->
        "Video history requires a canonical relation Song routing identity."
    video.title.isBlank() -> "Video history title must be nonblank."
    video.artistDisplayName.isBlank() -> "Video history artist display name must be nonblank."
    video.durationMs != null && video.durationMs < 0L -> "Video duration must not be negative."
    else -> null
}

private fun String.isCanonicalRemote(kind: RemoteCatalogEntityKind): Boolean =
    RemoteCatalogRef.parseCanonicalId(this)?.entityKind == kind

private fun validatePersistentState(state: PlaybackHistoryPersistentState) {
    require(state.schemaVersion == PLAYBACK_HISTORY_SCHEMA_VERSION) { "Playback-history schema is not V1." }
    require(state.lastAssignedSequence >= 0L) { "Playback-history sequence must not be negative." }

    state.songsByKey.forEach { (key, value) ->
        require(key == value.key) { "Song history map key mismatch." }
        require(validateIncomingSong(value) == null) { validateIncomingSong(value).orEmpty() }
        requirePersistedSequence(value.lastPlayedSequence, state.lastAssignedSequence)
    }
    state.playlistsByKey.forEach { (key, value) ->
        require(key == value.key) { "Playlist history map key mismatch." }
        require(validatePlaylist(value) == null) { validatePlaylist(value).orEmpty() }
        requirePersistedSequence(value.lastPlayedSequence, state.lastAssignedSequence)
    }
    state.albumsByKey.forEach { (key, value) ->
        require(key == value.key) { "Album history map key mismatch." }
        require(validateAlbum(value) == null) { validateAlbum(value).orEmpty() }
        requirePersistedSequence(value.lastPlayedSequence, state.lastAssignedSequence)
    }
    state.videosByKey.forEach { (key, value) ->
        require(key == value.key) { "Video history map key mismatch." }
        require(validateVideo(value) == null) { validateVideo(value).orEmpty() }
        requirePersistedSequence(value.lastPlayedSequence, state.lastAssignedSequence)
    }
}

private fun requirePersistedSequence(sequence: Long, lastAssignedSequence: Long) {
    require(sequence in 1L..lastAssignedSequence) { "Persisted history sequence is outside the assigned range." }
}

private fun ensureSequenceCapacity(state: PlaybackHistoryPersistentState): PlaybackHistoryPersistentState {
    if (state.lastAssignedSequence != Long.MAX_VALUE) return state
    val sequences = buildSet {
        state.songsByKey.values.forEach { add(it.lastPlayedSequence) }
        state.playlistsByKey.values.forEach { add(it.lastPlayedSequence) }
        state.albumsByKey.values.forEach { add(it.lastPlayedSequence) }
        state.videosByKey.values.forEach { add(it.lastPlayedSequence) }
    }.sorted()
    val remap = sequences.mapIndexed { index, old -> old to (index + 1L) }.toMap()
    fun mapped(old: Long): Long = requireNotNull(remap[old])
    return state.copy(
        lastAssignedSequence = sequences.size.toLong(),
        songsByKey = state.songsByKey.mapValues { (_, value) -> value.copy(lastPlayedSequence = mapped(value.lastPlayedSequence)) },
        playlistsByKey = state.playlistsByKey.mapValues { (_, value) -> value.copy(lastPlayedSequence = mapped(value.lastPlayedSequence)) },
        albumsByKey = state.albumsByKey.mapValues { (_, value) -> value.copy(lastPlayedSequence = mapped(value.lastPlayedSequence)) },
        videosByKey = state.videosByKey.mapValues { (_, value) -> value.copy(lastPlayedSequence = mapped(value.lastPlayedSequence)) },
    )
}
