package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.metadata.MetadataVipStatus
import com.wenking.samoyedmusic.playback.PlaybackControllerDomainCommand
import com.wenking.samoyedmusic.playback.PlaybackControllerTiming
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackQualityInfo
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.PlaybackStructuralSnapshot
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.emptyPlaybackControllerState
import com.wenking.samoyedmusic.playback.mergePlaybackControllerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMetadataPresentationTest {
    @Test fun localThumbnailUriReachesSharedMiniAndFullMetadataWithoutNewPlaybackAuthority() {
        val uri = "content://com.wenking.samoyedmusic.artwork/audio/external_primary/17?revision=20"
        val presentation = requireNotNull(playerMetadataPresentation(state(song(artwork = uri))))
        assertEquals(uri, presentation.artworkUrl)
        assertFalse(presentation.createsPlaybackOrDownloadAuthority)
    }

    @Test
    fun knownIdentityFieldsAndDurationReachPlayerPresentation() {
        val song = song(
            title = "Known title",
            artist = "Known artist",
            album = "Known album",
            artwork = "https://example.com/player.jpg",
            durationMs = 185_000L,
            quality = AudioQuality.HighQuality,
        )
        val presentation = requireNotNull(playerMetadataPresentation(state(song)))

        assertEquals("Known title", presentation.title)
        assertEquals("Known artist", presentation.artist)
        assertEquals("Known album", presentation.album)
        assertEquals("https://example.com/player.jpg", presentation.artworkUrl)
        assertEquals("3:05", presentation.durationLabel)
        assertEquals(AudioQuality.HighQuality, presentation.highestKnownQuality)
        assertFalse(presentation.createsPlaybackOrDownloadAuthority)
    }

    @Test
    fun unknownDurationRemainsExplicitUnknown() {
        val song = song(durationMs = null)
        val presentation = requireNotNull(
            playerMetadataPresentation(
                state(
                    song = song,
                    durationMs = 0L,
                    playback = PlaybackPresentation.from(song).copy(durationMs = null),
                ),
            ),
        )

        assertEquals("--:--", presentation.durationLabel)
    }

    @Test
    fun defaultStandardWithoutIndependentEvidenceDoesNotBecomeHighestKnown() {
        val presentation = requireNotNull(
            playerMetadataPresentation(state(song(quality = AudioQuality.Standard))),
        )

        assertEquals(AudioQuality.Unknown, presentation.highestKnownQuality)
        assertNull(playerHighestKnownQualityBadgeLabel(presentation.highestKnownQuality))
    }

    @Test
    fun vipBadgeRequiresExplicitVipAndFreeOrUnknownDoNotFabricateVip() {
        val vip = requireNotNull(
            playerMetadataPresentation(state(song(access = PlaybackAccess.VipRequired))),
        )
        val free = requireNotNull(
            playerMetadataPresentation(state(song(access = PlaybackAccess.Free))),
        )
        val unknown = requireNotNull(
            playerMetadataPresentation(state(song(access = PlaybackAccess.Unresolved))),
        )

        assertEquals(MetadataVipStatus.Required, vip.vipStatus)
        assertEquals("VIP", vip.vipLabel)
        assertEquals(MetadataVipStatus.Free, free.vipStatus)
        assertNull(free.vipLabel)
        assertEquals(MetadataVipStatus.Unknown, unknown.vipStatus)
        assertNull(unknown.vipLabel)
    }

    @Test
    fun requestedQualityCommandDoesNotMasqueradeAsRuntimeResolvedQuality() {
        val song = song(quality = AudioQuality.HiRes)
        val state = state(
            song = song,
            runtimeQuality = AudioQuality.Standard,
            hasRuntimeAuthority = true,
        )
        val request = PlaybackControllerDomainCommand.RequestPlaybackQuality(
            occurrenceId = requireNotNull(state.currentOccurrence).occurrenceId,
            requestedQuality = AudioQuality.HiRes,
        )
        val presentation = requireNotNull(playerMetadataPresentation(state))

        assertEquals(AudioQuality.HiRes, request.requestedQuality)
        assertEquals(AudioQuality.Standard, presentation.runtimeResolvedQuality)
        assertEquals("当前 标准", playerRuntimeResolvedQualityBadgeLabel(presentation.runtimeResolvedQuality))
    }

    @Test
    fun highestKnownAndRuntimeResolvedRemainIndependent() {
        val presentation = requireNotNull(
            playerMetadataPresentation(
                state(
                    song = song(quality = AudioQuality.HiRes),
                    runtimeQuality = AudioQuality.HighQuality,
                    hasRuntimeAuthority = true,
                ),
            ),
        )

        assertEquals(AudioQuality.HiRes, presentation.highestKnownQuality)
        assertEquals(AudioQuality.HighQuality, presentation.runtimeResolvedQuality)
        assertEquals("最高 Hi-Res", playerHighestKnownQualityBadgeLabel(presentation.highestKnownQuality))
        assertEquals("当前 HQ", playerRuntimeResolvedQualityBadgeLabel(presentation.runtimeResolvedQuality))
    }

    @Test
    fun staleOccurrenceRuntimeEvidenceCannotPublishIntoCurrentPlayerPresentation() {
        val song = song(quality = AudioQuality.SuperQuality)
        val current = entry(song, "current-occurrence")
        val stale = PlaybackStructuralSnapshot(
            queueEntries = listOf(current),
            currentQueueIndex = 0,
            currentOccurrenceId = PlaybackQueueEntryId("retired-occurrence"),
            resolvedPlaybackQuality = AudioQuality.HiRes,
            hasResolvedRemoteSourceAuthority = true,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
            error = null,
        )
        val merged = mergePlaybackControllerState(
            structural = stale,
            timing = PlaybackControllerTiming(
                connected = true,
                durationMs = 185_000L,
                phase = PlaybackPhase.Ready,
            ),
            previous = emptyPlaybackControllerState(),
        )
        val presentation = requireNotNull(playerMetadataPresentation(merged))

        // qualityInfo may still carry a structural candidate, but publication is occurrence-fenced.
        assertEquals(AudioQuality.HiRes, merged.currentPlaybackQuality)
        assertFalse(merged.hasCurrentResolvedRemoteSourceAuthority)
        assertNull(presentation.runtimeResolvedQuality)
        assertNull(playerRuntimeResolvedQualityBadgeLabel(presentation.runtimeResolvedQuality))
        assertEquals(AudioQuality.SuperQuality, presentation.highestKnownQuality)
    }

    private fun state(
        song: Song,
        durationMs: Long = song.durationMs ?: 0L,
        playback: PlaybackPresentation = PlaybackPresentation.from(song),
        runtimeQuality: AudioQuality? = null,
        hasRuntimeAuthority: Boolean = false,
    ): PlayerUiState {
        val entry = entry(song, "player-current", playback)
        return PlayerUiState(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            isPlaying = true,
            positionMs = 1_000L,
            durationMs = durationMs,
            bufferedPositionMs = 2_000L.coerceAtMost(durationMs.coerceAtLeast(2_000L)),
            playbackMode = PlaybackMode.Sequential,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = false,
            hasNext = false,
            qualityInfo = runtimeQuality?.let {
                PlaybackQualityInfo.forResolvedPlayback(song, it)
            } ?: PlaybackQualityInfo.forSong(song),
            hasCurrentResolvedRemoteSourceAuthority = hasRuntimeAuthority,
        )
    }

    private fun entry(
        song: Song,
        occurrence: String,
        playback: PlaybackPresentation = PlaybackPresentation.from(song),
    ): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrence),
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
        presentation = playback,
    )

    private fun song(
        title: String = "Song",
        artist: String = "Artist",
        album: String? = "Album",
        artwork: String? = null,
        durationMs: Long? = 180_000L,
        quality: AudioQuality = AudioQuality.Unknown,
        access: PlaybackAccess = PlaybackAccess.Unresolved,
    ): Song = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "22",
        ).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = title,
        artist = artist,
        album = album,
        artworkUrl = artwork,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = access,
        providerAlbumAudioId = "22",
    )
}
