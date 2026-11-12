package com.wenking.samoyedmusic.feature.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.material3.MaterialTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistOrigin

// Preview-only data matches the production model. No fixture reaches a runtime Provider.
private fun previewPhoneSong(id: String, title: String, artist: String, durationMs: Long): Song = Song(
    id = id,
    hash = null,
    title = title,
    artist = artist,
    album = null,
    artworkUrl = null,
    durationMs = durationMs,
    quality = AudioQuality.Unknown,
    playbackAccess = PlaybackAccess.Unresolved,
)

private fun previewPhonePlaylist(
    id: String,
    title: String,
    subtitle: String,
    playCountLabel: String,
): DiscoverPlaylistRecommendation = DiscoverPlaylistRecommendation(
    playlist = PlaylistSummary(
        id = id,
        title = title,
        songCount = null,
        description = subtitle,
        origin = PlaylistOrigin.DiscoverRecommendation,
    ),
    artworkUrl = null,
    creatorName = null,
    creatorId = null,
    playCount = playCountLabel.removeSuffix("万").toLongOrNull()?.times(10_000L),
)

/**
 * Visual-only preview fixtures and phone-specific visual wrappers for PHONE_B Discover Screen.
 * Demonstrates the horizontal swipeable Hero carousel, single-column Today Recommendations,
 * 2-column For You grid, and edge-case rendering (fewer than 3 heroes, empty state).
 */
@Preview(name = "Phone B Discover - Reference 393dp", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneDiscoverScreenReferencePreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FAFC)),
        ) {
            val content = DiscoverLandingPresentationState.Content(
                heroes = listOf(
                    HeroRecommendation(
                        id = "hero-1",
                        category = "歌单推荐",
                        title = "海风与日落漫游指南",
                        subtitle = "在温柔的旋律里，找回松弛的自己",
                        artworkStyle = DiscoverArtworkStyle.Coast,
                        target = DiscoverTarget.Playlist("rec-1"),
                    ),
                    HeroRecommendation(
                        id = "hero-2",
                        category = "专辑推荐",
                        title = "世界的尽头是温柔",
                        subtitle = "房东的猫",
                        artworkStyle = DiscoverArtworkStyle.BlueHour,
                        target = DiscoverTarget.Album("album-1"),
                    ),
                    HeroRecommendation(
                        id = "hero-3",
                        category = "新歌推荐",
                        title = "白色海岸线",
                        subtitle = "北纬二十二度",
                        artworkStyle = DiscoverArtworkStyle.Lotus,
                        target = DiscoverTarget.Song("song-3"),
                    ),
                ),
                todaySongs = listOf(
                    previewPhoneSong(id = "s-1", title = "人间值得", artist = "陈鸿宇", durationMs = 277_000),
                    previewPhoneSong(id = "s-2", title = "如果可以", artist = "韦礼安", durationMs = 222_000),
                    previewPhoneSong(id = "s-3", title = "白色海岸线", artist = "北纬二十二度", durationMs = 255_000),
                ),
                recommendations = listOf(
                    previewPhonePlaylist(
                        id = "p-1",
                        title = "治愈时光",
                        subtitle = "温柔旋律，抚慰心灵",
                        playCountLabel = "325万",
                    ),
                    previewPhonePlaylist(
                        id = "p-2",
                        title = "民谣小酒馆",
                        subtitle = "故事与酒都配晚风",
                        playCountLabel = "198万",
                    ),
                    previewPhonePlaylist(
                        id = "p-3",
                        title = "City Pop 探索计划",
                        subtitle = "微醺浪漫·都市心动",
                        playCountLabel = "256万",
                    ),
                    previewPhonePlaylist(
                        id = "p-4",
                        title = "夜晚独处指南",
                        subtitle = "在音乐里安放情绪",
                        playCountLabel = "182万",
                    ),
                ),
                newSong = previewPhoneSong(id = "s-new", title = "白色海岸线", artist = "北纬二十二度", durationMs = 255_000),
            )
            DiscoverScreen(presentationState = content)
        }
    }
}

@Preview(name = "Phone B Discover - Fewer Than 3 Heroes", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneDiscoverScreenFewerHeroesPreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FAFC)),
        ) {
            val content = DiscoverLandingPresentationState.Content(
                heroes = listOf(
                    HeroRecommendation(
                        id = "hero-1",
                        category = "歌单推荐",
                        title = "海风与日落漫游指南",
                        subtitle = "在温柔的旋律里，找回松弛的自己",
                        artworkStyle = DiscoverArtworkStyle.Coast,
                        target = DiscoverTarget.Playlist("rec-1"),
                    ),
                ),
                todaySongs = listOf(
                    previewPhoneSong(id = "s-1", title = "人间值得", artist = "陈鸿宇", durationMs = 277_000),
                    previewPhoneSong(id = "s-2", title = "如果可以", artist = "韦礼安", durationMs = 222_000),
                ),
                recommendations = emptyList(),
                newSong = previewPhoneSong(id = "s-1", title = "人间值得", artist = "陈鸿宇", durationMs = 277_000),
            )
            DiscoverScreen(presentationState = content)
        }
    }
}

@Preview(name = "Phone B Discover - Narrow 360dp FontScale 1.6", widthDp = 360, heightDp = 800, fontScale = 1.6f, showBackground = true)
@Composable
fun PhoneDiscoverScreenNarrowLargeFontPreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FAFC)),
        ) {
            val content = DiscoverLandingPresentationState.Content(
                heroes = listOf(
                    HeroRecommendation(
                        id = "hero-1",
                        category = "歌单推荐",
                        title = "海风与日落漫游指南",
                        subtitle = "在温柔的旋律里，找回松弛的自己",
                        artworkStyle = DiscoverArtworkStyle.Coast,
                        target = DiscoverTarget.Playlist("rec-1"),
                    ),
                    HeroRecommendation(
                        id = "hero-2",
                        category = "专辑推荐",
                        title = "世界的尽头是温柔",
                        subtitle = "房东的猫",
                        artworkStyle = DiscoverArtworkStyle.BlueHour,
                        target = DiscoverTarget.Album("album-1"),
                    ),
                ),
                todaySongs = listOf(
                    previewPhoneSong(id = "s-1", title = "人间值得", artist = "陈鸿宇", durationMs = 277_000),
                ),
                recommendations = listOf(
                    previewPhonePlaylist(
                        id = "p-1",
                        title = "治愈时光",
                        subtitle = "温柔旋律，抚慰心灵",
                        playCountLabel = "325万",
                    ),
                    previewPhonePlaylist(
                        id = "p-2",
                        title = "民谣小酒馆",
                        subtitle = "故事与酒都配晚风",
                        playCountLabel = "198万",
                    ),
                ),
                newSong = previewPhoneSong(id = "s-1", title = "人间值得", artist = "陈鸿宇", durationMs = 277_000),
            )
            DiscoverScreen(presentationState = content)
        }
    }
}
