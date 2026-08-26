package com.kugouconcept.pad.feature.library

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

data class UserPlaylistSummary(
    val id: String,
    val title: String,
    val songCount: Int,
    val description: String?,
    val artworkStyle: MyArtworkStyle,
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

    val playlists = listOf(
        UserPlaylistSummary(
            id = "favorite-moments",
            title = "我喜欢的音乐",
            songCount = 128,
            description = "记录你的喜好",
            artworkStyle = MyArtworkStyle.CloudDay,
        ),
        UserPlaylistSummary(
            id = "night-cycle",
            title = "夜晚循环",
            songCount = 56,
            description = "夜深人静的陪伴",
            artworkStyle = MyArtworkStyle.Moon,
        ),
        UserPlaylistSummary(
            id = "on-the-way",
            title = "通勤路上",
            songCount = 42,
            description = "轻松出行",
            artworkStyle = MyArtworkStyle.Transit,
        ),
        UserPlaylistSummary(
            id = "focus-study",
            title = "安静学习",
            songCount = 67,
            description = "专注提升",
            artworkStyle = MyArtworkStyle.Study,
        ),
        UserPlaylistSummary(
            id = "chinese-romance",
            title = "华语收藏",
            songCount = 93,
            description = "经典华语",
            artworkStyle = MyArtworkStyle.Sunset,
        ),
        UserPlaylistSummary(
            id = "light-music",
            title = "轻音乐",
            songCount = 37,
            description = "放松心情",
            artworkStyle = MyArtworkStyle.Bloom,
        ),
    )

    fun playlist(id: String?): UserPlaylistSummary? = playlists.firstOrNull { it.id == id }
}
