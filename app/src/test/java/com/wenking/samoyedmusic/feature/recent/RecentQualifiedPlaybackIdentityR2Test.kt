package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.feature.comments.resolveCommentsTarget
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackRecentContext
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentQualifiedPlaybackIdentityR2Test {
    @Test
    fun sameNumericDifferentNativeRolesReplayInBothDirections() {
        val song = remoteSong("123", "123")
        val mix = currentRemote(song, binding(KugouBackend.STANDARD, KugouNativeIdentityRole.MIX_SONG_ID, "123"))
        val album = currentRemote(song, binding(KugouBackend.STANDARD, KugouNativeIdentityRole.ALBUM_AUDIO_ID, "123"))
        val mixRecent = recentRemote(song, binding(KugouBackend.STANDARD, KugouNativeIdentityRole.MIX_SONG_ID, "123"))
        val albumRecent = recentRemote(song, binding(KugouBackend.STANDARD, KugouNativeIdentityRole.ALBUM_AUDIO_ID, "123"))

        assertFalse(selectsCurrentRecentPlayback(mix, albumRecent))
        assertFalse(selectsCurrentRecentPlayback(album, mixRecent))
    }

    @Test
    fun exactQualifiedRemoteOccurrenceKeepsPlayPauseButBackendMismatchReplays() {
        val song = remoteSong("123", "123")
        val standard = binding(KugouBackend.STANDARD, KugouNativeIdentityRole.MIX_SONG_ID, "123")
        val lite = binding(KugouBackend.LITE, KugouNativeIdentityRole.MIX_SONG_ID, "123")
        val current = currentRemote(song, standard)

        assertTrue(selectsCurrentRecentPlayback(current, recentRemote(song, standard)))
        assertFalse(selectsCurrentRecentPlayback(current, recentRemote(song, lite)))
    }

    @Test
    fun sameLocalMediaStoreAssetKeepsPlayPause() {
        val asset = MediaStoreAssetKey("external", 42L)
        val song = localSong("local-42")
        val current = PlaybackQueueEntry(
            song = song,
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external/audio/media/42"),
            recentContext = PlaybackRecentContext(localMediaStoreAssetKey = asset),
        )
        val recent = ProductionRecentSongEntry(
            key = "local:42",
            song = song,
            localAssetKey = asset,
            lastPlayedSequence = 1L,
        )
        assertTrue(selectsCurrentRecentPlayback(current, recent))
    }

    @Test
    fun managedAndUnknownLegacyEvidenceNeverBorrowCanonicalEquality() {
        val song = remoteSong("123")
        val managed = PlaybackQueueEntry(
            song = song,
            source = PlaybackQueueSource.ManagedDownload,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external/audio/media/99"),
        )
        val legacy = KugouRemoteBinding(
            KugouBackendProvenance.UnknownLegacy,
            KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "123"),
        )
        val known = binding(KugouBackend.STANDARD, KugouNativeIdentityRole.MIX_SONG_ID, "123")

        assertFalse(selectsCurrentRecentPlayback(managed, recentRemote(song, legacy)))
        assertFalse(selectsCurrentRecentPlayback(currentRemote(song, known), recentRemote(song, legacy)))
    }

    @Test
    fun albumAudioReplayPreservesCommentsTarget() {
        val song = remoteSong("123", "123")
        val albumRecent = recentRemote(
            song,
            binding(KugouBackend.STANDARD, KugouNativeIdentityRole.ALBUM_AUDIO_ID, "123"),
        )
        val replay = requireNotNull(albumRecent.toPlaybackQueueEntryOrNull { null })
        assertEquals(CommentSongLocator.AlbumAudioId("123"), resolveCommentsTarget(replay)?.locator)
    }

    private fun currentRemote(song: Song, binding: KugouRemoteBinding) = PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
        remoteBinding = binding,
    )

    private fun recentRemote(song: Song, binding: KugouRemoteBinding) = ProductionRecentSongEntry(
        key = binding.provenance.toString() + ":" + binding.nativeIdentity.role + ":" + binding.nativeIdentity.value,
        song = song,
        localAssetKey = null,
        lastPlayedSequence = 1L,
        canonicalSongId = song.id,
        remoteBinding = binding,
    )

    private fun binding(
        backend: KugouBackend,
        role: KugouNativeIdentityRole,
        value: String,
    ) = KugouRemoteBinding(
        KugouBackendProvenance.Known(backend),
        KugouNativeIdentity(role, value),
    )

    private fun remoteSong(nativeId: String, albumAudioId: String? = null) = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = "Remote " + nativeId,
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
        providerAlbumAudioId = albumAudioId,
    )

    private fun localSong(id: String) = Song(
        id = id,
        hash = null,
        title = "Local",
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )
}
