package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.feature.library.components.CollectionCapabilities
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionPolicy
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchItem
import com.wenking.samoyedmusic.feature.library.components.CollectionSongSortProjection
import com.wenking.samoyedmusic.feature.library.components.CollectionSortOption
import com.wenking.samoyedmusic.feature.library.components.SongCollectionSortContext
import com.wenking.samoyedmusic.feature.library.components.collectionSongSortSpec
import com.wenking.samoyedmusic.feature.library.components.deterministicStage1PlayCount

enum class PlaylistInteractionSurface {
    None,
    DownloadQuality,
    Share,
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

data class PlaylistTrackRow(
    val song: Song,
    val queueIndex: Int,
    val occurrenceKey: String,
)

internal fun playlistDisplayedIndex(queueIndex: Int): Int {
    require(queueIndex >= 0) { "Playlist queue index must be non-negative" }
    return queueIndex + 1
}

data class PlaylistInteractionState(
    val surface: PlaylistInteractionSurface = PlaylistInteractionSurface.None,
    val downloadRequest: PlaylistDownloadRequest? = null,
    val selectedDownloadQuality: AudioQuality? = null,
    val pendingRemovalIds: List<String> = emptyList(),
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
        linkCopied = false,
    )

    fun complete(message: String): PlaylistInteractionState = dismissSurface().copy(feedback = message)

    fun clearFeedback(): PlaylistInteractionState = copy(feedback = null)
}

fun PlaylistInteractionState.openDownloadWhenReady(
    request: PlaylistDownloadRequest,
    options: List<PlaylistDownloadOption>,
    isRootReady: Boolean,
): PlaylistInteractionState = when {
    !isRootReady -> complete("正在恢复下载状态，请稍候")
    options.isEmpty() -> complete("当前歌曲暂无可下载音质")
    else -> openDownload(request, options.first().quality)
}

fun playlistTrackRows(playlistId: String, tracks: List<Song>): List<PlaylistTrackRow> =
    tracks.mapIndexed { index, song ->
        PlaylistTrackRow(
            song = song,
            queueIndex = index,
            occurrenceKey = "$playlistId:$index:${song.id}",
        )
    }

fun playlistSearchItems(rows: List<PlaylistTrackRow>): List<CollectionSearchItem<PlaylistTrackRow>> = rows.map { row ->
    CollectionSearchItem(
        id = row.occurrenceKey,
        title = row.song.title,
        artist = row.song.artist,
        value = row,
    )
}

private val playlistSongSortSpec = collectionSongSortSpec(
    context = SongCollectionSortContext.OwnedPlaylist,
    projection = CollectionSongSortProjection(
        stableId = Song::id,
        title = Song::title,
        artist = Song::artist,
        playCount = { song -> deterministicStage1PlayCount(song.id) },
    ),
)

fun playlistSortOptions(
    @Suppress("UNUSED_PARAMETER") originalOrder: List<Song>,
): List<CollectionSortOption<Song>> = playlistSongSortSpec.options

fun playlistSelectionPolicy(playlist: PlaylistSummary): CollectionSelectionActionPolicy =
    if (playlistCollectionCapabilities(playlist).canRemoveFromSource) {
        CollectionSelectionPolicies.playlist
    } else {
        CollectionSelectionPolicies.readOnlyDetail
    }

fun playlistCollectionCapabilities(playlist: PlaylistSummary): CollectionCapabilities =
    when (playlist.writeOwnership) {
        PlaylistWriteOwnership.OwnedWritable -> CollectionCapabilities.OwnedManageablePlaylist
        PlaylistWriteOwnership.ReadOnly,
        PlaylistWriteOwnership.Unknown,
        -> CollectionCapabilities.ReadOnly
    }

fun playlistDownloadOptions(
    detail: PlaylistDetail,
    trackIds: List<String>,
    isRootReady: Boolean,
): List<PlaylistDownloadOption> {
    if (!isRootReady) return emptyList()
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

    return AudioQuality.providerRequestable.mapNotNull { quality ->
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

fun playlistSharePayload(detail: PlaylistDetail): PlaylistSharePayload {
    val temporaryLink = "https://example.invalid/kugouconcept/playlist/${detail.id}"
    val creatorLine = detail.creator?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
    return PlaylistSharePayload(
        title = detail.title,
        copyLink = temporaryLink,
        systemShareText = "${detail.title}$creatorLine\n$temporaryLink",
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
    AudioQuality.Unknown -> "未知音质"
}

internal fun AudioQuality.estimatedDownloadBitrateKbps(): Long? = when (this) {
    AudioQuality.Standard -> 128L
    AudioQuality.HighQuality -> 320L
    AudioQuality.SuperQuality -> 900L
    AudioQuality.HiRes -> 1_800L
    AudioQuality.Unknown -> null
}

private fun estimatePlaylistDownloadBytes(
    durationsMs: List<Long>,
    quality: AudioQuality,
): Long? {
    val bitrateKbps = quality.estimatedDownloadBitrateKbps() ?: return null
    val totalSeconds = durationsMs.sumOf { duration -> duration.coerceAtLeast(0L) } / 1_000.0
    return (totalSeconds * bitrateKbps * 1_000.0 / 8.0).toLong()
}
