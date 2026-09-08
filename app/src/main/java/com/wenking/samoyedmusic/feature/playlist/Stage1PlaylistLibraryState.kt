package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.Song

data class OwnedPlaylist(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val description: String? = null,
)

enum class OwnedPlaylistSort(
    val optionId: String,
    val label: String,
) {
    RecentlyUpdated("recently_updated", "最近更新"),
    CreatedAt("created_at", "创建时间"),
    Title("title", "歌单名称"),
}

enum class ExistingPlaylistMembership {
    None,
    Partial,
    All,
}

class PlaylistAddRequest private constructor(
    val songs: List<Song>,
) {
    companion object {
        fun of(songs: Collection<Song>): PlaylistAddRequest? = songs
            .distinctBy(Song::id)
            .takeIf(List<Song>::isNotEmpty)
            ?.let(::PlaylistAddRequest)

        fun single(song: Song): PlaylistAddRequest = PlaylistAddRequest(listOf(song))
    }
}

data class PlaylistAddTargetState(
    val playlist: PlaylistSummary,
    val existingMembership: ExistingPlaylistMembership,
    val pending: Boolean,
)

data class PlaylistAddResult(
    val requestedTargetIds: Set<String>,
    val addedSongIdsByPlaylistId: Map<String, List<String>>,
) {
    val addedSongCount: Int get() = addedSongIdsByPlaylistId.values.sumOf { it.size }
}

@Stable
class Stage1PlaylistLibraryState(
    initialOwnedPlaylists: List<OwnedPlaylist>,
    initialMembership: Map<String, List<Song>>,
    knownPlaylistIds: Set<String> = initialOwnedPlaylists.mapTo(linkedSetOf(), OwnedPlaylist::id),
) {
    private var ownedById by mutableStateOf(initialOwnedPlaylists.associateByTo(linkedMapOf(), OwnedPlaylist::id))
    private var membershipByPlaylistId by mutableStateOf(
        initialOwnedPlaylists.associate { playlist ->
            playlist.id to initialMembership[playlist.id].orEmpty().distinctBy(Song::id)
        },
    )
    private val reservedPlaylistIds = knownPlaylistIds.toMutableSet().apply { addAll(ownedById.keys) }
    private var nextCreatedTimestamp = (initialOwnedPlaylists.maxOfOrNull(OwnedPlaylist::updatedAt) ?: 0L) + 1L
    private var nextIdSequence = 1

    var selectedSort: OwnedPlaylistSort by mutableStateOf(OwnedPlaylistSort.RecentlyUpdated)
        private set

    val ownedPlaylists: List<OwnedPlaylist>
        get() = when (selectedSort) {
            OwnedPlaylistSort.RecentlyUpdated -> ownedById.values.sortedWith(
                compareByDescending<OwnedPlaylist>(OwnedPlaylist::updatedAt).thenBy(OwnedPlaylist::id),
            )
            OwnedPlaylistSort.CreatedAt -> ownedById.values.sortedWith(
                compareByDescending<OwnedPlaylist>(OwnedPlaylist::createdAt).thenBy(OwnedPlaylist::id),
            )
            OwnedPlaylistSort.Title -> ownedById.values.sortedWith(
                compareBy(String.CASE_INSENSITIVE_ORDER, OwnedPlaylist::title).thenBy(OwnedPlaylist::id),
            )
        }

    val ownedPlaylistSummaries: List<PlaylistSummary>
        get() = ownedPlaylists.map(::summaryFor)

    fun selectSort(sort: OwnedPlaylistSort) {
        selectedSort = sort
    }

    fun createPlaylist(rawTitle: String): OwnedPlaylist? {
        val title = rawTitle.trim()
        if (title.isBlank()) return null

        val id = nextAvailableId()
        val timestamp = nextCreatedTimestamp++
        val playlist = OwnedPlaylist(
            id = id,
            title = title,
            createdAt = timestamp,
            updatedAt = timestamp,
            description = "我创建的歌单",
        )
        ownedById = LinkedHashMap(ownedById).apply { put(id, playlist) }
        membershipByPlaylistId = membershipByPlaylistId + (id to emptyList())
        return playlist
    }

    fun ownedPlaylist(id: String): OwnedPlaylist? = ownedById[id]

    fun summary(id: String): PlaylistSummary? = ownedById[id]?.let(::summaryFor)

    fun songs(id: String): List<Song> = membershipByPlaylistId[id].orEmpty()

    fun existingMembership(
        playlistId: String,
        requestedSongs: Collection<Song>,
    ): ExistingPlaylistMembership {
        val requestedIds = requestedSongs.mapTo(linkedSetOf(), Song::id)
        if (requestedIds.isEmpty()) return ExistingPlaylistMembership.None
        val existingIds = songs(playlistId).mapTo(hashSetOf(), Song::id)
        val existingCount = requestedIds.count(existingIds::contains)
        return when (existingCount) {
            0 -> ExistingPlaylistMembership.None
            requestedIds.size -> ExistingPlaylistMembership.All
            else -> ExistingPlaylistMembership.Partial
        }
    }

    fun addToPlaylists(
        request: PlaylistAddRequest,
        targetPlaylistIds: Collection<String>,
    ): PlaylistAddResult {
        val validTargets = targetPlaylistIds.distinct().filter(ownedById::containsKey)
        val additions = linkedMapOf<String, List<String>>()
        var updatedMembership = membershipByPlaylistId
        var updatedOwned = ownedById

        validTargets.forEach { playlistId ->
            val existing = updatedMembership[playlistId].orEmpty()
            val existingIds = existing.mapTo(hashSetOf(), Song::id)
            val missing = request.songs.filter { song -> existingIds.add(song.id) }
            additions[playlistId] = missing.map(Song::id)
            if (missing.isNotEmpty()) {
                updatedMembership = updatedMembership + (playlistId to (existing + missing))
                val playlist = requireNotNull(updatedOwned[playlistId])
                updatedOwned = LinkedHashMap(updatedOwned).apply {
                    put(playlistId, playlist.copy(updatedAt = nextCreatedTimestamp++))
                }
            }
        }

        membershipByPlaylistId = updatedMembership
        ownedById = updatedOwned
        return PlaylistAddResult(validTargets.toSet(), additions)
    }

    fun removeFromPlaylist(playlistId: String, songIds: Collection<String>): Int {
        if (playlistId !in ownedById) return 0
        val removedIds = songIds.toSet()
        val existing = songs(playlistId)
        val remaining = existing.filterNot { song -> song.id in removedIds }
        val removedCount = existing.size - remaining.size
        if (removedCount > 0) {
            membershipByPlaylistId = membershipByPlaylistId + (playlistId to remaining)
            val playlist = requireNotNull(ownedById[playlistId])
            ownedById = LinkedHashMap(ownedById).apply {
                put(playlistId, playlist.copy(updatedAt = nextCreatedTimestamp++))
            }
        }
        return removedCount
    }

    private fun summaryFor(playlist: OwnedPlaylist): PlaylistSummary = PlaylistSummary(
        id = playlist.id,
        title = playlist.title,
        songCount = songs(playlist.id).size,
        description = playlist.description,
        origin = PlaylistOrigin.PersonalLibrary,
        writeOwnership = PlaylistWriteOwnership.OwnedWritable,
    )

    private fun nextAvailableId(): String {
        while (true) {
            val candidate = "owned-playlist-${nextIdSequence++.toString().padStart(4, '0')}"
            if (reservedPlaylistIds.add(candidate)) return candidate
        }
    }
}

@Stable
class PlaylistAddCoordinator(
    private val library: Stage1PlaylistLibraryState,
) {
    var activeRequest: PlaylistAddRequest? by mutableStateOf(null)
        private set
    var pendingTargetIds: Set<String> by mutableStateOf(emptySet())
        private set

    val isOpen: Boolean get() = activeRequest != null
    val canSubmit: Boolean get() = pendingTargetIds.isNotEmpty()

    val targets: List<PlaylistAddTargetState>
        get() {
            val request = activeRequest ?: return emptyList()
            return library.ownedPlaylistSummaries.map { playlist ->
                PlaylistAddTargetState(
                    playlist = playlist,
                    existingMembership = library.existingMembership(playlist.id, request.songs),
                    pending = playlist.id in pendingTargetIds,
                )
            }
        }

    fun open(request: PlaylistAddRequest) {
        activeRequest = request
        pendingTargetIds = emptySet()
    }

    fun toggleTarget(playlistId: String) {
        val request = activeRequest ?: return
        if (library.ownedPlaylist(playlistId) == null) return
        if (library.existingMembership(playlistId, request.songs) == ExistingPlaylistMembership.All) return
        pendingTargetIds = if (playlistId in pendingTargetIds) {
            pendingTargetIds - playlistId
        } else {
            pendingTargetIds + playlistId
        }
    }

    fun selectCreatedPlaylist(playlistId: String) {
        if (activeRequest != null && library.ownedPlaylist(playlistId) != null) {
            pendingTargetIds = pendingTargetIds + playlistId
        }
    }

    fun submit(): PlaylistAddResult? {
        val request = activeRequest ?: return null
        if (pendingTargetIds.isEmpty()) return null
        val result = library.addToPlaylists(request, pendingTargetIds)
        dismiss()
        return result
    }

    fun dismiss() {
        activeRequest = null
        pendingTargetIds = emptySet()
    }
}

fun defaultStage1PlaylistLibraryState(): Stage1PlaylistLibraryState {
    val initialOwned = FakePlaylistCatalog.personalPlaylists.mapIndexed { index, playlist ->
        OwnedPlaylist(
            id = playlist.id,
            title = playlist.title,
            createdAt = INITIAL_TIMESTAMP + index,
            updatedAt = INITIAL_TIMESTAMP + (FakePlaylistCatalog.personalPlaylists.size - index) * 10L,
            description = playlist.description,
        )
    }
    val membership = initialOwned.associate { playlist ->
        playlist.id to FakePlaylistDetailData.detail(playlist.id)?.tracks.orEmpty()
    }
    return Stage1PlaylistLibraryState(
        initialOwnedPlaylists = initialOwned,
        initialMembership = membership,
        knownPlaylistIds = FakePlaylistCatalog.allPlaylists.mapTo(hashSetOf(), PlaylistSummary::id),
    )
}

private const val INITIAL_TIMESTAMP = 1_700_000_000_000L
