package com.kugouconcept.pad.feature.library

import com.kugouconcept.pad.core.model.FakePlaylistCatalog

data class MyIdentity(
    val nickname: String,
    val levelLabel: String,
    val vipLabel: String,
)

enum class MyMusicSource {
    AccountCollection,
    DevicePlaybackHistory,
    DeviceLocalMedia,
    AccountPrivateCloud,
}

enum class MyArtworkStyle {
    CloudDay,
    Sunset,
    Glacier,
    Sky,
    Moon,
    Transit,
    Study,
    Bloom,
}

data class MyMusicEntry(
    val id: String,
    val title: String,
    val countLabel: String,
    val source: MyMusicSource,
    val artworkStyle: MyArtworkStyle,
)

data class ListeningRankSummary(
    val title: String,
    val summary: String,
)

object FakeMyData {
    val identity = MyIdentity(
        nickname = "夜雨听风",
        levelLabel = "Lv.6",
        vipLabel = "VIP",
    )

    val musicEntries = listOf(
        MyMusicEntry(
            id = "favorites",
            title = "收藏",
            countLabel = "128首",
            source = MyMusicSource.AccountCollection,
            artworkStyle = MyArtworkStyle.CloudDay,
        ),
        MyMusicEntry(
            id = "recent",
            title = "最近",
            countLabel = "本设备 · 246首",
            source = MyMusicSource.DevicePlaybackHistory,
            artworkStyle = MyArtworkStyle.Sunset,
        ),
        MyMusicEntry(
            id = "local",
            title = "本地",
            countLabel = "本设备 · 86首",
            source = MyMusicSource.DeviceLocalMedia,
            artworkStyle = MyArtworkStyle.Glacier,
        ),
        MyMusicEntry(
            id = "cloud",
            title = "云盘",
            countLabel = "42首",
            source = MyMusicSource.AccountPrivateCloud,
            artworkStyle = MyArtworkStyle.Sky,
        ),
    )

    val listeningRank = ListeningRankSummary(
        title = "听歌排行",
        summary = "最近7天听了 36 首 · 查看全部时间统计",
    )

    val playlists = FakePlaylistCatalog.personalPlaylists

    private val playlistArtworkStyles = mapOf(
        "favorite-moments" to MyArtworkStyle.CloudDay,
        "night-cycle" to MyArtworkStyle.Moon,
        "on-the-way" to MyArtworkStyle.Transit,
        "focus-study" to MyArtworkStyle.Study,
        "chinese-romance" to MyArtworkStyle.Sunset,
        "light-music" to MyArtworkStyle.Bloom,
    )

    fun playlistArtworkStyle(playlistId: String): MyArtworkStyle =
        playlistArtworkStyles.getValue(playlistId)
}
