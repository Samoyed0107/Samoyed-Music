package com.kugouconcept.pad.feature.recent

import androidx.compose.runtime.Immutable
import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.PlaybackAccess
import com.kugouconcept.pad.core.model.Song
import java.util.Locale

enum class RecentPlaybackCategory(val label: String) {
    Songs("歌曲"),
    Playlists("歌单"),
    Albums("专辑"),
    Videos("视频"),
}

enum class RecentPlaybackSource {
    CurrentDevicePlaybackHistory,
}

@Immutable
data class RecentSongEntry(
    val historyEntryId: String,
    val song: Song,
    val artworkIdentity: String,
)

object FakeRecentPlaybackData {
    const val pageTitle = "最近播放"
    const val emptySongsTitle = "暂无最近播放"
    const val emptySongsMessage = "播放过的歌曲会出现在这里"

    val source = RecentPlaybackSource.CurrentDevicePlaybackHistory
    val categories = RecentPlaybackCategory.entries

    val songEntries = listOf(
        entry(
            index = 1,
            title = "Where I Stand",
            artist = "Mia Wray",
            album = "Where I Stand",
            durationMs = 270_000L,
            quality = AudioQuality.SuperQuality,
        ),
        entry(
            index = 2,
            title = "One Last Time",
            artist = "Ariana Grande",
            album = "My Everything",
            durationMs = 227_000L,
            quality = AudioQuality.HighQuality,
        ),
        entry(
            index = 3,
            title = "日落前告别",
            artist = "颜人中",
            album = "日落前告别",
            durationMs = 272_000L,
            quality = AudioQuality.SuperQuality,
        ),
        entry(
            index = 4,
            title = "忘川彼岸",
            artist = "零一九零贰",
            album = "忘川彼岸",
            durationMs = 238_000L,
            quality = AudioQuality.HiRes,
        ),
        entry(
            index = 5,
            title = "Something Just Like This",
            artist = "The Chainsmokers & Coldplay",
            album = "Memories...Do Not Open",
            durationMs = 247_000L,
            quality = AudioQuality.SuperQuality,
        ),
        entry(
            index = 6,
            title = "无人之岛",
            artist = "任然",
            album = "没有发生的爱情",
            durationMs = 285_000L,
            quality = AudioQuality.HighQuality,
        ),
        entry(
            index = 7,
            title = "回忆观影券",
            artist = "李俊佑",
            album = "回忆观影券",
            durationMs = 256_000L,
            quality = AudioQuality.SuperQuality,
        ),
        entry(
            index = 8,
            title = "Falling Slowly",
            artist = "Glen Hansard & Marketa Irglova",
            album = "Once",
            durationMs = 245_000L,
            quality = AudioQuality.HighQuality,
        ),
    )

    val songs: List<Song> = songEntries.map(RecentSongEntry::song)

    private fun entry(
        index: Int,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        quality: AudioQuality,
    ): RecentSongEntry {
        val stableIndex = "%02d".format(Locale.ROOT, index)
        return RecentSongEntry(
            historyEntryId = "device-history-$stableIndex",
            artworkIdentity = "recent-artwork-$stableIndex",
            song = Song(
                id = "recent-song-$stableIndex",
                hash = "fake-recent-hash-$stableIndex",
                title = title,
                artist = artist,
                album = album,
                artworkUrl = null,
                durationMs = durationMs,
                quality = quality,
                playbackAccess = PlaybackAccess.Free,
            ),
        )
    }
}

internal data class RecentPlaybackRequest(
    val queue: List<Song>,
    val startIndex: Int,
)

internal fun recentPlaybackRequest(
    entries: List<RecentSongEntry>,
    startIndex: Int,
): RecentPlaybackRequest? {
    if (entries.isEmpty() || startIndex !in entries.indices) return null
    return RecentPlaybackRequest(
        queue = entries.map(RecentSongEntry::song),
        startIndex = startIndex,
    )
}
