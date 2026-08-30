package com.kugouconcept.pad.feature.playlist

import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.core.model.PlaylistOrigin
import com.kugouconcept.pad.core.model.PlaylistSummary
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionPolicy
import com.kugouconcept.pad.feature.library.components.CollectionSelectionPolicies
import com.kugouconcept.pad.feature.library.components.CollectionSearchItem
import com.kugouconcept.pad.feature.library.components.CollectionSortOption

enum class PlaylistInteractionSurface {
    None,
    DownloadQuality,
    Share,
    AddToPlaylist,
    ConfirmRemoval,
}

enum class PlaylistDownloadScope {
    WholePlaylist,
    Selection,
}

data class PlaylistDownloadRequest(
    val scope: PlaylistDownloadScope,
    val trackIds: List<String>,
)

data class PlaylistDownloadOption(
    val quality: AudioQuality,
    val label: String,
    val estimatedBytes: Long?,
    val requiresPrivilege: Boolean,
)

data class PlaylistSharePayload(
    val title: String,
    val copyLink: String,
    val systemShareText: String,
    val isTemporary: Boolean,
)

data class PlaylistInteractionState(
    val surface: PlaylistInteractionSurface = PlaylistInteractionSurface.None,
    val downloadRequest: PlaylistDownloadRequest? = null,
    val selectedDownloadQuality: AudioQuality? = null,
    val pendingRemovalIds: List<String> = emptyList(),
    val selectedTargetPlaylistId: String? = null,
    val feedback: String? = null,
    val linkCopied: Boolean = false,
) {
    fun openDownload(
        request: PlaylistDownloadRequest,
        initialQuality: AudioQuality? = null,
    ): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.DownloadQuality,
        downloadRequest = request,
        selectedDownloadQuality = initialQuality,
        feedback = null,
    )

    fun selectDownloadQuality(quality: AudioQuality): PlaylistInteractionState =
        if (surface == PlaylistInteractionSurface.DownloadQuality) {
            copy(selectedDownloadQuality = quality)
        } else {
            this
        }

    fun openShare(): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.Share,
        linkCopied = false,
        feedback = null,
    )

    fun markLinkCopied(): PlaylistInteractionState = copy(linkCopied = true)

    fun openAddToPlaylist(): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.AddToPlaylist,
        selectedTargetPlaylistId = null,
        feedback = null,
    )

    fun selectTargetPlaylist(playlistId: String): PlaylistInteractionState =
        if (surface == PlaylistInteractionSurface.AddToPlaylist) {
            copy(selectedTargetPlaylistId = playlistId)
        } else {
            this
        }

    fun openRemovalConfirmation(trackIds: List<String>): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.ConfirmRemoval,
        pendingRemovalIds = trackIds.distinct(),
        feedback = null,
    )

    fun dismissSurface(): PlaylistInteractionState = copy(
        surface = PlaylistInteractionSurface.None,
        downloadRequest = null,
        selectedDownloadQuality = null,
        pendingRemovalIds = emptyList(),
        selectedTargetPlaylistId = null,
        linkCopied = false,
    )

    fun complete(message: String): PlaylistInteractionState = dismissSurface().copy(feedback = message)

    fun clearFeedback(): PlaylistInteractionState = copy(feedback = null)
}

fun playlistSearchItems(tracks: List<Song>): List<CollectionSearchItem<Song>> = tracks.map { track ->
    CollectionSearchItem(
        id = track.id,
        title = track.title,
        artist = track.artist,
        value = track,
    )
}

fun playlistSortOptions(originalOrder: List<Song>): List<CollectionSortOption<Song>> {
    val originalIndices = originalOrder.mapIndexed { index, song -> song.id to index }.toMap()
    return listOf(
        CollectionSortOption(
            id = "playlist_order",
            label = "歌单顺序",
            comparator = compareBy { song -> originalIndices[song.id] ?: Int.MAX_VALUE },
        ),
        CollectionSortOption(
            id = "title",
            label = "歌曲",
            comparator = compareBy(String.CASE_INSENSITIVE_ORDER) { song -> song.title },
        ),
        CollectionSortOption(
            id = "artist",
            label = "歌手",
            comparator = compareBy(String.CASE_INSENSITIVE_ORDER) { song -> song.artist },
        ),
        CollectionSortOption(
            id = "album",
            label = "专辑",
            comparator = compareBy<Song, String?>(nullsLast(String.CASE_INSENSITIVE_ORDER)) { song -> song.album },
        ),
        CollectionSortOption(
            id = "duration",
            label = "时长",
            comparator = compareBy<Song, Long?>(nullsLast()) { song -> song.durationMs },
        ),
    )
}

fun playlistSelectionPolicy(playlist: PlaylistSummary): CollectionSelectionActionPolicy =
    if (playlist.origin == PlaylistOrigin.PersonalLibrary) {
        CollectionSelectionPolicies.playlist
    } else {
        CollectionSelectionPolicies.playlist.copy(
            id = "playlist_detail_browse_songs",
            actions = CollectionSelectionPolicies.playlist.actions.filterNot {
                it.id == CollectionSelectionActionId.RemoveFromPlaylist
            },
        )
    }

fun playlistDownloadOptions(
    detail: PlaylistDetail,
    trackIds: List<String>,
): List<PlaylistDownloadOption> {
    val ids = trackIds.distinct()
    if (ids.isEmpty()) return emptyList()

    val tracksById = detail.tracks.associateBy(Song::id)
    val capabilities = ids.mapNotNull(detail::downloadCapabilityFor)
    if (capabilities.size != ids.size) return emptyList()

    val commonQualities = capabilities
        .map(PlaylistTrackDownloadCapability::availableQualities)
        .reduce { common, next -> common intersect next }
    val durations = ids.mapNotNull { id -> tracksById[id]?.durationMs }
    val hasCompleteDuration = durations.size == ids.size

    return AudioQuality.values().mapNotNull { quality ->
        if (quality !in commonQualities) return@mapNotNull null
        PlaylistDownloadOption(
            quality = quality,
            label = playlistDownloadQualityLabel(quality),
            estimatedBytes = if (hasCompleteDuration) {
                estimatePlaylistDownloadBytes(durations, quality)
            } else {
                null
            },
            requiresPrivilege = capabilities.any(PlaylistTrackDownloadCapability::requiresPrivilege),
        )
    }
}

fun removeDisplayedPlaylistTracks(
    displayedTracks: List<Song>,
    trackIds: Collection<String>,
): List<Song> {
    val removedIds = trackIds.toSet()
    return displayedTracks.filterNot { track -> track.id in removedIds }
}

fun playlistSharePayload(detail: PlaylistDetail): PlaylistSharePayload {
    val temporaryLink = "https://example.invalid/kugouconcept/playlist/${detail.id}"
    return PlaylistSharePayload(
        title = detail.title,
        copyLink = temporaryLink,
        systemShareText = "${detail.title} · ${detail.creator}\n$temporaryLink\nStage 1 演示分享，暂无正式酷狗链接",
        isTemporary = true,
    )
}

fun selectedPlaylistTracks(
    displayedTracks: List<Song>,
    selectedIds: Collection<String>,
): List<Song> {
    val ids = selectedIds.toSet()
    return displayedTracks.filter { track -> track.id in ids }
}

fun playlistDownloadQualityLabel(quality: AudioQuality): String = when (quality) {
    AudioQuality.Standard -> "标准音质"
    AudioQuality.HighQuality -> "HQ 高品音质"
    AudioQuality.SuperQuality -> "SQ 无损音质"
    AudioQuality.HiRes -> "Hi-Res 音质"
}

private fun estimatePlaylistDownloadBytes(
    durationsMs: List<Long>,
    quality: AudioQuality,
): Long {
    val bitrateKbps = when (quality) {
        AudioQuality.Standard -> 128L
        AudioQuality.HighQuality -> 320L
        AudioQuality.SuperQuality -> 900L
        AudioQuality.HiRes -> 1_800L
    }
    val totalSeconds = durationsMs.sumOf { duration -> duration.coerceAtLeast(0L) } / 1_000.0
    return (totalSeconds * bitrateKbps * 1_000.0 / 8.0).toLong()
}
