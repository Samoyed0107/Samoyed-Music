package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedAlbumIdentity
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedAlbumRecord
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedContentEvidence
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPurchaseScope
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedSongRecord
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedTrackIdentity
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataSourceSelectionBatchBTest {
    @Test
    fun purchasedWithoutIndependentVipOrQualityEvidenceRemainsUnknown() {
        val presentation = purchasedSongMetadataPresentation(purchasedRecord())

        assertEquals(AudioQuality.Unknown, presentation.highestKnownQuality)
        assertEquals(MetadataVipStatus.Unknown, presentation.vipStatus)
        assertNull(presentation.vipLabel)
        assertFalse(presentation.createsPlaybackOrDownloadAuthority)
    }

    @Test
    fun purchasedExplicitQualityHashesCanReportHighestKnownWithoutCreatingVip() {
        val presentation = purchasedSongMetadataPresentation(
            purchasedRecord(
                renditionHashes = mapOf(
                    AudioQuality.Standard to STD,
                    AudioQuality.HighQuality to HQ,
                    AudioQuality.HiRes to HI,
                ),
                reportedQualities = setOf(
                    AudioQuality.Standard,
                    AudioQuality.HighQuality,
                    AudioQuality.HiRes,
                ),
            ),
        )

        assertEquals(AudioQuality.HiRes, presentation.highestKnownQuality)
        assertEquals(MetadataVipStatus.Unknown, presentation.vipStatus)
        assertNull(presentation.vipLabel)
    }

    @Test
    fun purchasedExactCanonicalIdentityAllowsFieldLevelEnrichment() {
        val record = purchasedRecord(title = "Purchased title", artist = null, album = null, artwork = null)
        val canonical = canonicalSong(
            albumAudioId = 22,
            title = "Canonical title",
            artist = "Canonical artist",
            album = "Canonical album",
            artwork = "https://example.com/exact.jpg",
            durationMs = 185_000L,
            quality = AudioQuality.HiRes,
            access = PlaybackAccess.VipRequired,
        )
        val presentation = purchasedSongMetadataPresentation(record, canonical)

        assertEquals("Purchased title", presentation.title)
        assertEquals("Canonical artist", presentation.artist)
        assertEquals("Canonical album", presentation.album)
        assertEquals("https://example.com/exact.jpg", presentation.artworkUrl)
        assertEquals("3:05", presentation.durationLabel)
        assertEquals(AudioQuality.HiRes, presentation.highestKnownQuality)
        assertEquals(MetadataVipStatus.Required, presentation.vipStatus)
        assertEquals("VIP", presentation.vipLabel)
    }

    @Test
    fun purchasedWrongAlbumAudioIdAndSameTextNeverMergeCanonicalMetadata() {
        val record = purchasedRecord(title = "Same title", artist = "Same artist")
        val wrongIdentity = canonicalSong(
            albumAudioId = 23,
            title = "Same title",
            artist = "Same artist",
            artwork = "https://example.com/wrong.jpg",
            durationMs = 185_000L,
            quality = AudioQuality.HiRes,
            access = PlaybackAccess.VipRequired,
        )
        val presentation = purchasedSongMetadataPresentation(record, wrongIdentity)

        assertFalse(purchasedRecordMatchesCanonicalSong(record, wrongIdentity))
        assertNull(presentation.artworkUrl)
        assertEquals("--:--", presentation.durationLabel)
        assertEquals(AudioQuality.Unknown, presentation.highestKnownQuality)
        assertEquals(MetadataVipStatus.Unknown, presentation.vipStatus)
    }

    @Test
    fun purchasedUnknownEnrichmentCannotEraseKnownProviderFields() {
        val record = purchasedRecord(
            title = "Known title",
            artist = "Known artist",
            album = "Known album",
            artwork = "https://example.com/provider.jpg",
            renditionHashes = mapOf(AudioQuality.HighQuality to HQ),
            reportedQualities = setOf(AudioQuality.HighQuality),
        )
        val sparse = canonicalSong(
            albumAudioId = 22,
            title = " ",
            artist = " ",
            quality = AudioQuality.Unknown,
            access = PlaybackAccess.Unresolved,
        )
        val presentation = purchasedSongMetadataPresentation(record, sparse)

        assertEquals("Known title", presentation.title)
        assertEquals("Known artist", presentation.artist)
        assertEquals("Known album", presentation.album)
        assertEquals("https://example.com/provider.jpg", presentation.artworkUrl)
        assertEquals(AudioQuality.HighQuality, presentation.highestKnownQuality)
    }

    @Test
    fun purchasedMetadataScopeRejectsBackendAccountAndGenerationDrift() {
        val current = purchasedMetadataPublicationScope(purchasedRecord())

        assertFalse(metadataEvidenceCanPublish(current, current.copy(backend = KugouBackend.LITE)))
        assertFalse(metadataEvidenceCanPublish(current, current.copy(accountKey = "KUGOU:other")))
        assertFalse(metadataEvidenceCanPublish(current, current.copy(generationKey = "standard:0:2")))
        assertTrue(metadataEvidenceCanPublish(current, current.copy()))
    }

    @Test
    fun purchasedAlbumChildRequiresAlbumAndTrackIdentityAndUsesAlbumArtworkOnlyAsFallback() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "purchased-user")
        val generation = SessionGeneration(1, KugouSessionNamespace.STANDARD)
        val albumRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "44")
        val evidence = PurchasedContentEvidence(
            accountIdentity = identity,
            sessionGeneration = generation,
            backendNamespace = KugouSessionNamespace.STANDARD,
            trackIdentity = PurchasedTrackIdentity(
                providerCatalogRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "22"),
                baseHash = STD,
                renditionHashes = mapOf(AudioQuality.Standard to STD),
                albumAudioId = 22,
                albumId = 44,
            ),
            purchaseScope = PurchasedPurchaseScope.AlbumChild(albumRef),
        )
        val album = PurchasedAlbumRecord(
            providerGoodsId = "album-goods",
            identity = PurchasedAlbumIdentity(albumRef, 44),
            accountIdentity = identity,
            sessionGeneration = generation,
            backendNamespace = KugouSessionNamespace.STANDARD,
            title = "Album title must not replace track title",
            artist = "Album artist must not replace track artist",
            artworkUri = "https://example.com/album-fallback.jpg",
        )
        val exactTrack = canonicalSong(
            albumAudioId = 22,
            title = "Exact track",
            artist = "Exact artist",
            album = "Exact album",
            artwork = null,
            durationMs = 201_000L,
            quality = AudioQuality.Standard,
        )
        val presentation = requireNotNull(purchasedAlbumChildMetadataPresentation(evidence, exactTrack, album))

        assertEquals("Exact track", presentation.title)
        assertEquals("Exact artist", presentation.artist)
        assertEquals("Exact album", presentation.album)
        assertEquals("https://example.com/album-fallback.jpg", presentation.artworkUrl)
        assertEquals("3:21", presentation.durationLabel)
        assertEquals(AudioQuality.Unknown, presentation.highestKnownQuality)
        assertEquals(MetadataVipStatus.Unknown, presentation.vipStatus)

        val wrongTrackIdentity = exactTrack.copy(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "23",
            ).canonicalId(),
            providerAlbumAudioId = "23",
        )
        assertNull(purchasedAlbumChildMetadataPresentation(evidence, wrongTrackIdentity, album))
        assertNull(purchasedAlbumChildMetadataPresentation(evidence, exactTrack.copy(providerAlbumId = "45"), album))
    }

    @Test
    fun rawCloudUsesOnlyCloudEvidenceAndCreatesNoCatalogOrEntitlementTruth() {
        val presentation = cloudMetadataPresentation(cloudItem(canonical = null, albumAudioId = null))

        assertEquals("Provider title", presentation.title)
        assertEquals("Provider artist", presentation.artist)
        assertEquals("Provider album", presentation.album)
        assertEquals("3:35", presentation.durationLabel)
        assertEquals(AudioQuality.Unknown, presentation.physicalSourceQuality)
        assertEquals(AudioQuality.Unknown, presentation.catalogHighestKnownQuality)
        assertEquals(MetadataVipStatus.Unknown, presentation.vipStatus)
        assertNull(presentation.canonicalIdentityKey)
        assertFalse(presentation.createsCatalogOrEntitlementAuthority)
        assertFalse(presentation.createsPlaybackOrDownloadAuthority)
    }

    @Test
    fun cloudSameTitleArtistWithWrongIdentityDoesNotBindCatalogMetadata() {
        val mismatched = canonicalSong(
            albumAudioId = 23,
            title = "Provider title",
            artist = "Provider artist",
            artwork = "https://example.com/wrong-cloud.jpg",
            quality = AudioQuality.HiRes,
            access = PlaybackAccess.VipRequired,
        )
        val item = cloudItem(canonical = mismatched, albumAudioId = "22")
        val presentation = cloudMetadataPresentation(item)

        assertNull(cloudCanonicalSongOrNull(item))
        assertNull(presentation.artworkUrl)
        assertEquals(AudioQuality.Unknown, presentation.catalogHighestKnownQuality)
        assertEquals(MetadataVipStatus.Unknown, presentation.vipStatus)
    }

    @Test
    fun exactCanonicalCloudCanExposeCatalogMetadataButNeverAsPhysicalQuality() {
        val exact = canonicalSong(
            albumAudioId = 22,
            title = "Catalog title",
            artist = "Catalog artist",
            artwork = "https://example.com/cloud.jpg",
            quality = AudioQuality.HiRes,
            access = PlaybackAccess.VipRequired,
        )
        val item = cloudItem(canonical = exact, albumAudioId = "22", fileName = "physical.mp3")
        val presentation = cloudMetadataPresentation(item)

        assertEquals(exact, cloudCanonicalSongOrNull(item))
        assertEquals("https://example.com/cloud.jpg", presentation.artworkUrl)
        assertEquals(AudioQuality.HiRes, presentation.catalogHighestKnownQuality)
        assertEquals(AudioQuality.Unknown, presentation.physicalSourceQuality)
        assertEquals(MetadataVipStatus.Required, presentation.vipStatus)
    }

    @Test
    fun cloudPublicationScopeRejectsNamespaceAccountAndStaleGeneration() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "cloud-user")
        val generation = SessionGeneration(4, KugouSessionNamespace.STANDARD)
        val item = cloudItem(account = identity, namespace = KugouSessionNamespace.STANDARD)
        val snapshot = CloudReadSnapshot(identity, generation, 1, listOf(item))
        val current = requireNotNull(cloudMetadataPublicationScope(snapshot, item))

        assertNull(
            cloudMetadataPublicationScope(
                snapshot,
                item.copy(
                    membershipId = item.membershipId.copy(
                        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "other"),
                    ),
                ),
            ),
        )
        assertNull(
            cloudMetadataPublicationScope(
                snapshot,
                item.copy(membershipId = item.membershipId.copy(sessionNamespace = KugouSessionNamespace.LITE)),
            ),
        )
        assertFalse(metadataEvidenceCanPublish(current, current.copy(generationKey = "standard:0:3")))
        assertTrue(metadataEvidenceCanPublish(current, current.copy()))
    }

    private fun purchasedRecord(
        title: String? = "Song",
        artist: String? = "Artist",
        album: String? = "Album",
        artwork: String? = null,
        renditionHashes: Map<AudioQuality, String> = mapOf(AudioQuality.Standard to STD),
        reportedQualities: Set<AudioQuality> = emptySet(),
    ): PurchasedSongRecord {
        val identity = AccountIdentity(AccountProvider.KUGOU, "purchased-user")
        val generation = SessionGeneration(1, KugouSessionNamespace.STANDARD)
        val track = PurchasedTrackIdentity(
            providerCatalogRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "22"),
            baseHash = STD,
            renditionHashes = renditionHashes,
            albumAudioId = 22,
            albumId = 44,
        )
        return PurchasedSongRecord(
            providerGoodsId = "goods-22",
            evidence = PurchasedContentEvidence(
                accountIdentity = identity,
                sessionGeneration = generation,
                backendNamespace = KugouSessionNamespace.STANDARD,
                trackIdentity = track,
                purchaseScope = PurchasedPurchaseScope.Single,
            ),
            title = title,
            artist = artist,
            albumName = album,
            artworkUri = artwork,
            reportedQualities = reportedQualities,
        )
    }

    private fun cloudItem(
        canonical: Song? = null,
        albumAudioId: String? = null,
        fileName: String = "provider-file.mp3",
        account: AccountIdentity = AccountIdentity(AccountProvider.KUGOU, "cloud-user"),
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    ): CloudProviderItem = CloudProviderItem(
        membershipId = CloudMembershipId(account, "kv-22", namespace),
        canonicalSong = canonical,
        providerHash = "0123456789abcdef0123456789abcdef",
        providerStandardHash = null,
        audioId = "11",
        albumAudioId = albumAudioId,
        rawFlag = null,
        sizeBytes = 1_000L,
        fileName = fileName,
        providerTitle = "Provider title",
        providerArtist = "Provider artist",
        providerAlbum = "Provider album",
        providerDurationMs = 215_000L,
        providerBitrateRaw = "4",
    )

    private fun canonicalSong(
        albumAudioId: Long,
        title: String,
        artist: String,
        album: String? = "Catalog album",
        artwork: String? = null,
        durationMs: Long? = null,
        quality: AudioQuality = AudioQuality.Unknown,
        access: PlaybackAccess = PlaybackAccess.Unresolved,
    ): Song = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            albumAudioId.toString(),
        ).canonicalId(),
        hash = null,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = artwork,
        durationMs = durationMs,
        quality = quality,
        playbackAccess = access,
        providerAlbumAudioId = albumAudioId.toString(),
        providerAlbumId = "44",
    )

    private companion object {
        const val STD = "0123456789abcdef0123456789abcdef"
        const val HQ = "1123456789abcdef0123456789abcdef"
        const val HI = "3123456789abcdef0123456789abcdef"
    }
}
