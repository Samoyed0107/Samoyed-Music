package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.search.SearchResultCategory
import com.wenking.samoyedmusic.playback.FakePlayerController
import androidx.compose.ui.text.LinkAnnotation
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistNavigationClosureTest {
    @Test
    fun singleCanonicalArtistEnablesExactExistingArtistDetailRoute() {
        val artist = canonicalArtist("3520", "周杰伦")
        val song = remoteSong("32100650", "测试歌曲", "周杰伦", artist)

        val target = standardPlayerArtistTarget(song)
        val route = AppDestination.ArtistDetail.routeFor(requireNotNull(target).id)

        assertSame(artist, target)
        assertEquals(artist.id, AppDestination.ArtistDetail.artistIdFromRoute(route))
    }

    @Test
    fun missingLocalAmbiguousAndDisplayNameOnlySongsCannotFabricateArtistTarget() {
        val missing = remoteSong("32100651", "无结构歌手", "周杰伦", artistRef = null)
        val local = Song(
            id = "local_mediastore_v1:external_primary:42",
            hash = null,
            title = "本地歌曲",
            artist = "周杰伦",
            album = null,
            artworkUrl = null,
            durationMs = 180_000L,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Free,
            artistRef = null,
        )
        val ambiguous = remoteSong("32100652", "合唱曲", "歌手甲、歌手乙", artistRef = null)
        val displayNameIdentity = remoteSong(
            "32100653",
            "显示名不能成为身份",
            "周杰伦",
            ArtistRef(id = "周杰伦", name = "周杰伦"),
        )
        val wrongKind = remoteSong(
            "32100654",
            "错误实体类型",
            "周杰伦",
            ArtistRef(
                id = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song,
                    "3520",
                ).canonicalId(),
                name = "周杰伦",
            ),
        )

        listOf(missing, local, ambiguous, displayNameIdentity, wrongKind).forEach { song ->
            assertNull(standardPlayerArtistTarget(song))
        }
    }

    @Test
    fun managedDownloadPreservesEligibleRemoteArtistWhilePureLocalRemainsIneligible() {
        val artist = canonicalArtist("3520", "周杰伦")
        val remote = remoteSong("32100655", "已下载远端歌曲", "周杰伦", artist)
        val managed = DownloadedKugouTrack(
            id = "managed-download:${remote.id}",
            song = remote,
            artworkStyle = LocalArtworkStyle.BlueHour,
            downloadedQualityLabel = "HQ",
            format = "MP3",
            fileSizeLabel = null,
            downloadedTimeLabel = "刚刚",
            localLocation = null,
        )

        assertSame(remote, managed.asPlaybackSong())
        assertSame(artist, standardPlayerArtistTarget(managed.asPlaybackSong()))

        val pureLocal = Song(
            id = "local_mediastore_v1:external_primary:43",
            hash = null,
            title = "纯本地",
            artist = "周杰伦",
            album = "本地专辑",
            artworkUrl = null,
            durationMs = 200_000L,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Free,
        )
        assertNull(standardPlayerArtistTarget(pureLocal))
    }

    @Test
    fun resolvingArtistNavigationDoesNotMutatePlaybackDomainState() {
        val artist = canonicalArtist("3520", "周杰伦")
        val queue = listOf(
            remoteSong("32100656", "当前歌曲", "周杰伦", artist),
            remoteSong("32100657", "下一首", "另一位歌手", canonicalArtist("100", "另一位歌手")),
        )
        val player = FakePlayerController(
            queue = queue,
            initialQueueIndex = 0,
            initialPositionMs = 91_000L,
            initiallyPlaying = true,
        )
        val before = player.state

        val target = requireNotNull(standardPlayerArtistTarget(requireNotNull(player.state.currentSong)))
        val route = AppDestination.ArtistDetail.routeFor(target.id)

        assertEquals(target.id, AppDestination.ArtistDetail.artistIdFromRoute(route))
        assertEquals(before, player.state)
        assertSame(before.queue, player.state.queue)
        assertSame(before.currentSong, player.state.currentSong)
    }

    @Test
    fun artistLinkCoversOnlyArtistSubstringAndLeavesAlbumPassive() {
        val artist = canonicalArtist("3520", "周杰伦")
        val song = remoteSong("32100658", "链接边界", "周杰伦", artist)
        var clickedArtist: ArtistRef? = null

        val text = standardPlayerArtistAlbumText(song, artist) { clickedArtist = it }

        assertEquals("周杰伦  ·  测试专辑", text.text)
        val links = text.getLinkAnnotations(0, text.length)
        assertEquals(1, links.size)
        val link = links.single()
        assertEquals(0, link.start)
        assertEquals(song.artist.length, link.end)
        assertFalse(text.hasLinkAnnotations(song.artist.length, text.length))
        assertTrue(link.item is LinkAnnotation.Clickable)
        requireNotNull(link.item.linkInteractionListener).onClick(link.item)
        assertSame(artist, clickedArtist)

        val passive = standardPlayerArtistAlbumText(song, artistTarget = null) { clickedArtist = it }
        assertEquals(text.text, passive.text)
        assertFalse(passive.hasLinkAnnotations(0, passive.length))
    }

    @Test
    fun productionWiringUsesOnlyCanonicalMetadataNoLookupAndNoSecondArtistDestinationOrSearchTab() {
        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val destinations = File("src/main/java/com/wenking/samoyedmusic/core/navigation/AppDestination.kt").readText()

        assertTrue(standard.contains("val artistTarget = standardPlayerArtistTarget(song)"))
        assertTrue(standard.contains("onArtistClick(artistTarget)"))
        assertTrue(standard.contains("RemoteCatalogRef.parseCanonicalId(artistRef.id)"))
        assertTrue(nav.contains("AppDestination.ArtistDetail.routeFor(artistRef.id)"))
        listOf(
            "KugouArtistDetailRequestFactory",
            "KugouArtistSongsRequestFactory",
            "RemoteArtistStateOwner",
            "ArtistRepository",
            "searchArtist",
            "resolveArtistName",
        ).forEach { forbidden ->
            assertFalse(standard.contains(forbidden))
        }
        assertEquals(1, Regex("data object ArtistDetail").findAll(destinations).count())
        assertEquals(
            listOf("Songs", "Videos", "Albums", "Playlists"),
            SearchResultCategory.entries.map { it.name },
        )
    }

    private fun canonicalArtist(nativeId: String, name: String) = ArtistRef(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Artist,
            nativeId,
        ).canonicalId(),
        name = name,
    )

    private fun remoteSong(
        nativeId: String,
        title: String,
        artist: String,
        artistRef: ArtistRef?,
    ) = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = title,
        artist = artist,
        album = "测试专辑",
        artworkUrl = null,
        durationMs = 240_000L,
        quality = AudioQuality.HighQuality,
        playbackAccess = PlaybackAccess.Free,
        artistRef = artistRef,
    )
}
