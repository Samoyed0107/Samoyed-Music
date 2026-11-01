package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataSourceSelectionBatchATest {
    @Test
    fun unknownQualityStaysUnknown() {
        val song = song(quality = AudioQuality.Unknown)
        assertEquals(
            AudioQuality.Unknown,
            songMetadataPresentation(song, MetadataQualityEvidence.Catalog).highestKnownQuality,
        )
    }

    @Test
    fun unprovenStandardDoesNotBecomeHighestKnownQuality() {
        val song = song(quality = AudioQuality.Standard)
        assertEquals(
            AudioQuality.Unknown,
            songMetadataPresentation(
                song,
                MetadataQualityEvidence.CatalogWithoutDefaultStandard,
            ).highestKnownQuality,
        )
        assertEquals(AudioQuality.Standard, song.quality)
    }

    @Test
    fun knownHighestQualityIsPreservedWithoutBecomingRuntimeTruth() {
        val song = song(quality = AudioQuality.HiRes)
        val presentation = songMetadataPresentation(
            song,
            MetadataQualityEvidence.CatalogWithoutDefaultStandard,
        )
        assertEquals(AudioQuality.HiRes, presentation.highestKnownQuality)
        assertFalse(presentation.isRuntimeOrPhysicalQuality)
    }

    @Test
    fun vipUnknownStaysUnknownAndOnlyExplicitVipRequiredRendersVip() {
        val unknown = songMetadataPresentation(song(access = PlaybackAccess.Unresolved))
        val free = songMetadataPresentation(song(access = PlaybackAccess.Free))
        val required = songMetadataPresentation(song(access = PlaybackAccess.VipRequired))

        assertEquals(MetadataVipStatus.Unknown, unknown.vipStatus)
        assertNull(unknown.vipLabel)
        assertEquals(MetadataVipStatus.Free, free.vipStatus)
        assertNull(free.vipLabel)
        assertEquals(MetadataVipStatus.Required, required.vipStatus)
        assertEquals(
            "VIP",
            required.vipLabel,
        )
    }

    @Test
    fun historicalRuntimeQualityDoesNotBecomeCatalogHighest() {
        val historical = song(quality = AudioQuality.HiRes)

        assertEquals(
            AudioQuality.Unknown,
            songMetadataPresentation(
                historical,
                MetadataQualityEvidence.Unavailable,
            ).highestKnownQuality,
        )
    }

    @Test
    fun durationUnknownUsesTruthfulPlaceholder() {
        assertEquals("--:--", songMetadataPresentation(song(durationMs = null)).durationLabel)
        assertEquals("--:--", songMetadataPresentation(song(durationMs = 0L)).durationLabel)
        assertEquals("1:01", songMetadataPresentation(song(durationMs = 61_000L)).durationLabel)
    }

    @Test
    fun realArtistAndArtworkArePreserved() {
        val presentation = songMetadataPresentation(
            song(
                artist = "  真实歌手  ",
                artworkUrl = "https://imge.kugou.com/stdmusic/400/real.jpg",
            ),
        )
        assertEquals("真实歌手", presentation.artist)
        assertEquals("https://imge.kugou.com/stdmusic/400/real.jpg", presentation.artworkUrl)
    }

    @Test
    fun trimmedPresentationRebasesSearchHighlightCoordinates() {
        val title = metadataTitlePresentation("  ABC  ", listOf(2..2, 3..4))
        val artist = metadataArtistPresentation("  Singer", listOf(2..7))
        assertEquals("ABC", title.label)
        assertEquals(listOf(0..0, 1..2), title.matchRanges)
        assertEquals("Singer", artist.label)
        assertEquals(listOf(0..5), artist.matchRanges)
    }

    @Test
    fun identityMismatchCannotPublishEnrichment() {
        val current = MetadataPublicationScope(
            backend = KugouBackend.STANDARD,
            identityKey = "audio:101",
            generationKey = "standard:g5",
        )
        assertFalse(metadataEvidenceCanPublish(current, current.copy(identityKey = "audio:202")))
    }

    @Test
    fun backendMismatchCannotPublishEnrichment() {
        val current = MetadataPublicationScope(
            backend = KugouBackend.STANDARD,
            identityKey = "audio:101",
            generationKey = "standard:g5",
        )
        assertFalse(metadataEvidenceCanPublish(current, current.copy(backend = KugouBackend.LITE)))
    }

    @Test
    fun staleGenerationCannotPublishEnrichment() {
        val current = MetadataPublicationScope(
            backend = KugouBackend.LITE,
            identityKey = "audio:101",
            accountKey = "kugou:42",
            generationKey = "lite:g8",
        )
        assertFalse(metadataEvidenceCanPublish(current, current.copy(generationKey = "lite:g7")))
        assertFalse(metadataEvidenceCanPublish(current, current.copy(accountKey = "kugou:99")))
        assertTrue(metadataEvidenceCanPublish(current, current.copy()))
    }

    @Test
    fun metadataProjectionDoesNotChangePlaybackOrDownloadAuthority() {
        val song = song(access = PlaybackAccess.Unresolved)
        val presentation = songMetadataPresentation(song)
        assertEquals(PlaybackAccess.Unresolved, song.playbackAccess)
        assertNull(presentation.vipLabel)
        assertFalse(presentation.createsPlaybackOrDownloadAuthority)
    }

    private fun song(
        quality: AudioQuality = AudioQuality.Unknown,
        access: PlaybackAccess = PlaybackAccess.Unresolved,
        artist: String = "Artist",
        artworkUrl: String? = null,
        durationMs: Long? = 180_000L,
    ): Song = Song(
        id = "kugou:song:101",
        hash = "0123456789abcdef0123456789abcdef",
        title = "Title",
        artist = artist,
        album = "Album",
        artworkUrl = artworkUrl,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = access,
        providerAudioId = "101",
    )
}
