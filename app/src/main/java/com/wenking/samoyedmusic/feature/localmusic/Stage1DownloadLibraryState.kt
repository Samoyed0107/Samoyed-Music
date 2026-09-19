package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.feature.download.DownloadLibraryProjection
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.isDownloadStructurallyRequestable

@Stable
class Stage1DownloadLibraryState(
    initialDownloads: List<DownloadedKugouTrack>,
    initialVideos: List<VideoEntity> = emptyList(),
) : DownloadLibraryProjection {
    private var downloadsBySongId by mutableStateOf(
        initialDownloads.distinctBy { it.song.id }.associateByTo(linkedMapOf()) { it.song.id },
    )
    private var videosById by mutableStateOf(
        initialVideos.distinctBy(VideoEntity::id).associateByTo(linkedMapOf(), VideoEntity::id),
    )

    override val downloadedTracks: List<DownloadedKugouTrack>
        get() = downloadsBySongId.values.toList()

    val downloadedVideos: List<VideoEntity>
        get() = videosById.values.toList()

    val managedSongIds: Set<String>
        get() = downloadsBySongId.keys

    fun isDownloaded(songId: String): Boolean = songId in downloadsBySongId

    fun planDownloads(songs: Collection<Song>): Stage1DownloadPlan {
        val selectedSongs = songs.distinctBy(Song::id)
        val alreadyDownloaded = selectedSongs.filter { isDownloaded(it.id) }
        val notDownloaded = selectedSongs.filterNot { isDownloaded(it.id) }
        val eligibleMissing = notDownloaded.filter(::isDownloadStructurallyRequestable)
        return Stage1DownloadPlan(
            selectedSongs = selectedSongs,
            alreadyDownloadedSongs = alreadyDownloaded,
            eligibleMissingSongs = eligibleMissing,
            unavailableSongs = notDownloaded - eligibleMissing.toSet(),
        )
    }

    fun confirmDownloads(plan: Stage1DownloadPlan): Int =
        completeDownloads(plan.eligibleMissingSongs)

    override fun resolve(request: SongActionRequest): SongActionRequest {
        val canDownload = request.capabilities.canDownload &&
            request.song.quality.isProviderRequestable
        val state = when {
            !canDownload -> SongDownloadState.Unsupported
            isDownloaded(request.song.id) -> SongDownloadState.CompletedManaged {
                removeSongs(listOf(request.song.id))
            }
            else -> SongDownloadState.Available
        }
        return request.copy(
            capabilities = request.capabilities.copy(
                canDownload = canDownload,
                downloadState = state,
            ),
        )
    }

    fun completeDownload(
        song: Song,
        quality: AudioQuality = song.quality,
    ): DownloadedKugouTrack? {
        if (!song.quality.isProviderRequestable) return null
        val format = quality.providerManagedDownloadFormat() ?: return null
        downloadsBySongId[song.id]?.let { return it }
        val track = DownloadedKugouTrack(
            id = "managed-download:${song.id}",
            song = song.copy(quality = quality),
            artworkStyle = LocalArtworkStyle.entries[
                (song.id.hashCode() and Int.MAX_VALUE) % LocalArtworkStyle.entries.size
            ],
            downloadedQualityLabel = qualityLabel(quality),
            format = format,
            fileSizeLabel = null,
            downloadedTimeLabel = "刚刚",
            localLocation = null,
            audioAssetCapability = LocalAudioAssetCapability(
                backingFileAvailability = LocalBackingFileAvailability.Available,
                sizeBytes = null,
                cloudUploadRestriction = if (song.playbackAccess is PlaybackAccess.VipRequired) {
                    LocalCloudUploadRestriction.VipRestricted
                } else {
                    LocalCloudUploadRestriction.None
                },
            ),
        )
        downloadsBySongId = LinkedHashMap(downloadsBySongId).apply { put(song.id, track) }
        return track
    }

    fun completeDownloads(
        songs: Collection<Song>,
        quality: AudioQuality? = null,
    ): Int {
        val before = downloadsBySongId.size
        songs.distinctBy(Song::id).forEach { song ->
            completeDownload(song, quality ?: song.quality)
        }
        return downloadsBySongId.size - before
    }

    fun removeSongs(songIds: Collection<String>): Int {
        val ids = songIds.toSet()
        if (ids.isEmpty()) return 0
        val remaining = downloadsBySongId.filterKeys { it !in ids }
        val removed = downloadsBySongId.size - remaining.size
        if (removed > 0) downloadsBySongId = LinkedHashMap(remaining)
        return removed
    }

    fun removeTracks(trackIds: Collection<String>): Int {
        val ids = trackIds.toSet()
        return removeSongs(
            downloadsBySongId.values.filter { it.id in ids }.map { it.song.id },
        )
    }

    fun completeVideoDownload(video: VideoEntity): VideoEntity {
        videosById[video.id]?.let { return it }
        videosById = LinkedHashMap(videosById).apply { put(video.id, video) }
        return video
    }

    fun removeVideos(videoIds: Collection<String>): Int {
        val ids = videoIds.toSet()
        if (ids.isEmpty()) return 0
        val remaining = videosById.filterKeys { it !in ids }
        val removed = videosById.size - remaining.size
        if (removed > 0) videosById = LinkedHashMap(remaining)
        return removed
    }
}

data class Stage1DownloadPlan(
    val selectedSongs: List<Song>,
    val alreadyDownloadedSongs: List<Song>,
    val eligibleMissingSongs: List<Song>,
    val unavailableSongs: List<Song>,
) {
    val selectedCount: Int get() = selectedSongs.size
    val alreadyDownloadedCount: Int get() = alreadyDownloadedSongs.size
    val eligibleMissingCount: Int get() = eligibleMissingSongs.size
    val unavailableCount: Int get() = unavailableSongs.size
    val isEnabled: Boolean get() = eligibleMissingSongs.isNotEmpty()
    val isAllDownloaded: Boolean get() = selectedCount > 0 && alreadyDownloadedCount == selectedCount
}

internal fun AudioQuality.providerManagedDownloadFormat(): String? = when (this) {
    AudioQuality.Standard,
    AudioQuality.HighQuality,
    -> "MP3"
    AudioQuality.SuperQuality,
    AudioQuality.HiRes,
    -> "FLAC"
    AudioQuality.Unknown -> null
}

fun defaultStage1DownloadLibraryState(): Stage1DownloadLibraryState =
    Stage1DownloadLibraryState(
        initialDownloads = FakeLocalDownloadData.downloadedTracks,
        initialVideos = FakeLocalDownloadData.downloadedVideos,
    )
