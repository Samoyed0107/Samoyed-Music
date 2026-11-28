package com.wenking.samoyedmusic.playback

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePublicRankSong
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumAudioHashes
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.data.remote.kugou.toPlaybackQueueEntryOrNull
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.entitydetail.liteAlbumPlaybackQueue
import com.wenking.samoyedmusic.feature.listeningrank.providerListeningRankQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderNativeLyricSeekR2Test {

    @Test
    fun standardListenRank_songNull_seeksAndPlays() {
        val entries = providerListeningRankQueue(listOf(rankEntry(KugouBackend.STANDARD)))
        assertNull(entries.single().song)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, entries.single().source)
        assertLyricSeekAndPlay(entries, 64_250L)
    }

    @Test
    fun liteListenRank_songNull_seeksAndPlays() {
        val entries = providerListeningRankQueue(listOf(rankEntry(KugouBackend.LITE)))
        assertNull(entries.single().song)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, entries.single().source)
        assertLyricSeekAndPlay(entries, 73_100L)
    }

    @Test
    fun litePublicRanking_songNull_seeksAndPlays() {
        val entry = requireNotNull(
            KugouLitePublicRankSong(
                providerAlbumAudioId = "7002",
                providerAudioId = "8002",
                providerAlbumId = "9002",
                providerHash = "CD".repeat(16),
                identityConflict = false,
                title = "Lite Public Rank Track",
                artist = "Rank Singer",
                album = null,
                artworkUrl = null,
                durationMs = 240_000L,
            ).toPlaybackQueueEntryOrNull("rank-public-1", "88", 1),
        )
        assertNull(entry.song)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, entry.source)
        assertLyricSeekAndPlay(listOf(entry), 91_500L)
    }

    @Test
    fun liteNativeAlbum_songNull_seeksAndPlays() {
        val detail = LiteAlbumDetail(
            albumId = LiteAlbumId.of(9003L),
            name = "Lite Native Album",
            publishDate = null,
            cover = null,
            sizableCover = null,
            intro = null,
            language = null,
            heat = null,
            type = null,
            quality = null,
            authorName = "Album Artist",
            exclusive = null,
            isPublish = null,
            authors = null,
            transParam = null,
        )
        val member = LiteAlbumSongMember(
            nativeAudioId = 8003L,
            nativeAlbumAudioId = 7003L,
            title = "Lite Album Track",
            artist = "Album Artist",
            authors = null,
            durationMs = 240_000L,
            hashes = LiteAlbumAudioHashes(
                main = "EF".repeat(16),
                hash128 = "EF".repeat(16),
                hash320 = null,
                hashFlac = null,
                hashHigh = null,
                hashSuper = null,
            ),
            bitrate = null,
            filesize = null,
            providerSort = null,
            copyright = null,
            audioInfo = JsonObject(),
        )
        val entries = liteAlbumPlaybackQueue(detail, listOf(member))
        assertNull(entries.single().song)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, entries.single().source)
        assertLyricSeekAndPlay(entries, 108_000L)
    }

    @Test
    fun identitylessPrivateMusicCloud_songNull_seeksAndPlays() {
        val entry = requireNotNull(
            CloudProviderItem(
                membershipId = CloudMembershipId(
                    accountIdentity = AccountIdentity(AccountProvider.KUGOU, "17"),
                    providerKvId = "kv-no-song",
                    sessionNamespace = KugouSessionNamespace.LITE,
                ),
                canonicalSong = null,
                providerHash = "12".repeat(16),
                providerStandardHash = null,
                audioId = null,
                albumAudioId = null,
                rawFlag = null,
                sizeBytes = null,
                fileName = "cloud-identityless.mp3",
                providerTitle = "Identityless Cloud",
                providerArtist = "Cloud Artist",
                providerDurationMs = 240_000L,
            ).toCloudPlaybackQueueEntryOrNull(),
        )
        assertNull(entry.song)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, entry.source)
        assertLyricSeekAndPlay(listOf(entry), 52_000L)
    }

    @Test
    fun ordinaryCatalogSong_seeksAndPlays_andNegativePositionClampsToZero() {
        val song = FakeMusicData.songs.first()
        val entry = PlaybackQueueEntry(song = song, source = PlaybackQueueSource.RemoteCatalog)
        assertLyricSeekAndPlay(listOf(entry), 44_000L)

        val commands = mutableListOf<String>()
        val controller = RecordingSurfaceController(listOf(entry), commands)
        controller.playFromLyric(-500L)
        assertEquals(listOf("seek:0", "play"), commands)
    }

    @Test
    fun emptyQueue_currentOccurrenceNull_isSafeNoOp() {
        val commands = mutableListOf<String>()
        val controller = RecordingSurfaceController(emptyList(), commands)
        controller.playFromLyric(30_000L)
        assertTrue(commands.isEmpty())
        assertNull(controller.state.currentOccurrence)
        assertFalse(controller.state.isPlaying)
    }

    private fun assertLyricSeekAndPlay(entries: List<PlaybackQueueEntry>, targetMs: Long) {
        val fake = FakePlayerController(emptyList())
        fake.playQueueEntries(entries, 0)
        fake.seekTo(5_000L)
        fake.pause()
        assertFalse(fake.state.isPlaying)
        fake.playFromLyric(targetMs)
        assertEquals(targetMs, fake.state.positionMs)
        assertTrue(fake.state.isPlaying)

        // Already playing must NOT pause on lyric ▶
        fake.playFromLyric(targetMs + 10_000L)
        assertEquals(targetMs + 10_000L, fake.state.positionMs)
        assertTrue(fake.state.isPlaying)

        // Production command router surface records exact seek(target) then play() order
        val commands = mutableListOf<String>()
        val routed = RecordingSurfaceController(entries, commands)
        routed.playFromLyric(targetMs)
        assertEquals(listOf("seek:$targetMs", "play"), commands)
    }

    private fun rankEntry(backend: KugouBackend) = ListeningRankEntry(
        ordinal = 1,
        title = "Rank Track ${backend.name}",
        artist = "Artist",
        album = "Album",
        durationMs = 240_000L,
        hash = "AB".repeat(16),
        quality = AudioQuality.Standard,
        artworkUrl = null,
        providerAlbumAudioId = "7001",
        providerAudioId = "8001",
        providerAlbumId = "9001",
        canonicalSong = null,
        backend = backend,
    )

    private class RecordingSurfaceController(
        entries: List<PlaybackQueueEntry>,
        private val commands: MutableList<String>,
    ) : PlayerController {
        override var state: PlayerUiState = emptyPlaybackControllerState().copy(
            queueEntries = entries,
            currentQueueIndex = if (entries.isEmpty()) -1 else 0,
            isPlaying = false,
            positionMs = 0L,
            durationMs = entries.firstOrNull()?.presentation?.durationMs ?: 0L,
            bufferedPositionMs = 0L,
            playbackMode = PlaybackMode.Sequential,
            playbackPhase = if (entries.isEmpty()) PlaybackPhase.Idle else PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = false,
            hasNext = false,
            queueProjection = entries.mapNotNull(PlaybackQueueEntry::song),
        )
            private set

        private val router = PlaybackControllerCommandRouter(
            stateProvider = { state },
            surface = object : PlaybackControllerCommandSurface {
                override fun play(): Boolean {
                    commands += "play"
                    state = state.copy(isPlaying = true)
                    return true
                }

                override fun pause(): Boolean {
                    commands += "pause"
                    state = state.copy(isPlaying = false)
                    return true
                }

                override fun seekTo(positionMs: Long): Boolean {
                    commands += "seek:$positionMs"
                    state = state.copy(positionMs = positionMs)
                    return true
                }

                override fun next(): Boolean = false
                override fun previous(): Boolean = false
                override fun sendDomainCommand(
                    command: PlaybackControllerDomainCommand,
                    onResult: (Boolean) -> Unit,
                ): Boolean = false
            },
            onRejected = { commands += "rejected:$it" },
        )

        override fun play() = router.play()
        override fun pause() = router.pause()
        override fun togglePlayPause() = router.togglePlayPause()
        override fun playQueue(songs: List<Song>, startIndex: Int) = router.playQueue(songs, startIndex)
        override fun playQueueFromSource(songs: List<Song>, startIndex: Int, source: PlaybackQueueSource) =
            router.playQueueFromSource(songs, startIndex, source)
        override fun playQueueEntries(entries: List<PlaybackQueueEntry>, startIndex: Int) =
            router.playQueueEntries(entries, startIndex)
        override fun enqueueNext(songs: List<Song>) = router.enqueueNext(songs)
        override fun enqueueNextFromSource(songs: List<Song>, source: PlaybackQueueSource) =
            router.enqueueNextFromSource(songs, source)
        override fun enqueueNextEntries(entries: List<PlaybackQueueEntry>) = router.enqueueNextEntries(entries)
        override fun playQueueIndex(index: Int) = router.playQueueIndex(index)
        override fun playQueueOccurrence(occurrenceId: PlaybackQueueEntryId) = router.playQueueOccurrence(occurrenceId)
        override fun removeQueueItem(index: Int) = router.removeQueueItem(index)
        override fun clearQueue() = router.clearQueue()
        override fun moveQueueItem(fromIndex: Int, toIndex: Int) = router.moveQueueItem(fromIndex, toIndex)
        override fun seekTo(positionMs: Long) = router.seekTo(positionMs)
        override fun playPrevious() = router.previous()
        override fun playNext() = router.next()
        override fun onCurrentItemEnded() = router.onCurrentItemEnded()
        override fun setPlaybackMode(mode: PlaybackMode) = router.setPlaybackMode(mode)
        override fun cyclePlaybackMode() = router.cyclePlaybackMode()
        override fun requestPlaybackQuality(occurrenceId: PlaybackQueueEntryId, requestedQuality: AudioQuality) =
            router.requestPlaybackQuality(occurrenceId, requestedQuality)
    }
}
