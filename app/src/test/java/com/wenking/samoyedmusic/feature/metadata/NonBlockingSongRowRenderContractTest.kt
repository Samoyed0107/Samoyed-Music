package com.wenking.samoyedmusic.feature.metadata

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks that optional network enrichment cannot replace already-known song rows. */
class NonBlockingSongRowRenderContractTest {
    private fun source(name: String): String =
        File("src/main/java/com/wenking/samoyedmusic/$name").readText()

    @Test
    fun everyExistingRowConsumerRendersWithoutAProviderMetadataGate() {
        val consumers = listOf(
            "feature/playlist/PlaylistDetailScreen.kt",
            "feature/entitydetail/AlbumDetailScreen.kt",
            "feature/entitydetail/ArtistDetailScreen.kt",
            "feature/recent/RecentPlaybackScreen.kt",
            "feature/listeningrank/ListeningRankScreen.kt",
            "feature/discover/LitePublicRankingScreen.kt",
        )
        consumers.forEach { name ->
            val ui = source(name)
            assertTrue(
                "$name must still use truthful metadata when available",
                ui.contains("providerTruthState.rows[") ||
                    ui.contains("providerTruth = providerTruthState.rows,"),
            )
            assertFalse("$name must not hide existing songs for enrichment", ui.contains("if (providerTruthState.loading)"))
            assertFalse("$name must not replace existing songs with metadata-loading text",
                ui.contains("正在加载歌曲详情…"))
        }
    }

    @Test
    fun baseRowsUseExistingStableKeysAndTruthfulFallbacks() {
        val playlist = source("feature/playlist/PlaylistDetailScreen.kt")
        val album = source("feature/entitydetail/AlbumDetailScreen.kt")
        val artist = source("feature/entitydetail/ArtistDetailScreen.kt")
        assertTrue(playlist.contains("itemsIndexed(visibleResults, key = { _, result -> result.item.id })"))
        assertTrue(album.contains("itemsIndexed(detail.songs, key = { _, song -> song.id })"))
        assertTrue(artist.contains("itemsIndexed(detail.songs, key = { index, song ->"))
        assertTrue(playlist.contains("providerTruth?.playbackAccess ?: track.playbackAccess"))
        assertTrue(album.contains("providerTruth?.playbackAccess ?: song.playbackAccess"))
        assertTrue(artist.contains("providerTruth?.playbackAccess ?: song.playbackAccess"))
    }
}
