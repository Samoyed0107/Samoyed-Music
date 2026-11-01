package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongMetadataPresentationContractTest {
    @Test
    fun missingTextUsesTruthfulUnifiedFallbacks() {
        assertEquals("未知歌曲", metadataTitleLabel(""))
        assertEquals("未知歌曲", metadataTitleLabel("   "))
        assertEquals("未知歌手", metadataArtistLabel(""))
        assertEquals("未知歌手", metadataArtistLabel("   "))
        assertNull(metadataAlbumLabel("   "))
        assertEquals("真实标题", metadataTitleLabel("  真实标题  "))
        assertEquals("真实歌手", metadataArtistLabel("  真实歌手  "))
        assertEquals("真实专辑", metadataAlbumLabel("  真实专辑  "))
    }

    @Test
    fun artworkRequiresUsableHttpUrlAndIdentityChangesWithSongOrUrl() {
        val urlA = "https://imge.kugou.com/stdmusic/400/a.jpg"
        val urlB = "https://imge.kugou.com/stdmusic/400/b.jpg"

        assertEquals(urlA, metadataArtworkModel("  $urlA  "))
        assertNull(metadataArtworkModel(null))
        assertNull(metadataArtworkModel(""))
        assertNull(metadataArtworkModel("cover.jpg"))
        assertNull(metadataArtworkModel("https://"))
        assertNull(metadataArtworkModel("file:///tmp/cover.jpg"))

        val a = metadataArtworkIdentity("song-a", urlA)
        assertNotEquals(a, metadataArtworkIdentity("song-b", urlA))
        assertNotEquals(a, metadataArtworkIdentity("song-a", urlB))
    }

    @Test
    fun vipBadgeNeverTreatsUnresolvedAsVipOrFree() {
        assertNull(metadataVipBadgeLabel(PlaybackAccess.Unresolved))
        assertNull(metadataVipBadgeLabel(PlaybackAccess.Free))
        assertNull(metadataVipBadgeLabel(PlaybackAccess.Unavailable()))
        assertEquals("VIP", metadataVipBadgeLabel(PlaybackAccess.VipRequired))
    }

    @Test
    fun realArtworkAndEvidenceBackedQualityAreWiredIntoPresentationSurfaces() {
        val standardArtwork = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerComponents.kt").readText()
        val mini = File("src/main/java/com/wenking/samoyedmusic/feature/player/CanonicalMiniPlayer.kt").readText()
        val favoriteArtwork = File("src/main/java/com/wenking/samoyedmusic/feature/favorite/FavoritesVisuals.kt").readText()
        val favorites = File("src/main/java/com/wenking/samoyedmusic/feature/favorite/FavoritesScreen.kt").readText()
        val cloud = File("src/main/java/com/wenking/samoyedmusic/feature/cloud/CloudScreens.kt").readText()

        listOf(standardArtwork, mini, favoriteArtwork).forEach { source ->
            assertEquals(true, source.contains("metadataArtworkModel(song.artworkUrl)"))
            assertEquals(true, source.contains("metadataArtworkIdentity("))
        }
        assertEquals(true, cloud.contains("artworkUrl = song?.artworkUrl"))
        assertEquals(true, cloud.contains("metadataArtworkModel(artworkUrl)"))
        assertEquals(
            true,
            favorites.contains("MetadataQualityEvidence.CatalogWithoutDefaultStandard"),
        )
        assertEquals(true, favorites.contains("LibraryQualityBadge(presentation.highestKnownQuality)"))
    }
}
