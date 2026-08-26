package com.kugouconcept.pad.core.model

object FakePlaylistCatalog {
    val personalPlaylists = listOf(
        PlaylistSummary(
            id = "favorite-moments",
            title = "我喜欢的音乐",
            songCount = 128,
            description = "记录你的喜好",
            origin = PlaylistOrigin.PersonalLibrary,
        ),
        PlaylistSummary(
            id = "night-cycle",
            title = "夜晚循环",
            songCount = 56,
            description = "夜深人静的陪伴",
            origin = PlaylistOrigin.PersonalLibrary,
        ),
        PlaylistSummary(
            id = "on-the-way",
            title = "通勤路上",
            songCount = 42,
            description = "轻松出行",
            origin = PlaylistOrigin.PersonalLibrary,
        ),
        PlaylistSummary(
            id = "focus-study",
            title = "安静学习",
            songCount = 67,
            description = "专注提升",
            origin = PlaylistOrigin.PersonalLibrary,
        ),
        PlaylistSummary(
            id = "chinese-romance",
            title = "华语收藏",
            songCount = 93,
            description = "经典华语",
            origin = PlaylistOrigin.PersonalLibrary,
        ),
        PlaylistSummary(
            id = "light-music",
            title = "轻音乐",
            songCount = 37,
            description = "放松心情",
            origin = PlaylistOrigin.PersonalLibrary,
        ),
    )

    val discoverRecommendations = listOf(
        PlaylistSummary(
            id = "playlist-healing",
            title = "治愈时光",
            songCount = null,
            description = "温柔旋律，抚慰心灵",
            origin = PlaylistOrigin.DiscoverRecommendation,
        ),
        PlaylistSummary(
            id = "playlist-tavern",
            title = "民谣小酒馆",
            songCount = null,
            description = "故事与酒都配晚风",
            origin = PlaylistOrigin.DiscoverRecommendation,
        ),
        PlaylistSummary(
            id = "playlist-city-pop",
            title = "City Pop 探索计划",
            songCount = null,
            description = "微醺浪漫 · 都市心动",
            origin = PlaylistOrigin.DiscoverRecommendation,
        ),
        PlaylistSummary(
            id = "playlist-night",
            title = "夜晚独处指南",
            songCount = null,
            description = "在音乐里安放情绪",
            origin = PlaylistOrigin.DiscoverRecommendation,
        ),
        PlaylistSummary(
            id = "playlist-headphones",
            title = "耳机里的私藏浪漫",
            songCount = null,
            description = "心动旋律 · 循环播放",
            origin = PlaylistOrigin.DiscoverRecommendation,
        ),
        PlaylistSummary(
            id = "playlist-classic",
            title = "国风古韵",
            songCount = null,
            description = "穿越千年的诗意旋律",
            origin = PlaylistOrigin.DiscoverRecommendation,
        ),
    )

    val allPlaylists: List<PlaylistSummary> = personalPlaylists + discoverRecommendations

    init {
        check(allPlaylists.all { it.id.isNotBlank() }) { "Fake playlist IDs must not be blank" }
        check(allPlaylists.map(PlaylistSummary::id).distinct().size == allPlaylists.size) {
            "Fake playlist IDs must be globally unique"
        }
    }

    fun playlist(id: String?): PlaylistSummary? = allPlaylists.firstOrNull { it.id == id }
}
