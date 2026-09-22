package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.feature.recent.RecentAlbumEntry

sealed interface DiscoverTarget {
    data class Song(val songId: String) : DiscoverTarget
    data class Playlist(val playlistId: String) : DiscoverTarget
    data object PlaylistRecommendations : DiscoverTarget
    data object AlbumRecommendations : DiscoverTarget
    data object NewSongRecommendations : DiscoverTarget
    data object None : DiscoverTarget
}

data class HeroRecommendation(
    val id: String,
    val category: String,
    val title: String,
    val subtitle: String,
    val artworkStyle: DiscoverArtworkStyle,
    val target: DiscoverTarget,
)

data class DiscoverRecommendation(
    val playlist: PlaylistSummary,
    val playCountLabel: String,
    val artworkStyle: DiscoverArtworkStyle,
) {
    val id: String get() = playlist.id
    val title: String get() = playlist.title
    val subtitle: String get() = playlist.description.orEmpty()
}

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
    // P7 Discover landing Hero authority: primary Hero is DiscoverEditorialContent.playlistHero.
    // Secondary local/static Hero cards are FakeDiscoverData.heroRecommendations[1] and
    // FakeDiscoverData.heroRecommendations[2]. The real remote recommendation provider/repository
    // remains separate and is not eagerly used by the Discover landing.
    val heroRecommendations = listOf(
        HeroRecommendation(
            id = "hero-legacy-playlist",
            category = "歌单演示",
            title = "旧版歌单占位",
            subtitle = "仅供 Stage-1 兼容测试",
            artworkStyle = DiscoverArtworkStyle.Greenhouse,
            target = DiscoverTarget.PlaylistRecommendations,
        ),
        HeroRecommendation(
            id = "hero-blue-hour",
            category = "专辑推荐",
            title = "世界的尽头是温柔",
            subtitle = "房东的猫",
            artworkStyle = DiscoverArtworkStyle.BlueHour,
            target = DiscoverTarget.AlbumRecommendations,
        ),
        HeroRecommendation(
            id = "hero-lotus",
            category = "新歌推荐",
            title = "一念花开",
            subtitle = "任素汐",
            artworkStyle = DiscoverArtworkStyle.Lotus,
            target = DiscoverTarget.NewSongRecommendations,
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
            playlist = requiredPlaylist("playlist-healing"),
            playCountLabel = "325万",
            artworkStyle = DiscoverArtworkStyle.Greenhouse,
        ),
        DiscoverRecommendation(
            playlist = requiredPlaylist("playlist-tavern"),
            playCountLabel = "198万",
            artworkStyle = DiscoverArtworkStyle.Lounge,
        ),
        DiscoverRecommendation(
            playlist = requiredPlaylist("playlist-city-pop"),
            playCountLabel = "256万",
            artworkStyle = DiscoverArtworkStyle.City,
        ),
        DiscoverRecommendation(
            playlist = requiredPlaylist("playlist-night"),
            playCountLabel = "182万",
            artworkStyle = DiscoverArtworkStyle.Midnight,
        ),
        DiscoverRecommendation(
            playlist = requiredPlaylist("playlist-headphones"),
            playCountLabel = "312万",
            artworkStyle = DiscoverArtworkStyle.Lavender,
        ),
        DiscoverRecommendation(
            playlist = requiredPlaylist("playlist-classic"),
            playCountLabel = "287万",
            artworkStyle = DiscoverArtworkStyle.Mist,
        ),
    )

    val moreRecommendations: List<DiscoverRecommendation> =
        FakePlaylistCatalog.discoverRecommendations.mapIndexed { index, playlist ->
            DiscoverRecommendation(
                playlist = playlist,
                playCountLabel = listOf(
                    "325万", "198万", "256万", "182万", "312万", "287万",
                    "164万", "221万", "193万", "276万", "145万", "208万",
                )[index],
                artworkStyle = DiscoverArtworkStyle.entries[index % DiscoverArtworkStyle.entries.size],
            )
        }

    val dailyRecommendationSongs: List<Song> = FakeMusicData.songs

    val playlistRecommendations: List<PlaylistSummary> =
        FakePlaylistCatalog.discoverRecommendations.take(6)

    val albumRecommendations: List<RecentAlbumEntry> =
        FakeRecentPlaybackData.albumEntries

    val newSongRecommendationSongs: List<Song> =
        FakeMusicData.songs.asReversed()

    val rankingSongsBySource: Map<RankingSource, List<Song>> = RankingSource.entries.associateWith { source ->
        val songs = FakeMusicData.songs
        val offset = source.ordinal * 2
        List(songs.size) { index -> songs[(index + offset) % songs.size] }
    }

    val recognitionMatch: RecognitionMatch by lazy {
        val artist = checkNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
        RecognitionMatch(
            song = artist.songs.first(),
            artistRef = ArtistRef(artist.id, artist.name),
        )
    }

    private fun requiredPlaylist(playlistId: String): PlaylistSummary =
        checkNotNull(FakePlaylistCatalog.playlist(playlistId)) {
            "Missing fake Discover playlist: $playlistId"
        }
}
