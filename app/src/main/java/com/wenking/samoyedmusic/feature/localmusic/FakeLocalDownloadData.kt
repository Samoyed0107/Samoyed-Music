package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.core.model.VideoQuality

object FakeLocalDownloadData {
    val localTracks: List<LocalExternalTrack> = listOf(
        LocalExternalTrack(
            id = "local-external-001",
            title = "枫",
            artist = "周杰伦",
            album = "十一月的萧邦",
            durationMs = 275_000L,
            quality = AudioQuality.SuperQuality,
            artworkStyle = LocalArtworkStyle.Autumn,
            format = "FLAC",
            fileSizeLabel = "31.8 MB",
            addedTimeLabel = "今天 09:42",
            localLocation = "Music/Concept Pad/枫.flac",
            audioAssetCapability = LocalAudioAssetCapability(
                backingFileAvailability = LocalBackingFileAvailability.Available,
                sizeBytes = 31_800_000L,
            ),
            kugouSongMapping = fakeMappedSong(
                id = "kugou-maple-001",
                hash = "fake-kugou-maple-hash",
                title = "枫",
                artist = "周杰伦",
                album = "十一月的萧邦",
                durationMs = 275_000L,
                quality = AudioQuality.SuperQuality,
                artistRef = ArtistRef("favorite-artist-jay-chou", "周杰伦"),
            ),
        ),
        LocalExternalTrack(
            id = "local-external-002",
            title = "南三环东路",
            artist = "DOU DOU",
            album = "未知专辑",
            durationMs = 222_000L,
            quality = AudioQuality.HighQuality,
            artworkStyle = LocalArtworkStyle.Missing,
            format = "MP3",
            fileSizeLabel = "8.7 MB",
            addedTimeLabel = "昨天 21:08",
            localLocation = "Music/南三环东路.mp3",
            audioAssetCapability = LocalAudioAssetCapability(
                backingFileAvailability = LocalBackingFileAvailability.Missing,
                sizeBytes = null,
            ),
        ),
        LocalExternalTrack(
            id = "local-external-003",
            title = "好想爱这个世界啊 [Live]",
            artist = "华晨宇",
            album = "火星演唱会 Live",
            durationMs = 317_000L,
            quality = AudioQuality.HighQuality,
            artworkStyle = LocalArtworkStyle.Concert,
            format = "AAC",
            fileSizeLabel = "12.4 MB",
            addedTimeLabel = "8月25日",
            localLocation = "Download/Audio/好想爱这个世界啊.m4a",
            audioAssetCapability = LocalAudioAssetCapability(
                backingFileAvailability = LocalBackingFileAvailability.Available,
                sizeBytes = 12_400_000L,
                cloudUploadRestriction = LocalCloudUploadRestriction.VipRestricted,
            ),
        ),
        LocalExternalTrack(
            id = "local-external-004",
            title = "music_Video",
            artist = "未知歌手",
            album = "未知专辑",
            durationMs = 158_000L,
            quality = AudioQuality.SuperQuality,
            artworkStyle = LocalArtworkStyle.Missing,
            format = "M4A",
            fileSizeLabel = "6.1 MB",
            addedTimeLabel = "8月23日",
            localLocation = "Movies/music_Video.m4a",
            audioAssetCapability = LocalAudioAssetCapability(
                backingFileAvailability = LocalBackingFileAvailability.Unavailable,
                sizeBytes = 6_100_000L,
            ),
        ),
    )

    val downloadedTracks: List<DownloadedKugouTrack> = listOf(
        downloadedTrack(
            id = "downloaded-kugou-001",
            songId = "kugou-download-001",
            title = "风经过的地方",
            artist = "林屿",
            album = "蓝色时刻",
            durationMs = 238_000L,
            quality = AudioQuality.HighQuality,
            artworkStyle = LocalArtworkStyle.Coast,
            sizeBytes = 9_400_000L,
            time = "今天 08:16",
            artistRef = ArtistRef("artist-lin-yu", "林屿"),
        ),
        downloadedTrack(
            id = "downloaded-kugou-002",
            songId = "kugou-download-002",
            title = "夜航",
            artist = "周末信号",
            album = "微光电台",
            durationMs = 271_000L,
            quality = AudioQuality.SuperQuality,
            artworkStyle = LocalArtworkStyle.BlueHour,
            sizeBytes = 28_600_000L,
            time = "昨天 22:31",
        ),
        downloadedTrack(
            id = "downloaded-kugou-003",
            songId = "kugou-download-003",
            title = "白色海岸线",
            artist = "北纬二十二度",
            album = "沿海公路",
            durationMs = 204_000L,
            quality = AudioQuality.HiRes,
            artworkStyle = LocalArtworkStyle.Coast,
            sizeBytes = 42_700_000L,
            time = "8月25日",
        ),
        downloadedTrack(
            id = "downloaded-kugou-004",
            songId = "kugou-download-004",
            title = "晚风心里吹",
            artist = "阿梨粤",
            album = "晚风心里吹",
            durationMs = 239_000L,
            quality = AudioQuality.HighQuality,
            artworkStyle = LocalArtworkStyle.Autumn,
            sizeBytes = 9_700_000L,
            time = "8月24日",
        ),
    )

    /** Explicit video-download membership; it is intentionally independent of downloadedTracks. */
    val downloadedVideos: List<VideoEntity> = listOf(
        VideoEntity(
            id = "downloaded-video-blue-hour-live",
            title = "蓝色时刻 (Live)",
            artist = "林屿",
            album = "蓝色时刻",
            durationMs = 246_000L,
            artworkIdentity = "downloaded-video-blue-hour-live-artwork",
            availableQualities = listOf(VideoQuality.P720, VideoQuality.P1080),
            artistRefs = listOf(ArtistRef("artist-lin-yu", "林屿")),
        ),
    )

    fun tracks(section: LocalDownloadSection): List<LocalDownloadTrack> = when (section) {
        LocalDownloadSection.Local -> localTracks
        LocalDownloadSection.Downloaded -> downloadedTracks
    }

    private fun downloadedTrack(
        id: String,
        songId: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        quality: AudioQuality,
        artworkStyle: LocalArtworkStyle,
        sizeBytes: Long,
        time: String,
        artistRef: ArtistRef? = null,
    ) = DownloadedKugouTrack(
        id = id,
        song = fakeMappedSong(
            id = songId,
            hash = "fake-$songId-hash",
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            quality = quality,
            artistRef = artistRef,
        ),
        artworkStyle = artworkStyle,
        downloadedQualityLabel = qualityLabel(quality),
        format = requireNotNull(quality.providerManagedDownloadFormat()) {
            "Provider-managed demo downloads require a requestable quality"
        },
        fileSizeLabel = "%.1f MB".format(sizeBytes / 1_000_000.0),
        downloadedTimeLabel = time,
        localLocation = "KugouConceptPad/Downloads/$songId",
        audioAssetCapability = LocalAudioAssetCapability(
            backingFileAvailability = LocalBackingFileAvailability.Available,
            sizeBytes = sizeBytes,
        ),
    )

    private fun fakeMappedSong(
        id: String,
        hash: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        quality: AudioQuality,
        artistRef: ArtistRef? = null,
    ) = Song(
        id = id,
        hash = hash,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = null,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = PlaybackAccess.Free,
        artistRef = artistRef,
    )
}

internal fun qualityLabel(quality: AudioQuality): String = when (quality) {
    AudioQuality.Standard -> "标准"
    AudioQuality.HighQuality -> "HQ"
    AudioQuality.SuperQuality -> "SQ"
    AudioQuality.HiRes -> "Hi-Res"
    AudioQuality.Unknown -> "未知"
}
