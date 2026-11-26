package com.wenking.samoyedmusic.feature.metadata

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongRowRecoveryContractTest {
    @Test
    fun searchDisplayIdentityIsNotTruncatedBySingleNavigationArtistRef() {
        val source = source("feature/search/SearchResultsSongs.kt")

        assertTrue(source.contains("text = metadataArtistLabel(artist)"))
        assertFalse(source.contains("text = artistTarget?.name ?: metadataArtistLabel(artist)"))
    }

    @Test
    fun referenceSongRowStructureHasNoAlbumColumnAndKeepsVipWithQuality() {
        val search = source("feature/search/SearchResultsSongs.kt")
        val shared = source("feature/library/components/LibrarySongTable.kt")

        assertFalse(search.contains("LibraryTableHeaderCell(text = \"专辑\""))
        assertFalse(search.contains("LibraryMetadataCell(result.albumTitle.orEmpty()"))
        // G08 now projects both fields into the shared canonical visual row rather than
        // drawing a separate quality/VIP column owned by SearchResultsSongs.
        assertTrue(search.contains("LibrarySongRow("))
        assertTrue(search.contains("compactDisplay = CanonicalSongRowDisplay("))
        assertTrue(search.contains("highestKnownQuality = presentation.highestKnownQuality"))
        assertTrue(search.contains("vipLabel = presentation.vipLabel"))
        assertTrue(shared.contains("fun RowScope.LibraryQualityVipCell("))
        assertTrue(shared.contains("LibraryQualityBadge(compactDisplay.highestKnownQuality, showStandard = false)"))
        assertTrue(shared.contains("compactDisplay.vipLabel?.takeIf(String::isNotBlank)?.let { LibraryVipBadge(it) }"))
    }

    @Test
    fun liteRankingUsesProviderArtworkAndNeverProjectsBackendNameAsQuality() {
        val source = source("feature/discover/LitePublicRankingScreen.kt")

        assertTrue(source.contains("artwork = { PublicRankArtwork(song) }"))
        assertTrue(source.contains("metadataArtworkModel(song.artworkUrl)"))
        assertTrue(source.contains("LibraryQualityVipCell("))
        assertTrue(source.contains("AudioQuality.Unknown"))
        assertFalse(source.contains("else \"Lite\""))
        assertFalse(source.contains("Text((index + 1).toString()"))
    }

    @Test
    fun standardPlaylistCanProjectBatchProviderDurationWithoutChangingLitePolicy() {
        val source = source("feature/playlist/PlaylistDetailScreen.kt")

        assertTrue(source.contains("enrichMissingDuration = downloadQualityPolicy != PlaylistDownloadQualityPolicy.LiteSingleTruthful"))
        assertTrue(source.contains("durationMs = providerTruth?.durationMs ?: track.durationMs"))
    }

    @Test
    fun realProductionRowsDoNotUseFakeEntityCatalogForMv() {
        listOf(
            "feature/playlist/PlaylistDetailScreen.kt",
            "feature/entitydetail/AlbumDetailScreen.kt",
            "feature/entitydetail/ArtistDetailScreen.kt",
            "feature/listeningrank/ListeningRankScreen.kt",
            "feature/recent/RecentPlaybackScreen.kt",
            "feature/search/SearchResultsSongs.kt",
        ).forEach { path ->
            assertFalse(path, source(path).contains("FakeEntityDetailCatalog.videoForSong"))
        }
        assertTrue(source("feature/recent/RecentPlaybackScreen.kt").contains("rememberProviderSongTruthForSongs("))
        val mv = source("feature/video/SongRowMvPresentation.kt")
        val truth = source("feature/metadata/ProviderSongRowTruth.kt")
        assertTrue(mv.contains("ids.chunked(batchSize)"))
        assertTrue(mv.contains("onBatchResolved?.invoke(resolved.toMap())"))
        assertTrue(truth.contains("onRowsUpdated(rows.toMap())"))
        assertTrue(truth.contains("val privilegeJob = launch"))
        assertTrue(truth.contains("val mvJob = launch"))
        assertTrue(truth.contains("val durationJob = launch"))
        assertFalse(truth.contains("val privilegeDeferred = async"))
        assertFalse(truth.contains("val mvDeferred = async"))
    }

    @Test
    fun searchAndMvRecoveryDoNotIntroducePerRowIdentityHydration() {
        val search = source("feature/search/SearchResultsSongs.kt")
        val mv = source("feature/video/SongRowMvPresentation.kt")

        assertFalse(search.contains("/kmr/v2/audio"))
        assertFalse(mv.contains("/kmr/v2/audio"))
        assertFalse(mv.contains("KugouAudioIdentityRepository"))
    }

    private fun source(relativePath: String): String = File(
        "src/main/java/com/wenking/samoyedmusic/$relativePath",
    ).readText()
}
