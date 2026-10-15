package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumRealResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumParsed
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumSharedPresentationR4Test {
    private val albumId = LiteAlbumId.of(960399)

    @Test
    fun realLiteDurationsUseTheCanonicalMillisecondFormatter() {
        val raw = requireNotNull(javaClass.classLoader?.getResource("lite-album-real/songlist.json")).readText()
        val parsed = KugouLiteAlbumRealResponse.songs(albumId, 1, 30, 200, raw)
        assertTrue(parsed.toString(), parsed is LiteAlbumParsed.Success)
        val members = (parsed as LiteAlbumParsed.Success).value.members

        assertEquals(
            listOf("4:31", "4:13", "2:54", "4:24"),
            members.take(4).map { formatLibraryDuration(it.durationMs) },
        )
        assertEquals("", formatLibraryDuration(0L))
        assertEquals("0:00", formatLibraryDuration(1L))
        assertEquals("0:59", formatLibraryDuration(59_999L))
        assertEquals("1:00", formatLibraryDuration(60_000L))
        assertEquals("1440:00", formatLibraryDuration(86_400_000L))
    }

    @Test
    fun liteActionStripMatchesStandardVisualOrderWithoutBorrowingStandardCapabilities() {
        var shareCalls = 0
        val actions = liteAlbumHeaderActions { shareCalls++ }

        assertEquals(listOf("播放全部", "下载", "分享", "收藏"), actions.map { it.label })
        assertNull(actions[0].onClick)
        assertNull(actions[1].onClick)
        assertNotNull(actions[2].onClick)
        assertNull(actions[3].onClick)

        actions[2].onClick?.invoke()
        assertEquals(1, shareCalls)
    }

    @Test
    fun providerIntroRemainsInTheModelButIsNotExpandedInTheDefaultPageBody() {
        val root = "src/main/java/com/wenking/samoyedmusic/"
        val response = File(root + "data/remote/kugou/KugouLiteAlbumRealResponse.kt").readText()
        val lite = File(root + "feature/entitydetail/LiteAlbumDetailDestination.kt").readText()
        val shared = File(root + "feature/entitydetail/SharedAlbumHeader.kt").readText()

        assertTrue(response.contains("val intro: String?"))
        assertFalse(lite.contains("detail.intro"))
        assertFalse(lite.contains("album-intro"))
        assertFalse(shared.contains("album-intro"))
    }

    @Test
    fun standardAndLiteDelegatePageGeometryToOneSharedPresentationOwner() {
        val root = "src/main/java/com/wenking/samoyedmusic/feature/entitydetail/"
        val standard = File(root + "AlbumDetailScreen.kt").readText()
        val lite = File(root + "LiteAlbumDetailDestination.kt").readText()
        val shared = File(root + "SharedAlbumHeader.kt").readText()

        assertTrue(standard.contains("SharedAlbumPresentation("))
        assertTrue(lite.contains("SharedAlbumPresentation("))
        assertFalse(standard.contains("LazyColumn("))
        assertFalse(lite.contains("LazyColumn("))
        listOf(
            "SharedAlbumHeader(",
            "SharedAlbumActionStrip(",
            "LibraryListToolbar(",
            "DetailSongTableHeader()",
            "LazyColumn(",
        ).forEach { assertTrue("Shared scaffold must own $it", shared.contains(it)) }

        assertTrue(lite.contains("playbackEnabled = index in queue.indices"))
        assertTrue(lite.contains("onRowPlayback = { playAt(index) }"))
        assertTrue(lite.contains("onPlayQueueEntries(queue, index)"))
        assertTrue(lite.contains("dimTitleWhenPlaybackUnavailable = false"))
        assertTrue(lite.contains("onOverflow = liteAlbumDownloadCandidate(detail, member)"))
    }
}
