package com.wenking.samoyedmusic.feature.library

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
    // True count for compact My display; preserve legacy countLabel semantics elsewhere.
    val numericCount: Int?,
    val source: MyMusicSource,
    val artworkStyle: MyArtworkStyle,
)

data class MyMusicSummaryProjection(
    val favoriteSongCount: Int?,
    val recentSongCount: Int,
    val localTrackCount: Int,
    val cloudUploadedCount: Int?,
    /** Up to three top-of-list, authority-scoped real Song artwork models per category. */
    val artworkUrlsBySource: Map<MyMusicSource, List<String?>> = emptyMap(),
) {
    init {
        require(favoriteSongCount == null || favoriteSongCount >= 0)
        require(recentSongCount >= 0)
        require(localTrackCount >= 0)
        require(cloudUploadedCount == null || cloudUploadedCount >= 0)
    }

    val entries: List<MyMusicEntry> = listOf(
        MyMusicEntry(
            id = "favorites",
            title = "收藏",
            countLabel = favoriteSongCount?.let { "${it}首" } ?: "—",
            numericCount = favoriteSongCount,
            source = MyMusicSource.AccountCollection,
            artworkStyle = MyArtworkStyle.CloudDay,
        ),
        MyMusicEntry(
            id = "recent",
            title = "最近",
            countLabel = "本设备 · ${recentSongCount}首",
            numericCount = recentSongCount,
            source = MyMusicSource.DevicePlaybackHistory,
            artworkStyle = MyArtworkStyle.Sunset,
        ),
        MyMusicEntry(
            id = "local",
            title = "本地",
            countLabel = "本设备 · ${localTrackCount}首",
            numericCount = localTrackCount,
            source = MyMusicSource.DeviceLocalMedia,
            artworkStyle = MyArtworkStyle.Glacier,
        ),
        MyMusicEntry(
            id = "cloud",
            title = "云盘",
            countLabel = cloudUploadedCount?.let { "${it}首" } ?: "—",
            numericCount = cloudUploadedCount,
            source = MyMusicSource.AccountPrivateCloud,
            artworkStyle = MyArtworkStyle.Sky,
        ),
    )
}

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

    val listeningRank = ListeningRankSummary(
        title = "我的听歌排行",
        summary = "", // Secondary promotional time hint intentionally hidden on My.
    )

    private val playlistArtworkStyles = mapOf(
        "favorite-moments" to MyArtworkStyle.CloudDay,
        "night-cycle" to MyArtworkStyle.Moon,
        "on-the-way" to MyArtworkStyle.Transit,
        "focus-study" to MyArtworkStyle.Study,
        "chinese-romance" to MyArtworkStyle.Sunset,
        "light-music" to MyArtworkStyle.Bloom,
    )

    fun playlistArtworkStyle(playlistId: String): MyArtworkStyle =
        playlistArtworkStyles[playlistId]
            ?: MyArtworkStyle.entries[(playlistId.hashCode() and Int.MAX_VALUE) % MyArtworkStyle.entries.size]
}
