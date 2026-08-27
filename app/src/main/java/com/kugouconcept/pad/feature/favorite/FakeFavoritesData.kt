package com.kugouconcept.pad.feature.favorite

import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.PlaybackAccess
import com.kugouconcept.pad.core.model.Song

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
}
