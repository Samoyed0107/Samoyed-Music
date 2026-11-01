package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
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
        listOf(standardArtwork, mini, favoriteArtwork).forEach { source ->
            assertEquals(true, source.contains("metadataArtworkModel(song.artworkUrl)"))
            assertEquals(true, source.contains("metadataArtworkIdentity("))
        }
        val artwork = "https://imge.kugou.com/stdmusic/400/cloud.jpg"
        val canonical = Song(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "22",
            ).canonicalId(),
            hash = "0123456789abcdef0123456789abcdef",
            title = "Cloud track",
            artist = "Artist",
            album = null,
            artworkUrl = artwork,
            durationMs = null,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved,
            providerAlbumAudioId = "22",
        )
        val cloud = CloudProviderItem(
            membershipId = CloudMembershipId(
                AccountIdentity(AccountProvider.KUGOU, "presentation-user"),
                "kv-22",
                KugouSessionNamespace.STANDARD,
            ),
            canonicalSong = canonical,
            providerHash = "0123456789abcdef0123456789abcdef",
            providerStandardHash = null,
            audioId = null,
            albumAudioId = "22",
            rawFlag = null,
            sizeBytes = 1024,
            fileName = "cloud.mp3",
            providerTitle = "Cloud track",
            providerArtist = "Artist",
            providerAlbum = null,
            providerDurationMs = null,
            providerBitrateRaw = null,
        )
        assertEquals(artwork, cloudMetadataPresentation(cloud).artworkUrl)
        assertEquals(
            true,
            favorites.contains("MetadataQualityEvidence.CatalogWithoutDefaultStandard"),
        )
        assertEquals(true, favorites.contains("LibraryQualityBadge(presentation.highestKnownQuality)"))
    }
}
