package com.wenking.samoyedmusic.feature.recent

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.core.model.VideoQuality
import java.util.Locale

enum class RecentPlaybackCategory(
    val label: String,
    val exposesSongManagement: Boolean,
) {
    Songs("歌曲", exposesSongManagement = true),
    Playlists("歌单", exposesSongManagement = false),
    Albums("专辑", exposesSongManagement = false),
    Videos("视频", exposesSongManagement = false),
}

enum class RecentPlaybackSource {
    CurrentDevicePlaybackHistory,
}

object RecentPlaybackContract {
    const val supportsClearAll: Boolean = false
    const val usesAccountListeningStatistics: Boolean = false
}

@Immutable
data class RecentSongEntry(
    val historyEntryId: String,
    val song: Song,
    val artworkIdentity: String,
)

@Immutable
data class RecentPlaylistEntry(
    val historyEntryId: String,
    val playlist: PlaylistSummary,
    val artworkIdentity: String,
)

@Immutable
data class RecentAlbumEntry(
    val id: String,
    val title: String,
    val artist: String,
    val songCount: Int,
    val artworkIdentity: String,
)

typealias RecentVideoEntry = VideoEntity

@Stable
class Stage1RecentPlaybackHistoryState(
    initialEntries: List<RecentSongEntry>,
) {
    var entries by mutableStateOf(
        initialEntries.distinctBy(RecentSongEntry::historyEntryId),
    )
        private set

    fun removeHistoryEntries(historyEntryIds: Collection<String>): Int {
        val removedIds = historyEntryIds.toSet()
        if (removedIds.isEmpty()) return 0
        val remaining = entries.filterNot { it.historyEntryId in removedIds }
        val removedCount = entries.size - remaining.size
        if (removedCount > 0) entries = remaining
        return removedCount
    }
}

fun defaultStage1RecentPlaybackHistoryState(): Stage1RecentPlaybackHistoryState =
    Stage1RecentPlaybackHistoryState(FakeRecentPlaybackData.songEntries)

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

    val playlistEntries: List<RecentPlaylistEntry> =
        FakePlaylistCatalog.recentPlaybackPlaylists.mapIndexed { index, playlist ->
            RecentPlaylistEntry(
                historyEntryId = "recent-playlist-history-%02d".format(Locale.ROOT, index + 1),
                playlist = playlist,
                artworkIdentity = "recent-playlist-artwork-%02d".format(Locale.ROOT, index + 1),
            )
        }

    val albumEntries: List<RecentAlbumEntry> = listOf(
        RecentAlbumEntry("recent-album-1989-deluxe", "1989 (Deluxe)", "Taylor Swift", 19, "recent-album-artwork-01"),
        RecentAlbumEntry("recent-album-sighing-clouds", "叹云兮", "曲肖冰", 2, "recent-album-artwork-02"),
        RecentAlbumEntry("recent-album-12-stories", "12 Stories", "岸部真明", 12, "recent-album-artwork-03"),
        RecentAlbumEntry("recent-album-everywhere", "Everywhere at the end of time", "The Caretaker", 50, "recent-album-artwork-04"),
    )

    val videoEntries: List<RecentVideoEntry> = listOf(
        recentVideo("recent-video-god-syndrome", "神经病之歌[歌词版]", "言和、洛天依", "recent-video-artwork-01", listOf(ArtistRef("artist-yan-he", "言和"), ArtistRef("artist-luo-tianyi", "洛天依")), VideoQuality.P720),
        recentVideo("recent-video-rain-live", "《那天下雨了 (Live)》", "周杰伦、林俊杰", "recent-video-artwork-02", listOf(ArtistRef("favorite-artist-jay-chou", "周杰伦"), ArtistRef("favorite-artist-jj-lin", "林俊杰")), VideoQuality.P720, VideoQuality.P1080),
        recentVideo("recent-video-light-chaser", "追光者", "岑宁儿", "recent-video-artwork-03", emptyList(), VideoQuality.P1080),
        recentVideo("recent-video-little-luck", "小幸运", "田馥甄", "recent-video-artwork-04", emptyList(), VideoQuality.P720, VideoQuality.P1080, VideoQuality.P2K),
        recentVideo("recent-video-rent", "租购", "薛之谦", "recent-video-artwork-05", listOf(ArtistRef("favorite-artist-joker-xue", "薛之谦")), VideoQuality.P720, VideoQuality.P1080),
        recentVideo("recent-video-ascended-vibrations", "Ascended Vibrations", "Alan Walker", "recent-video-artwork-06", emptyList(), VideoQuality.P1080, VideoQuality.P2K),
        recentVideo("recent-video-fairy-tale", "童话镇 (Live)", "陈一发儿", "recent-video-artwork-07", emptyList(), VideoQuality.P720),
        recentVideo("recent-video-love-heaven", "假如爱有天意", "李健", "recent-video-artwork-08", emptyList(), VideoQuality.P720, VideoQuality.P1080),
    )

    val playlistCount: Int get() = playlistEntries.size
    val albumCount: Int get() = albumEntries.size
    val videoCount: Int get() = videoEntries.size

    init {
        check(playlistEntries.map(RecentPlaylistEntry::historyEntryId).distinct().size == playlistEntries.size)
        check(albumEntries.map(RecentAlbumEntry::id).distinct().size == albumEntries.size)
        check(videoEntries.map(RecentVideoEntry::id).distinct().size == videoEntries.size)
    }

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

    private fun recentVideo(
        id: String,
        title: String,
        artist: String,
        artworkIdentity: String,
        artistRefs: List<ArtistRef>,
        vararg qualities: VideoQuality,
    ): RecentVideoEntry = VideoEntity(
        id = id,
        title = title,
        artist = artist,
        album = "最近播放 · 当前设备",
        durationMs = 0L,
        artworkIdentity = artworkIdentity,
        availableQualities = qualities.toList(),
        artistRefs = artistRefs,
    )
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
