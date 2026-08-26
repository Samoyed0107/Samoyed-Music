package com.kugouconcept.pad.core.model

object FakeMusicData {
    val songs = listOf(
        Song(
            id = "song-001",
            hash = "fake-hash-001",
            title = "风经过的地方",
            artist = "林屿",
            album = "蓝色时刻",
            artworkUrl = null,
            durationMs = 238_000L,
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Free,
        ),
        Song(
            id = "song-002",
            hash = null,
            title = "夜航",
            artist = "周末信号",
            album = "微光电台",
            artworkUrl = null,
            durationMs = 271_000L,
            quality = AudioQuality.SuperQuality,
            playbackAccess = PlaybackAccess.VipRequired,
        ),
        Song(
            id = "song-003",
            hash = "fake-hash-003",
            title = "白色海岸线",
            artist = "北纬二十二度",
            album = null,
            artworkUrl = null,
            durationMs = 204_000L,
            quality = AudioQuality.HiRes,
            playbackAccess = PlaybackAccess.Free,
        ),
    )
}
