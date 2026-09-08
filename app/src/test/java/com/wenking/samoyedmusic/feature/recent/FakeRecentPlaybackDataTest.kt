package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeRecentPlaybackDataTest {
    @Test
    fun `fake history has stable identity and newest-first order`() {
        assertEquals(
            listOf(
                "device-history-01",
                "device-history-02",
                "device-history-03",
                "device-history-04",
                "device-history-05",
                "device-history-06",
                "device-history-07",
                "device-history-08",
            ),
            FakeRecentPlaybackData.songEntries.map(RecentSongEntry::historyEntryId),
        )
        assertEquals(
            listOf(
                "Where I Stand",
                "One Last Time",
                "日落前告别",
                "忘川彼岸",
                "Something Just Like This",
                "无人之岛",
                "回忆观影券",
                "Falling Slowly",
            ),
            FakeRecentPlaybackData.songs.map { it.title },
        )
        assertEquals(
            FakeRecentPlaybackData.songEntries.size,
            FakeRecentPlaybackData.songEntries.map(RecentSongEntry::historyEntryId).toSet().size,
        )
        assertEquals(
            FakeRecentPlaybackData.songs.size,
            FakeRecentPlaybackData.songs.map { it.id }.toSet().size,
        )
    }

    @Test
    fun `history songs are valid playable song objects`() {
        FakeRecentPlaybackData.songs.forEach { song ->
            assertTrue(song.id.isNotBlank())
            assertTrue(song.title.isNotBlank())
            assertTrue(song.artist.isNotBlank())
            assertNotNull(song.durationMs)
            assertTrue(song.durationMs!! > 0L)
            assertFalse(song.playbackAccess is PlaybackAccess.Unavailable)
        }
    }

    @Test
    fun `recent semantics stay current-device and category-based`() {
        assertEquals(
            RecentPlaybackSource.CurrentDevicePlaybackHistory,
            FakeRecentPlaybackData.source,
        )
        assertEquals(
            listOf("歌曲", "歌单", "专辑", "视频"),
            FakeRecentPlaybackData.categories.map(RecentPlaybackCategory::label),
        )
    }

    @Test
    fun `play all maps the full history queue from index zero`() {
        val request = recentPlaybackRequest(FakeRecentPlaybackData.songEntries, startIndex = 0)

        assertNotNull(request)
        assertEquals(FakeRecentPlaybackData.songs, request!!.queue)
        assertEquals(0, request.startIndex)
    }

    @Test
    fun `clicked row maps the full history queue and selected index`() {
        val selectedIndex = 5
        val request = recentPlaybackRequest(
            entries = FakeRecentPlaybackData.songEntries,
            startIndex = selectedIndex,
        )

        assertNotNull(request)
        assertEquals(FakeRecentPlaybackData.songs, request!!.queue)
        assertEquals(selectedIndex, request.startIndex)
        assertEquals(FakeRecentPlaybackData.songs[selectedIndex], request.queue[request.startIndex])
    }

    @Test
    fun `invalid playback requests do not create partial queues`() {
        assertEquals(null, recentPlaybackRequest(emptyList(), startIndex = 0))
        assertEquals(null, recentPlaybackRequest(FakeRecentPlaybackData.songEntries, startIndex = -1))
        assertEquals(
            null,
            recentPlaybackRequest(
                FakeRecentPlaybackData.songEntries,
                startIndex = FakeRecentPlaybackData.songEntries.size,
            ),
        )
    }
}
