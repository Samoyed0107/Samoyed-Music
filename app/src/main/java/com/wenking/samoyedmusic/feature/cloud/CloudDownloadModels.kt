package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.download.ProviderNativeCloudDownloadIdentity

data class CloudDownloadIntent(
    val requestIdentity: DownloadRequestIdentity,
    val presentation: ManagedDownloadPresentationMetadata,
)

fun cloudDownloadIntent(
    backend: KugouBackend,
    snapshot: CloudReadSnapshot,
    item: CloudProviderItem,
): CloudDownloadIntent? {
    val expectedNamespace = when (backend) {
        KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
        KugouBackend.LITE -> KugouSessionNamespace.LITE
    }
    if (snapshot.sessionGeneration.namespace != expectedNamespace) return null
    if (item.membershipId.sessionNamespace != expectedNamespace) return null
    if (snapshot.accountIdentity != item.membershipId.accountIdentity) return null
    val hash = item.providerHash?.trim()?.lowercase()
        ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
        ?: return null
    val expectedSize = item.sizeBytes?.takeIf { it > 0L }
    val native = ProviderNativeCloudDownloadIdentity(
        backend = backend,
        accountIdentity = snapshot.accountIdentity,
        sessionGeneration = snapshot.sessionGeneration,
        providerKvId = item.membershipId.providerKvId,
        providerHash = hash,
        fileName = item.fileName?.trim()?.takeIf(String::isNotEmpty),
        expectedFileSize = expectedSize,
        audioId = item.audioId?.trim()?.takeIf(String::isNotEmpty),
        albumAudioId = item.albumAudioId?.trim()?.takeIf(String::isNotEmpty),
        durationMs = item.providerDurationMs?.takeIf { it >= 0L } ?: item.canonicalSong?.durationMs,
        bitrate = item.providerBitrateRaw?.trim()?.toIntOrNull()?.takeIf { it >= 0 },
    )
    val title = item.providerTitle?.trim()?.takeIf(String::isNotEmpty)
        ?: item.canonicalSong?.title?.takeIf(String::isNotBlank)
        ?: item.fileName?.substringBeforeLast('.')?.trim()?.takeIf(String::isNotEmpty)
        ?: "云盘文件"
    val artist = item.providerArtist?.trim()?.takeIf(String::isNotEmpty)
        ?: item.canonicalSong?.artist?.takeIf(String::isNotBlank)
        ?: "未知艺术家"
    val album = item.providerAlbum?.trim()?.takeIf(String::isNotEmpty)
        ?: item.canonicalSong?.album?.takeIf(String::isNotBlank)
    return CloudDownloadIntent(
        requestIdentity = DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Unknown,
            providerContentKey = hash,
            nativeCloud = native,
            backendProvenance = native.provenance,
        ),
        presentation = ManagedDownloadPresentationMetadata(
            title = title,
            artist = artist,
            album = album,
            artworkUrl = item.canonicalSong?.artworkUrl,
            durationMs = native.durationMs,
        ),
    )
}
