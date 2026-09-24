package com.wenking.samoyedmusic.feature.discover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoverTargetTest {
    @Test
    fun heroActionContentDescription_followsTypedTarget() {
        assertEquals(
            "播放海风与日落漫游指南",
            heroActionContentDescription(
                target = DiscoverTarget.Song("song-001"),
                title = "海风与日落漫游指南",
            ),
        )
        assertEquals(
            "打开歌单海风与日落漫游指南",
            heroActionContentDescription(
                target = DiscoverTarget.Playlist("playlist-healing"),
                title = "海风与日落漫游指南",
            ),
        )
        assertEquals("打开专辑真实专辑", heroActionContentDescription(DiscoverTarget.Album("kugou:album:7"), "真实专辑"))
        assertEquals("打开歌单推荐", heroActionContentDescription(DiscoverTarget.PlaylistRecommendations, "忽略"))
        assertEquals("打开专辑推荐", heroActionContentDescription(DiscoverTarget.AlbumRecommendations, "忽略"))
        assertEquals("打开新歌推荐", heroActionContentDescription(DiscoverTarget.NewSongRecommendations, "忽略"))
        assertNull(
            heroActionContentDescription(
                target = DiscoverTarget.None,
                title = "海风与日落漫游指南",
            ),
        )
    }
}
