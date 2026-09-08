package com.wenking.samoyedmusic.core.model

object FakePlaylistCatalog {
    val personalPlaylists = listOf(
        PlaylistSummary(
            id = "favorite-moments",
            title = "我喜欢的音乐",
            songCount = 128,
            description = "记录你的喜好",
            origin = PlaylistOrigin.PersonalLibrary,
            writeOwnership = PlaylistWriteOwnership.OwnedWritable,
        ),
        PlaylistSummary(
            id = "night-cycle",
            title = "夜晚循环",
            songCount = 56,
            description = "夜深人静的陪伴",
            origin = PlaylistOrigin.PersonalLibrary,
            writeOwnership = PlaylistWriteOwnership.OwnedWritable,
        ),
        PlaylistSummary(
            id = "on-the-way",
            title = "通勤路上",
            songCount = 42,
            description = "轻松出行",
            origin = PlaylistOrigin.PersonalLibrary,
            writeOwnership = PlaylistWriteOwnership.OwnedWritable,
        ),
        PlaylistSummary(
            id = "focus-study",
            title = "安静学习",
            songCount = 67,
            description = "专注提升",
            origin = PlaylistOrigin.PersonalLibrary,
            writeOwnership = PlaylistWriteOwnership.OwnedWritable,
        ),
        PlaylistSummary(
            id = "chinese-romance",
            title = "华语收藏",
            songCount = 93,
            description = "经典华语",
            origin = PlaylistOrigin.PersonalLibrary,
            writeOwnership = PlaylistWriteOwnership.OwnedWritable,
        ),
        PlaylistSummary(
            id = "light-music",
            title = "轻音乐",
            songCount = 37,
            description = "放松心情",
            origin = PlaylistOrigin.PersonalLibrary,
            writeOwnership = PlaylistWriteOwnership.OwnedWritable,
        ),
    )

    val discoverRecommendations = listOf(
        PlaylistSummary(
            id = "playlist-healing",
            title = "治愈时光",
            songCount = null,
            description = "温柔旋律，抚慰心灵",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-tavern",
            title = "民谣小酒馆",
            songCount = null,
            description = "故事与酒都配晚风",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-city-pop",
            title = "City Pop 探索计划",
            songCount = null,
            description = "微醺浪漫 · 都市心动",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-night",
            title = "夜晚独处指南",
            songCount = null,
            description = "在音乐里安放情绪",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-headphones",
            title = "耳机里的私藏浪漫",
            songCount = null,
            description = "心动旋律 · 循环播放",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-classic",
            title = "国风古韵",
            songCount = null,
            description = "穿越千年的诗意旋律",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-morning-light",
            title = "晨光慢慢醒来",
            songCount = null,
            description = "清晨微风与轻盈旋律",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-rain-window",
            title = "雨落窗边",
            songCount = null,
            description = "适合雨天独处的安静歌单",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-weekend-drive",
            title = "周末公路旅行",
            songCount = null,
            description = "沿着海岸线一路向前",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-soft-electronic",
            title = "柔光电子漫游",
            songCount = null,
            description = "克制节拍与朦胧合成器",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-old-movie",
            title = "旧电影留声机",
            songCount = null,
            description = "把经典旋律放回温暖时光",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        PlaylistSummary(
            id = "playlist-starlight-reading",
            title = "星光阅读时刻",
            songCount = null,
            description = "陪你读完下一页的轻音乐",
            origin = PlaylistOrigin.DiscoverRecommendation,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
    )

    val searchResultPlaylists = listOf(
        PlaylistSummary(
            id = "search-playlist-where-i-stand-01",
            title = "超级好听的英文歌曲",
            songCount = 128,
            description = "精选耐听英文流行旋律",
            origin = PlaylistOrigin.SearchResults,
        ),
        PlaylistSummary(
            id = "search-playlist-where-i-stand-02",
            title = "欧美 R&B 女声精选",
            songCount = 96,
            description = "细腻女声与松弛节奏",
            origin = PlaylistOrigin.SearchResults,
        ),
        PlaylistSummary(
            id = "search-playlist-where-i-stand-03",
            title = "无前奏女嗓，一秒倾心",
            songCount = 74,
            description = "开口即入心的女声收藏",
            origin = PlaylistOrigin.SearchResults,
        ),
        PlaylistSummary(
            id = "search-playlist-where-i-stand-04",
            title = "欧美经典 R&B 精选",
            songCount = 102,
            description = "跨越年代的节奏蓝调经典",
            origin = PlaylistOrigin.SearchResults,
        ),
        PlaylistSummary(
            id = "search-playlist-where-i-stand-05",
            title = "夜晚氛围 R&B",
            songCount = 85,
            description = "适合深夜独处的温柔律动",
            origin = PlaylistOrigin.SearchResults,
        ),
        PlaylistSummary(
            id = "search-playlist-where-i-stand-06",
            title = "治愈系英文歌",
            songCount = 93,
            description = "云层与海风般的舒缓旋律",
            origin = PlaylistOrigin.SearchResults,
        ),
        PlaylistSummary(
            id = "search-playlist-where-i-stand-07",
            title = "耳机里的私藏旋律",
            songCount = 88,
            description = "值得反复聆听的小众收藏",
            origin = PlaylistOrigin.SearchResults,
        ),
        PlaylistSummary(
            id = "search-playlist-where-i-stand-08",
            title = "深夜慢歌精选",
            songCount = 75,
            description = "让夜色慢下来的安静歌单",
            origin = PlaylistOrigin.SearchResults,
        ),
    )

    val recentPlaybackPlaylists = listOf(
        PlaylistSummary(
            id = "recent-playlist-chinese",
            title = "华语",
            songCount = 265,
            description = "哈哈哈哈哈哈哈",
            origin = PlaylistOrigin.RecentPlayback,
        ),
        PlaylistSummary(
            id = "recent-playlist-absolute-music",
            title = "absolute music",
            songCount = 312,
            description = "Kugou",
            origin = PlaylistOrigin.RecentPlayback,
        ),
        PlaylistSummary(
            id = "recent-playlist-japanese",
            title = "日语歌曲",
            songCount = 198,
            description = "柚子茶",
            origin = PlaylistOrigin.RecentPlayback,
        ),
        PlaylistSummary(
            id = "recent-playlist-electronic",
            title = "Electronic music",
            songCount = 276,
            description = "Alan Walker",
            origin = PlaylistOrigin.RecentPlayback,
        ),
        PlaylistSummary(
            id = "recent-playlist-favorites",
            title = "我喜欢",
            songCount = 156,
            description = "我的收藏",
            origin = PlaylistOrigin.RecentPlayback,
        ),
        PlaylistSummary(
            id = "recent-playlist-animenzzz",
            title = "Animenzzz",
            songCount = 214,
            description = "Animenzzz",
            origin = PlaylistOrigin.RecentPlayback,
        ),
        PlaylistSummary(
            id = "recent-playlist-clannad",
            title = "clannad 团子大家族",
            songCount = 103,
            description = "clannad",
            origin = PlaylistOrigin.RecentPlayback,
        ),
    )

    val allPlaylists: List<PlaylistSummary> =
        personalPlaylists + discoverRecommendations + searchResultPlaylists + recentPlaybackPlaylists

    init {
        check(allPlaylists.all { it.id.isNotBlank() }) { "Fake playlist IDs must not be blank" }
        check(allPlaylists.map(PlaylistSummary::id).distinct().size == allPlaylists.size) {
            "Fake playlist IDs must be globally unique"
        }
    }

    fun playlist(id: String?): PlaylistSummary? = allPlaylists.firstOrNull { it.id == id }
}
