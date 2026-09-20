package com.wenking.samoyedmusic

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioCatalogQualityQ2PresentationContractTest {
    @Test
    fun ambiguousStandard_isSuppressedOnlyAtAuditedRemoteAndRecentPresentationSites() {
        val playlist = source("feature/playlist/PlaylistDetailScreen.kt")
        val album = source("feature/entitydetail/AlbumDetailScreen.kt")
        val artist = source("feature/entitydetail/ArtistDetailScreen.kt")
        val recent = source("feature/recent/RecentPlaybackScreen.kt")

        assertTrue(playlist.contains("showStandard = detail.playlist.origin != PlaylistOrigin.RemoteCatalog"))
        assertTrue(album.withoutWhitespace().contains("LibraryQualityCell(song.quality,Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),showStandard=false,"))
        assertTrue(artist.withoutWhitespace().contains("LibraryQualityCell(song.quality,Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),showStandard=false,"))
        assertTrue(recent.contains("LibraryQualityBadge(entry.song.quality, showStandard = false)"))
        assertTrue(recent.withoutWhitespace().contains("LibraryQualityCell(entry.song.quality,Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),showStandard=false,"))
    }

    @Test
    fun search_positiveOnlyQualityProjection_remainsUnchanged() {
        val searchProjection = source("feature/search/remote/KugouSearchDtos.kt")

        assertTrue(searchProjection.contains("dto.res.isPresentObject() -> AudioQuality.HiRes to \"Hi-Res\""))
        assertTrue(searchProjection.contains("dto.sq.isPresentObject() -> AudioQuality.SuperQuality to \"SQ\""))
        assertTrue(searchProjection.contains("dto.hq.isPresentObject() -> AudioQuality.HighQuality to \"HQ\""))
        assertTrue(searchProjection.contains("else -> AudioQuality.Standard to null"))
    }

    private fun source(relativePath: String): String = File(
        "src/main/java/com/wenking/samoyedmusic/$relativePath",
    ).readText()

    private fun String.withoutWhitespace(): String = replace(Regex("\\s+"), "")
}
