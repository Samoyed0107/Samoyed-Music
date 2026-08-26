package com.kugouconcept.pad.feature.discover

import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.core.model.Song

data class HeroRecommendation(
    val id: String,
    val category: String,
    val title: String,
    val subtitle: String,
    val artworkStyle: DiscoverArtworkStyle,
)

data class DiscoverRecommendation(
    val id: String,
    val title: String,
    val subtitle: String,
    val playCountLabel: String,
    val artworkStyle: DiscoverArtworkStyle,
)

enum class DiscoverArtworkStyle {
    Coast,
    BlueHour,
    Lotus,
    Greenhouse,
    Lounge,
    City,
    Midnight,
    Lavender,
    Mist,
}

object FakeDiscoverData {
    val heroRecommendations = listOf(
        HeroRecommendation(
            id = "hero-coast",
            category = "歌单推荐",
            title = "海风与日落漫游指南",
            subtitle = "在温柔的旋律里，找回松弛的自己",
            artworkStyle = DiscoverArtworkStyle.Coast,
        ),
        HeroRecommendation(
            id = "hero-blue-hour",
            category = "专辑推荐",
            title = "世界的尽头是温柔",
            subtitle = "房东的猫",
            artworkStyle = DiscoverArtworkStyle.BlueHour,
        ),
        HeroRecommendation(
            id = "hero-lotus",
            category = "新歌推荐",
            title = "一念花开",
            subtitle = "任素汐",
            artworkStyle = DiscoverArtworkStyle.Lotus,
        ),
    )

    private val todaySongIds = listOf(
        "song-004",
        "song-005",
        "song-003",
        "song-006",
        "song-007",
        "song-008",
    )

    val todaySongs: List<Song> = todaySongIds.map { songId ->
        checkNotNull(FakeMusicData.songs.find { it.id == songId }) {
            "Missing fake Discover song: $songId"
        }
    }

    val recommendations = listOf(
        DiscoverRecommendation(
            id = "playlist-healing",
            title = "治愈时光",
            subtitle = "温柔旋律，抚慰心灵",
            playCountLabel = "325万",
            artworkStyle = DiscoverArtworkStyle.Greenhouse,
        ),
        DiscoverRecommendation(
            id = "playlist-tavern",
            title = "民谣小酒馆",
            subtitle = "故事与酒都配晚风",
            playCountLabel = "198万",
            artworkStyle = DiscoverArtworkStyle.Lounge,
        ),
        DiscoverRecommendation(
            id = "playlist-city-pop",
            title = "City Pop 探索计划",
            subtitle = "微醺浪漫 · 都市心动",
            playCountLabel = "256万",
            artworkStyle = DiscoverArtworkStyle.City,
        ),
        DiscoverRecommendation(
            id = "playlist-night",
            title = "夜晚独处指南",
            subtitle = "在音乐里安放情绪",
            playCountLabel = "182万",
            artworkStyle = DiscoverArtworkStyle.Midnight,
        ),
        DiscoverRecommendation(
            id = "playlist-headphones",
            title = "耳机里的私藏浪漫",
            subtitle = "心动旋律 · 循环播放",
            playCountLabel = "312万",
            artworkStyle = DiscoverArtworkStyle.Lavender,
        ),
        DiscoverRecommendation(
            id = "playlist-classic",
            title = "国风古韵",
            subtitle = "穿越千年的诗意旋律",
            playCountLabel = "287万",
            artworkStyle = DiscoverArtworkStyle.Mist,
        ),
    )
}
