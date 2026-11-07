package com.wenking.samoyedmusic.feature.library.components

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySongRowGrammarTest {
    @Test
    fun rowBodyIsPrimaryPlaybackTarget() {
        val counts = mutableMapOf("play" to 0, "mv" to 0, "more" to 0)
        val callbacks = callbacks(counts)

        dispatchLibrarySongRowTarget(LibrarySongRowTarget.Body, false, callbacks)

        assertEquals(1, counts["play"])
        assertEquals(0, counts["mv"])
        assertEquals(0, counts["more"])
    }

    @Test
    fun mvAndOverflowTargetsAreIndependent() {
        val counts = mutableMapOf("play" to 0, "mv" to 0, "more" to 0)
        val callbacks = callbacks(counts)

        dispatchLibrarySongRowTarget(LibrarySongRowTarget.Mv, false, callbacks)
        dispatchLibrarySongRowTarget(LibrarySongRowTarget.Overflow, false, callbacks)

        assertEquals(0, counts["play"])
        assertEquals(1, counts["mv"])
        assertEquals(1, counts["more"])
    }

    @Test
    fun selectionModeSuppressesPlaybackMvAndOverflow() {
        val counts = mutableMapOf("play" to 0, "select" to 0, "mv" to 0, "more" to 0)
        val callbacks = callbacks(counts)

        LibrarySongRowTarget.entries.forEach {
            dispatchLibrarySongRowTarget(it, true, callbacks)
        }

        assertEquals(0, counts["play"])
        assertEquals(1, counts["select"])
        assertEquals(0, counts["mv"])
        assertEquals(0, counts["more"])
    }

    @Test
    fun currentTitleNeverUsesAccentBlueAsItsPlayingSignal() {
        assertFalse(librarySongTitleUsesAccent(isCurrentSong = true))
        assertFalse(librarySongTitleUsesAccent(isCurrentSong = false))
    }

    @Test
    fun canonicalCollectionFieldsAreStableAndMvIsCapabilityDriven() {
        assertEquals(
            listOf(
                CanonicalCollectionSongField.IndexOrPlayState,
                CanonicalCollectionSongField.SongIdentity,
                CanonicalCollectionSongField.Artist,
                CanonicalCollectionSongField.Quality,
                CanonicalCollectionSongField.Duration,
                CanonicalCollectionSongField.Overflow,
            ),
            canonicalCollectionSongFields(hasMv = false),
        )
        assertEquals(
            CanonicalCollectionSongField.Mv,
            canonicalCollectionSongFields(hasMv = true).secondToLast(),
        )
    }

    @Test
    fun responsiveCanonicalColumnsShareOneExpandedGeometryAndOneNarrowPolicy() {
        val favoritesExpanded = canonicalResponsiveSongColumnPolicy(1_280f)
        val recentExpanded = canonicalResponsiveSongColumnPolicy(900f)
        val localExpanded = canonicalResponsiveSongColumnPolicy(720f)

        assertEquals(canonicalExpandedSongColumnPolicy, favoritesExpanded)
        assertEquals(favoritesExpanded, recentExpanded)
        assertEquals(recentExpanded, localExpanded)
        assertEquals(2.4f, CanonicalSongColumnMetrics.titleWeight)
        assertEquals(1.2f, CanonicalSongColumnMetrics.artistWeight)
        assertEquals(.72f, CanonicalSongColumnMetrics.qualityWeight)
        assertEquals(.72f, CanonicalSongColumnMetrics.durationWeight)

        val narrow = canonicalResponsiveSongColumnPolicy(719f)
        assertEquals(CanonicalSongColumnMode.Narrow, narrow.mode)
        assertTrue(narrow.showArtistColumn)
        assertFalse(narrow.showQualityColumn)
        assertTrue(narrow.showQualityInTitle)
        assertTrue(narrow.showDurationColumn)
    }

    @Test
    fun indexWidthGrowsOnlyWhenAnotherDigitIsRequired() {
        val width9 = songIndexColumnWidthForTotal(9)
        val width99 = songIndexColumnWidthForTotal(99)
        val width100 = songIndexColumnWidthForTotal(100)
        val width154 = songIndexColumnWidthForTotal(154)
        val width1000 = songIndexColumnWidthForTotal(1000)

        assertEquals(CanonicalSongColumnMetrics.indexWidth, width9)
        assertEquals(width9, width99)
        assertTrue(width100 > width99)
        assertEquals(width100, width154)
        assertTrue(width1000 > width154)
    }

    @Test
    fun indexCellContractIsSingleLineAndCenterAlignedWithCanonicalHeader() {
        val table = source("library/components/LibrarySongTable.kt")
        val indexCell = section(
            table,
            "text = paddedIndex,",
            "Row(\n                    modifier = Modifier",
        )

        assertTrue(indexCell.contains("maxLines = 1"))
        assertTrue(indexCell.contains("softWrap = false"))
        assertTrue(indexCell.contains("textAlign = TextAlign.Center"))
        assertTrue(table.contains("contentAlignment = Alignment.Center"))
    }

    @Test
    fun favoritesCategoriesEachHaveOnePrimaryVerticalScrollOwner() {
        val screen = source("favorite/FavoritesScreen.kt")
        val browse = source("favorite/FavoritesBrowseContent.kt")

        assertSingleLazyOwner(section(screen, "private fun FavoriteSongsContent(", "private fun FavoritePurchasedContent("))
        assertSingleLazyOwner(section(screen, "private fun FavoritePurchasedContent(", "private fun LazyListScope.favoriteSongRows("))
        assertSingleLazyOwner(browse)
        assertTrue(screen.contains("stickyHeader(\"favorites-song-controls\")"))
        assertTrue(browse.contains("stickyHeader(\"favorites-categories\")"))
    }

    @Test
    fun recentCategoriesEachHaveOnePrimaryVerticalScrollOwner() {
        val screen = source("recent/RecentPlaybackScreen.kt")
        val browse = source("recent/RecentBrowseContent.kt")

        assertSingleLazyOwner(section(screen, "private fun RecentSongsContent(", "private fun LazyListScope.recentSongRows("))
        assertSingleLazyOwner(browse)
        assertTrue(screen.contains("stickyHeader(\"recent-song-controls\")"))
        assertTrue(browse.contains("stickyHeader(\"recent-categories\")"))
    }

    @Test
    fun localAndDownloadCategoriesEachHaveOnePrimaryVerticalScrollOwner() {
        val screen = source("localmusic/LocalDownloadScreen.kt")
        val songs = section(screen, "private fun LocalSongsContent(", "private fun LazyListScope.localTrackRows(")
        val browse = section(screen, "private fun LocalBrowseList(", "private fun LocalBrowseRow(")

        assertSingleLazyOwner(songs)
        assertSingleLazyOwner(browse)
        assertTrue(songs.contains("stickyHeader(\"local-song-controls\")"))
        assertTrue(browse.contains("stickyHeader(\"local-categories\")"))
        assertFalse(section(screen, "KcpPage(contentLane", "LocalPageMoreSurface(").contains("Column(Modifier.fillMaxSize().padding"))
    }

    private fun assertSingleLazyOwner(source: String) {
        assertEquals(1, Regex("LazyColumn\\(").findAll(source).count())
    }

    private fun section(source: String, start: String, end: String): String =
        source.substringAfter(start).substringBefore(end)

    private fun source(relativePath: String): String =
        File("src/main/java/com/wenking/samoyedmusic/feature/$relativePath").readText()

    private fun <T> List<T>.secondToLast(): T = this[lastIndex - 1]

    private fun callbacks(counts: MutableMap<String, Int>) = LibrarySongRowCallbacks(
        onPlayback = { counts["play"] = counts.getOrDefault("play", 0) + 1 },
        onSelectionToggle = { counts["select"] = counts.getOrDefault("select", 0) + 1 },
        onMv = { counts["mv"] = counts.getOrDefault("mv", 0) + 1 },
        onOverflow = { counts["more"] = counts.getOrDefault("more", 0) + 1 },
    )
}
