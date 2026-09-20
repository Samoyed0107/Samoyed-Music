package com.wenking.samoyedmusic.feature.discover

object DiscoverEditorialContent {
    const val PLAYLIST_HERO_ACTION = "打开歌单推荐"

    val playlistHero = HeroRecommendation(
        id = "editorial-playlist-coast",
        category = "歌单推荐",
        title = "海风与日落漫游指南",
        subtitle = "在温柔的旋律里，找回松弛的自己",
        artworkStyle = DiscoverArtworkStyle.Coast,
        target = DiscoverTarget.PlaylistRecommendations,
    )
}
