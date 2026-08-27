package com.kugouconcept.pad.feature.localmusic

import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.PlaybackAccess
import com.kugouconcept.pad.core.model.Song

enum class LocalDownloadSection(val label: String) {
    Local("本地"),
    Downloaded("下载"),
}

enum class LocalMediaCategory(val label: String) {
    Songs("歌曲"),
    Artists("歌手"),
    Albums("专辑"),
}

enum class LocalArtworkStyle {
    Autumn,
    Concert,
    Coast,
    BlueHour,
    Missing,
}

sealed interface LocalDownloadTrack {
    val id: String
    val title: String
    val artist: String
    val album: String
    val durationMs: Long
    val quality: AudioQuality
    val artworkStyle: LocalArtworkStyle

    fun asPlaybackSong(): Song
}

/** A file discovered on the current device, with an optional Kugou entity mapping. */
data class LocalExternalTrack(
    override val id: String,
    override val title: String,
    override val artist: String,
    override val album: String,
    override val durationMs: Long,
    override val quality: AudioQuality,
    override val artworkStyle: LocalArtworkStyle,
    val format: String,
    val fileSizeLabel: String,
    val addedTimeLabel: String,
    val localLocation: String,
    val kugouSongMapping: Song? = null,
) : LocalDownloadTrack {
    override fun asPlaybackSong(): Song = kugouSongMapping ?: Song(
        id = "local-playback:$id",
        hash = null,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = null,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = PlaybackAccess.Free,
    )
}

/** A completed download managed by Kugou, retaining its remote Song identity. */
data class DownloadedKugouTrack(
    override val id: String,
    val song: Song,
    override val artworkStyle: LocalArtworkStyle,
    val downloadedQualityLabel: String,
    val format: String,
    val fileSizeLabel: String,
    val downloadedTimeLabel: String,
    val localLocation: String,
) : LocalDownloadTrack {
    override val title: String get() = song.title
    override val artist: String get() = song.artist
    override val album: String get() = song.album ?: "未知专辑"
    override val durationMs: Long get() = song.durationMs ?: 0L
    override val quality: AudioQuality get() = song.quality

    override fun asPlaybackSong(): Song = song
}

enum class LocalPageActionId {
    ScanSongs,
    RestoreSongs,
    UpgradeQuality,
}

enum class LocalPageActionAvailability {
    Available,
    DeferredHidden,
}

data class LocalPageAction(
    val id: LocalPageActionId,
    val label: String,
    val availability: LocalPageActionAvailability,
) {
    val isVisible: Boolean get() = availability == LocalPageActionAvailability.Available
}

object LocalPageActionPolicy {
    val actions = listOf(
        LocalPageAction(
            id = LocalPageActionId.ScanSongs,
            label = "扫描歌曲",
            availability = LocalPageActionAvailability.Available,
        ),
        LocalPageAction(
            id = LocalPageActionId.RestoreSongs,
            label = "恢复歌曲",
            availability = LocalPageActionAvailability.Available,
        ),
        LocalPageAction(
            id = LocalPageActionId.UpgradeQuality,
            label = "升级音质",
            availability = LocalPageActionAvailability.DeferredHidden,
        ),
    )

    val visibleActions: List<LocalPageAction> = actions.filter(LocalPageAction::isVisible)
}

data class LocalPlaybackRequest(
    val queue: List<Song>,
    val startIndex: Int,
)

fun localPlaybackRequest(
    visibleTracks: List<LocalDownloadTrack>,
    selectedTrackId: String,
): LocalPlaybackRequest? {
    val selectedIndex = visibleTracks.indexOfFirst { it.id == selectedTrackId }
    if (selectedIndex < 0 || visibleTracks.isEmpty()) return null

    return LocalPlaybackRequest(
        queue = visibleTracks.map(LocalDownloadTrack::asPlaybackSong),
        startIndex = selectedIndex,
    )
}

data class LocalScanPresentation(
    val isScanning: Boolean,
    val scannedTrackCount: Int,
    val lastUpdatedLabel: String,
)
