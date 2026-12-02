package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.asKugouCatalogPlaybackEntries
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsDownloadRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsSearchRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.discover.remote.KugouDiscoverNewSongResponseParser
import com.wenking.samoyedmusic.feature.discover.remote.KugouDiscoverTodayResponseParser
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.PlayerLyrics
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.remote.KugouRemoteLyricsRepository
import com.wenking.samoyedmusic.feature.library.components.isCurrentCollectionSongRow
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import java.util.Base64
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverLyricsPlaybackTest {
    @Test
    fun capturedTodayAndNewSongFeedReachSharedLyricsWithStandardOccurrenceIdentity() = runTest {
        val today = (KugouDiscoverTodayResponseParser().parse(fixture("today")) as RemoteDataResult.Success).value
        val newSongs = (KugouDiscoverNewSongResponseParser().parse(fixture("newsong")) as RemoteDataResult.Success).value
        val heroSong = newSongs.first().song
        val screen = DiscoverLandingPresentationState.Content(emptyList(), today, emptyList(), heroSong)
        val (todayQueue, selectedIndex) = checkNotNull(discoverLandingTodayQueue(screen, 2))
        val heroQueue = checkNotNull(discoverLandingHeroSongQueue(screen, DiscoverTarget.Song(heroSong.id)))
        val todayEntry = todayQueue.asKugouCatalogPlaybackEntries(KugouBackend.STANDARD)[selectedIndex]
        val heroEntry = heroQueue.asKugouCatalogPlaybackEntries(KugouBackend.STANDARD).single()
        val listEntry = newSongs.map(DiscoverNewSongProviderItem::song)
            .asKugouCatalogPlaybackEntries(KugouBackend.STANDARD)[1]
        assertEquals(today[2], todayEntry.song)
        assertEquals(heroSong, heroEntry.song)
        assertEquals(newSongs[1].song, listEntry.song)
        assertEquals("965230849", heroEntry.remoteBinding?.nativeIdentity?.value)
        assertEquals("965230849", heroEntry.song?.providerAlbumAudioId)

        val requests = mutableListOf<Request>()
        val lyricsText = Base64.getEncoder().encodeToString("[00:01.20]Fixture lyric".toByteArray())
        val repository = KugouRemoteLyricsRepository(
            searchRequestFactory = KugouLyricsSearchRequestFactory(),
            downloadRequestFactory = KugouLyricsDownloadRequestFactory(),
            executeRequest = { request ->
                requests += request
                val body = if (request.url.encodedPath == "/v1/search") {
                    """{"status":200,"errcode":200,"candidates":[{"id":"42","accesskey":"fixture"}]}"""
                } else {
                    """{"status":200,"error_code":0,"fmt":"lrc","content":"$lyricsText"}"""
                }
                RemoteDataResult.Success(KugouHttpResponse(200, body))
            },
        )
        val playerLyrics = PlayerLyrics(repository, this)
        for (entry in listOf(todayEntry, heroEntry, listEntry)) {
            assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), entry.remoteBinding?.provenance)
            assertEquals(KugouNativeIdentityRole.ALBUM_AUDIO_ID, entry.remoteBinding?.nativeIdentity?.role)
            val song: Song = checkNotNull(entry.song)
            playerLyrics.acceptCurrentPlayback(entry)
            runCurrent()
            assertTrue(playerLyrics.state is PlayerLyricsLoadState.Content)
            val content = playerLyrics.content as LyricsContent.Timed
            assertEquals("Fixture lyric", content.lines.single().text)
            val (search, download) = requests.takeLast(2)
            assertEquals(song.providerAlbumAudioId, search.url.queryParameter("album_audio_id"))
            assertEquals(song.hash, search.url.queryParameter("hash"))
            assertEquals(song.durationMs.toString(), search.url.queryParameter("duration"))
            assertEquals("1005", search.url.queryParameter("appid"))
            assertEquals("1005", download.url.queryParameter("appid"))
        }
        assertEquals(6, requests.size)

        val lite = listOf(heroSong).asKugouCatalogPlaybackEntries(KugouBackend.LITE).single()
        val player = FakePlayerController(queue = emptyList())
        player.playQueueEntries(listOf(lite), 0)
        assertFalse(isCurrentCollectionSongRow(player.state, heroSong, 0, listOf(heroEntry)))
        player.playQueueEntries(listOf(heroEntry), 0)
        assertTrue(isCurrentCollectionSongRow(player.state, heroSong, 0, listOf(heroEntry)))
        playerLyrics.acceptCurrentPlayback(lite)
        runCurrent()
        assertEquals(listOf("3116", "3116"), requests.takeLast(2).map { it.url.queryParameter("appid") })
        val legacyEntry = PlaybackQueueEntry(song = heroSong, source = PlaybackQueueSource.RemoteCatalog)
        assertEquals(KugouBackendProvenance.UnknownLegacy, legacyEntry.remoteBinding?.provenance)
        playerLyrics.acceptCurrentPlayback(legacyEntry)
        runCurrent()
        assertTrue(playerLyrics.state is PlayerLyricsLoadState.Content)
        assertEquals("Fixture lyric", (playerLyrics.content as LyricsContent.Timed).lines.single().text)
        assertEquals(KugouBackendProvenance.UnknownLegacy, legacyEntry.remoteBinding?.provenance)
        assertEquals(10, requests.size)
        assertEquals(listOf("1005", "1005"), requests.takeLast(2).map { it.url.queryParameter("appid") })
        assertEquals(listOf("0", "0"), requests.takeLast(2).map { it.url.queryParameter("userid") })
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/discover/remote/live_$name.json")).readText()
}
