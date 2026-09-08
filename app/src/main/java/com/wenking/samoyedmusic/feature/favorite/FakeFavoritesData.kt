package com.wenking.samoyedmusic.feature.favorite

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.core.model.VideoQuality

data class FavoriteArtist(
    val id: String,
    val name: String,
    val artworkIdentity: String,
)

data class FavoriteAlbum(
    val id: String,
    val title: String,
    val artist: String,
    val songCount: Int?,
    val artworkIdentity: String,
)

typealias FavoriteVideo = VideoEntity

object FakeFavoritesData {
    val songs: List<Song> = listOf(
        favoriteSong(
            number = 1,
            title = "Take Me Hand",
            artist = "DAISHI DANCE",
            album = "Spectacle.",
            durationMs = 270_000L,
            quality = AudioQuality.SuperQuality,
        ),
        favoriteSong(
            number = 2,
            title = "我用什么把你留住",
            artist = "福禄寿FloruitShow",
            album = "我用什么把你留住",
            durationMs = 323_000L,
            quality = AudioQuality.SuperQuality,
        ),
        favoriteSong(
            number = 3,
            title = "secret base ～君がくれたもの～",
            artist = "ZONE",
            album = "Z",
            durationMs = 311_000L,
            quality = AudioQuality.SuperQuality,
        ),
        favoriteSong(
            number = 4,
            title = "unravel",
            artist = "TK from 凛として時雨",
            album = "Fantastic Magic",
            durationMs = 238_000L,
            quality = AudioQuality.HighQuality,
        ),
        favoriteSong(
            number = 5,
            title = "仲間",
            artist = "ケツメイシ",
            album = "仲間",
            durationMs = 306_000L,
            quality = AudioQuality.SuperQuality,
        ),
        favoriteSong(
            number = 6,
            title = "Dream It Possible",
            artist = "Delacey",
            album = "Dream It Possible",
            durationMs = 204_000L,
            quality = AudioQuality.HighQuality,
        ),
        favoriteSong(
            number = 7,
            title = "Asphyxia",
            artist = "Cö shu Nie",
            album = "PURE",
            durationMs = 269_000L,
            quality = AudioQuality.SuperQuality,
        ),
        favoriteSong(
            number = 8,
            title = "Collapsing World",
            artist = "泽野弘之",
            album = "BEST OF VOCAL WORKS",
            durationMs = 286_000L,
            quality = AudioQuality.SuperQuality,
        ),
    )

    val artists: List<FavoriteArtist> = listOf(
        FavoriteArtist("favorite-artist-jay-chou", "周杰伦", "artist-jay-chou"),
        FavoriteArtist("favorite-artist-jj-lin", "林俊杰", "artist-jj-lin"),
        FavoriteArtist("favorite-artist-eason-chan", "陈奕迅", "artist-eason-chan"),
        FavoriteArtist("favorite-artist-taylor-swift", "Taylor Swift", "artist-taylor-swift"),
        FavoriteArtist("favorite-artist-joker-xue", "薛之谦", "artist-joker-xue"),
        FavoriteArtist("favorite-artist-gem", "G.E.M. 邓紫棋", "artist-gem"),
    )

    val albums: List<FavoriteAlbum> = listOf(
        FavoriteAlbum("favorite-album-fantasy", "范特西", "周杰伦", 10, "album-fantasy"),
        FavoriteAlbum("favorite-album-jay", "Jay", "周杰伦", 10, "album-jay"),
        FavoriteAlbum("favorite-album-ye-hui-mei", "叶惠美", "周杰伦", 11, "album-ye-hui-mei"),
        FavoriteAlbum("favorite-album-qi-li-xiang", "七里香", "周杰伦", 10, "album-qi-li-xiang"),
    )

    val videos: List<FavoriteVideo> = listOf(
        favoriteVideo("favorite-video-wont-cry", "说好不哭", "周杰伦", 293_000L, "video-wont-cry", listOf(ArtistRef("favorite-artist-jay-chou", "周杰伦")), VideoQuality.P720, VideoQuality.P1080, VideoQuality.P2K),
        favoriteVideo("favorite-video-bubble", "泡沫", "G.E.M. 邓紫棋", 331_000L, "video-bubble", listOf(ArtistRef("favorite-artist-gem", "G.E.M. 邓紫棋")), VideoQuality.P720, VideoQuality.P1080),
        favoriteVideo("favorite-video-sunflower", "向日葵", "小霞", 275_000L, "video-sunflower", emptyList(), VideoQuality.P720, VideoQuality.P1080, VideoQuality.P2K),
        favoriteVideo("favorite-video-lonely-warrior", "孤勇者", "陈奕迅", 282_000L, "video-lonely-warrior", listOf(ArtistRef("favorite-artist-eason-chan", "陈奕迅")), VideoQuality.P720, VideoQuality.P1080),
    )

    /** The approved package contains no Purchased catalog data; do not mirror Favorites into it. */
    val purchasedContentCounts: Map<FavoriteContentCategory, Int> =
        FavoriteContentCategory.entries.associateWith { 0 }

    init {
        check((songs.map(Song::id) + artists.map(FavoriteArtist::id) +
            albums.map(FavoriteAlbum::id) + videos.map(FavoriteVideo::id)).all(String::isNotBlank))
        check(artists.map(FavoriteArtist::id).distinct().size == artists.size)
        check(albums.map(FavoriteAlbum::id).distinct().size == albums.size)
        check(videos.map(FavoriteVideo::id).distinct().size == videos.size)
    }

    private fun favoriteSong(
        number: Int,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        quality: AudioQuality,
    ): Song = Song(
        id = "favorite-song-%02d".format(number),
        hash = "fake-favorite-hash-%02d".format(number),
        title = title,
        artist = artist,
        album = album,
        artworkUrl = null,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = PlaybackAccess.Free,
    )

    private fun favoriteVideo(
        id: String,
        title: String,
        artist: String,
        durationMs: Long,
        artworkIdentity: String,
        artistRefs: List<ArtistRef>,
        vararg qualities: VideoQuality,
    ): FavoriteVideo = VideoEntity(
        id = id,
        title = title,
        artist = artist,
        album = "收藏视频",
        durationMs = durationMs,
        artworkIdentity = artworkIdentity,
        availableQualities = qualities.toList(),
        artistRefs = artistRefs,
    )
}
