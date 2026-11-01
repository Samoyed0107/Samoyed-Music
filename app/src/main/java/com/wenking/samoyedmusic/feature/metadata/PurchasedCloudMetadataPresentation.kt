package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedAlbumRecord
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedContentEvidence
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPurchaseScope
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedSongRecord
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot

internal data class CloudMetadataPresentation(
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationLabel: String,
    val physicalSourceQuality: AudioQuality,
    val catalogHighestKnownQuality: AudioQuality,
    val vipStatus: MetadataVipStatus,
    val vipLabel: String?,
    val canonicalIdentityKey: String?,
) {
    val createsCatalogOrEntitlementAuthority: Boolean = false
    val createsPlaybackOrDownloadAuthority: Boolean = false
}

internal fun purchasedSongMetadataPresentation(
    record: PurchasedSongRecord,
    canonicalSong: Song? = null,
): SongMetadataPresentation {
    val exactCanonical = canonicalSong?.takeIf { purchasedRecordMatchesCanonicalSong(record, it) }
    val canonicalPresentation = exactCanonical?.let {
        songMetadataPresentation(it, MetadataQualityEvidence.CatalogWithoutDefaultStandard)
    }
    val reportedQuality = highestProviderQuality(record.reportedQualities)
    val highestKnownQuality = highestProviderQuality(
        listOfNotNull(
            reportedQuality.takeUnless { it == AudioQuality.Unknown },
            canonicalPresentation?.highestKnownQuality?.takeUnless { it == AudioQuality.Unknown },
        ).toSet(),
    )
    val playbackAccess = exactCanonical?.playbackAccess ?: PlaybackAccess.Unresolved
    return SongMetadataPresentation(
        title = metadataTitleLabel(record.title.knownText() ?: exactCanonical?.title),
        artist = metadataArtistLabel(record.artist.knownText() ?: exactCanonical?.artist),
        album = metadataAlbumLabel(record.albumName.knownText() ?: exactCanonical?.album),
        artworkUrl = metadataArtworkModel(exactCanonical?.artworkUrl) ?: metadataArtworkModel(record.artworkUri),
        durationLabel = metadataDurationLabel(exactCanonical?.durationMs),
        highestKnownQuality = highestKnownQuality,
        vipStatus = metadataVipStatus(playbackAccess),
        vipLabel = metadataVipBadgeLabel(playbackAccess),
        identityKey = "album-audio:${record.evidence.trackIdentity.albumAudioId}",
    )
}

internal fun purchasedRecordMatchesCanonicalSong(record: PurchasedSongRecord, song: Song): Boolean {
    val identity = record.evidence.trackIdentity
    if (canonicalAlbumAudioId(song) != identity.albumAudioId) return false
    val providerAlbumId = song.providerAlbumId?.trim()?.toLongOrNull()?.takeIf { it > 0L }
    return identity.albumId == null || providerAlbumId == null || identity.albumId == providerAlbumId
}

internal fun purchasedAlbumChildMetadataPresentation(
    evidence: PurchasedContentEvidence,
    canonicalSong: Song,
    purchasedAlbum: PurchasedAlbumRecord? = null,
): SongMetadataPresentation? {
    if (!purchasedAlbumChildMatchesCanonicalSong(evidence, canonicalSong)) return null
    if (purchasedAlbum != null) {
        val scope = evidence.purchaseScope as PurchasedPurchaseScope.AlbumChild
        if (purchasedAlbum.identity.providerCatalogRef != scope.purchasedAlbum) return null
        if (purchasedAlbum.authority() != evidence.authority()) return null
    }
    val presentation = songMetadataPresentation(
        canonicalSong,
        MetadataQualityEvidence.CatalogWithoutDefaultStandard,
    )
    return presentation.copy(
        artworkUrl = presentation.artworkUrl ?: metadataArtworkModel(purchasedAlbum?.artworkUri),
    )
}

internal fun purchasedAlbumChildMatchesCanonicalSong(
    evidence: PurchasedContentEvidence,
    song: Song,
): Boolean {
    val scope = evidence.purchaseScope as? PurchasedPurchaseScope.AlbumChild ?: return false
    val purchasedAlbumId = scope.purchasedAlbum.nativeId.toLongOrNull()?.takeIf { it > 0L } ?: return false
    val identity = evidence.trackIdentity
    if (identity.albumId != purchasedAlbumId) return false
    if (canonicalAlbumAudioId(song) != identity.albumAudioId) return false
    val canonicalAlbumId = song.providerAlbumId?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: return false
    return canonicalAlbumId == purchasedAlbumId
}

internal fun purchasedMetadataPublicationScope(record: PurchasedSongRecord): MetadataPublicationScope =
    MetadataPublicationScope(
        backend = record.evidence.backendNamespace.backend,
        identityKey = "album-audio:${record.evidence.trackIdentity.albumAudioId}",
        accountKey = metadataAccountKey(record.evidence.accountIdentity),
        generationKey = metadataGenerationKey(record.evidence.sessionGeneration),
    )

internal fun cloudMetadataPresentation(item: CloudProviderItem): CloudMetadataPresentation {
    val exactCanonical = cloudCanonicalSongOrNull(item)
    val canonicalPresentation = exactCanonical?.let {
        songMetadataPresentation(it, MetadataQualityEvidence.CatalogWithoutDefaultStandard)
    }
    return CloudMetadataPresentation(
        title = metadataTitleLabel(item.providerTitle.knownText() ?: exactCanonical?.title.knownText() ?: item.fileName.knownText()),
        artist = metadataArtistLabel(item.providerArtist.knownText() ?: exactCanonical?.artist),
        album = metadataAlbumLabel(item.providerAlbum.knownText() ?: exactCanonical?.album),
        artworkUrl = canonicalPresentation?.artworkUrl,
        durationLabel = metadataDurationLabel(
            item.providerDurationMs?.takeIf { it > 0L } ?: exactCanonical?.durationMs?.takeIf { it > 0L },
        ),
        physicalSourceQuality = AudioQuality.Unknown,
        catalogHighestKnownQuality = canonicalPresentation?.highestKnownQuality ?: AudioQuality.Unknown,
        vipStatus = canonicalPresentation?.vipStatus ?: MetadataVipStatus.Unknown,
        vipLabel = canonicalPresentation?.vipLabel,
        canonicalIdentityKey = canonicalPresentation?.identityKey,
    )
}

internal fun cloudCanonicalSongOrNull(item: CloudProviderItem): Song? {
    val cloudAlbumAudioId = item.albumAudioId
        ?.trim()
        ?.takeIf { it.matches(POSITIVE_PROVIDER_ID) }
        ?.toLongOrNull()
        ?: return null
    val song = item.canonicalSong ?: return null
    return song.takeIf { canonicalAlbumAudioId(it) == cloudAlbumAudioId }
}

internal fun cloudMetadataPublicationScope(
    snapshot: CloudReadSnapshot,
    item: CloudProviderItem,
): MetadataPublicationScope? {
    if (item.membershipId.accountIdentity != snapshot.accountIdentity) return null
    if (item.membershipId.sessionNamespace != snapshot.sessionGeneration.namespace) return null
    return MetadataPublicationScope(
        backend = snapshot.sessionGeneration.namespace.backend,
        identityKey = "cloud:${item.membershipId.sessionNamespace.storageToken}:${item.membershipId.providerKvId}",
        accountKey = metadataAccountKey(snapshot.accountIdentity),
        generationKey = metadataGenerationKey(snapshot.sessionGeneration),
    )
}

private fun canonicalAlbumAudioId(song: Song): Long? {
    song.providerAlbumAudioId
        ?.trim()
        ?.takeIf { it.matches(POSITIVE_PROVIDER_ID) }
        ?.toLongOrNull()
        ?.let { return it }
    val ref = RemoteCatalogRef.parseCanonicalId(song.id) ?: return null
    if (ref.provider != RemoteCatalogProvider.Kugou || ref.entityKind != RemoteCatalogEntityKind.Song) return null
    return ref.nativeId.takeIf { it.matches(POSITIVE_PROVIDER_ID) }?.toLongOrNull()
}

private fun highestProviderQuality(qualities: Set<AudioQuality>): AudioQuality =
    AudioQuality.providerRequestable.lastOrNull { it in qualities } ?: AudioQuality.Unknown

private fun metadataAccountKey(identity: AccountIdentity): String =
    "${identity.provider.name}:${identity.nativeUserId}"

private fun metadataGenerationKey(generation: SessionGeneration): String =
    "${generation.namespace.storageToken}:${generation.runtimeIncarnation.value}:${generation.value}"

private fun String?.knownText(): String? = this?.trim()?.takeIf(String::isNotEmpty)

private val POSITIVE_PROVIDER_ID = Regex("[1-9][0-9]*")
