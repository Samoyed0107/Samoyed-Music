package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

@JvmInline
value class VideoDownloadOperationId(val value: String) {
    init {
        require(value.matches(Regex("[A-Za-z0-9._-]{16,128}"))) {
            "Video Download operation identity is not safe for durable/platform storage."
        }
    }

    companion object {
        fun new(): VideoDownloadOperationId =
            VideoDownloadOperationId("vdo_${UUID.randomUUID().toString().replace("-", "")}")

        internal fun legacyFromIdentity(identity: VideoDownloadIdentity): VideoDownloadOperationId =
            VideoDownloadOperationId("vdo_legacy_${sha256Hex(identity.legacyOperationIdentityBytes()).take(32)}")
    }
}

/** Immutable provider/rendition evidence used by managed Video Download. */
data class VideoDownloadRenditionIdentity(
    val providerFamily: RemoteCatalogProvider,
    val codecFamily: String?,
    val providerTier: String?,
    val width: Int?,
    val height: Int?,
    val bitrate: Long?,
    val declaredFileSize: Long?,
    val providerHash: String?,
    val containerFamily: String?,
    val backend: KugouBackend = KugouBackend.STANDARD,
    val liteSearchMvHash: String? = null,
) {
    init {
        require(codecFamily == null || codecFamily.isNotBlank())
        require(providerTier == null || providerTier.isNotBlank())
        require(width == null || width >= 0)
        require(height == null || height >= 0)
        require(bitrate == null || bitrate >= 0L)
        require(declaredFileSize == null || declaredFileSize >= 0L)
        require(providerHash == null || providerHash.isNotBlank())
        require(containerFamily == null || containerFamily.isNotBlank())
    }

    companion object {
        fun from(rendition: VideoRendition) = VideoDownloadRenditionIdentity(
            providerFamily = rendition.providerFamily,
            codecFamily = rendition.codecFamily,
            providerTier = rendition.providerTier,
            width = rendition.width,
            height = rendition.height,
            bitrate = rendition.bitrate,
            declaredFileSize = rendition.filesize,
            providerHash = rendition.providerHash,
            containerFamily = rendition.containerFamily,
            backend = rendition.backend,
            liteSearchMvHash = rendition.liteSearchMvHash,
        )
    }
}

/**
 * Durable Video Download identity. Ephemeral source URLs never participate in this value.
 */
data class VideoDownloadIdentity(
    val videoRef: RemoteCatalogRef,
    val rendition: VideoDownloadRenditionIdentity,
    val expectedTotalBytes: Long?,
) {
    init {
        require(videoRef.entityKind == RemoteCatalogEntityKind.Video) {
            "Video Download requires canonical Video identity."
        }
        require(videoRef.provider == rendition.providerFamily) {
            "Video Download rendition provider must match canonical Video identity."
        }
        require(expectedTotalBytes == null || expectedTotalBytes >= 0L)
    }

    internal fun canonicalIdentityBytes(): ByteArray {
        val sink = ByteArrayOutputStream()
        DataOutputStream(sink).use { output ->
            output.writeCanonicalString("samoyed-video-download-identity")
            output.writeInt(VIDEO_DOWNLOAD_IDENTITY_SCHEMA_VERSION)
            output.writeCanonicalString(videoRef.canonicalId())
            output.writeCanonicalString(rendition.providerFamily.namespace)
            output.writeNullableCanonicalString(rendition.codecFamily?.normalizedEvidence())
            output.writeNullableCanonicalString(rendition.providerTier?.normalizedEvidence())
            output.writeNullableInt(rendition.width)
            output.writeNullableInt(rendition.height)
            output.writeNullableLong(rendition.bitrate)
            output.writeNullableLong(rendition.declaredFileSize)
            output.writeNullableCanonicalString(rendition.providerHash?.normalizedEvidence())
            output.writeNullableCanonicalString(rendition.containerFamily?.normalizedEvidence())
            output.writeNullableLong(expectedTotalBytes)
            // Preserve existing Standard IDs and legacy records byte-for-byte. Lite has an
            // explicit namespace even when the provider hash and all file metadata coincide.
            if (rendition.backend == KugouBackend.LITE) {
                output.writeCanonicalString("lite-video-download-v1")
                output.writeNullableCanonicalString(rendition.liteSearchMvHash?.normalizedEvidence())
            }
        }
        return sink.toByteArray()
    }

    val managedVideoDownloadId: String
        get() = "video_${sha256Hex(canonicalIdentityBytes()).take(32)}"

    fun toVideoRendition(): VideoRendition = VideoRendition(
        videoRef = videoRef,
        providerFamily = rendition.providerFamily,
        codecFamily = rendition.codecFamily,
        providerTier = rendition.providerTier,
        width = rendition.width,
        height = rendition.height,
        bitrate = rendition.bitrate,
        filesize = rendition.declaredFileSize,
        providerHash = rendition.providerHash,
        containerFamily = rendition.containerFamily,
        backend = rendition.backend,
        liteSearchMvHash = rendition.liteSearchMvHash,
    )

    companion object {
        fun from(rendition: VideoRendition, expectedTotalBytes: Long?): VideoDownloadIdentity = VideoDownloadIdentity(
            videoRef = rendition.videoRef,
            rendition = VideoDownloadRenditionIdentity.from(rendition),
            expectedTotalBytes = expectedTotalBytes,
        )
    }
}

data class VideoDownloadSourceDescriptor(
    val identity: VideoDownloadIdentity,
    val sourceCandidates: List<String>,
    val expectedTotalBytes: Long?,
    val containerFamily: String,
    val extension: String,
    val mimeType: String,
    /** Live only: not part of VideoDownloadIdentity, repository encoding or resume checkpoints. */
    val isCurrentAuthority: () -> Boolean = { true },
) {
    init {
        require(sourceCandidates.all(String::isNotBlank))
        require(sourceCandidates.distinct().size == sourceCandidates.size)
        require(expectedTotalBytes == null || expectedTotalBytes >= 0L)
        require(identity.expectedTotalBytes == expectedTotalBytes) {
            "Resolved total-byte evidence must match Video Download identity evidence."
        }
        require(containerFamily.isNotBlank())
        require(extension.isNotBlank())
        require(mimeType.isNotBlank())
    }
}

data class VideoDownloadPartialDescriptor(
    val identity: VideoDownloadIdentity,
    val expectedTotalBytes: Long?,
    val bytesStored: Long,
) {
    init {
        require(expectedTotalBytes == null || expectedTotalBytes >= 0L)
        require(bytesStored >= 0L)
        require(identity.expectedTotalBytes == expectedTotalBytes)
        expectedTotalBytes?.let { require(bytesStored <= it) }
    }

    fun isCompatibleWith(source: VideoDownloadSourceDescriptor): Boolean {
        val previousTotal = expectedTotalBytes ?: return false
        val resolvedTotal = source.expectedTotalBytes ?: return false
        return identity == source.identity &&
            previousTotal == resolvedTotal &&
            bytesStored <= previousTotal
    }

    companion object {
        fun from(source: VideoDownloadSourceDescriptor, bytesStored: Long) = VideoDownloadPartialDescriptor(
            identity = source.identity,
            expectedTotalBytes = source.expectedTotalBytes,
            bytesStored = bytesStored,
        )
    }
}

data class VideoDownloadTransferState(
    val identity: VideoDownloadIdentity,
    val bytesTransferred: Long,
    val expectedBytes: Long?,
    val partial: VideoDownloadPartialDescriptor?,
) {
    init {
        require(bytesTransferred >= 0L)
        require(expectedBytes == null || expectedBytes >= 0L)
    }
}

sealed interface VideoDownloadTransferFailure {
    data class Network(val detail: String? = null) : VideoDownloadTransferFailure
    data class InvalidRange(val detail: String) : VideoDownloadTransferFailure
    data class PrematureEof(val expected: Long, val actual: Long) : VideoDownloadTransferFailure
    data class SizeMismatch(val expected: Long, val actual: Long) : VideoDownloadTransferFailure
    data class Io(val detail: String? = null) : VideoDownloadTransferFailure
    data object NoSourceCandidate : VideoDownloadTransferFailure
}

sealed interface VideoDownloadTransferResult {
    val state: VideoDownloadTransferState

    data class BytesComplete(override val state: VideoDownloadTransferState) : VideoDownloadTransferResult
    data class AwaitingValidation(override val state: VideoDownloadTransferState) : VideoDownloadTransferResult
    data class Paused(override val state: VideoDownloadTransferState) : VideoDownloadTransferResult
    data class Cancelled(override val state: VideoDownloadTransferState) : VideoDownloadTransferResult
    data class Failed(
        override val state: VideoDownloadTransferState,
        val failure: VideoDownloadTransferFailure,
    ) : VideoDownloadTransferResult
}

data class VideoDownloadPresentation(
    val title: String,
    val durationMs: Long?,
) {
    init {
        require(title.isNotBlank())
        require(durationMs == null || durationMs >= 0L)
    }
}

enum class VideoDownloadAttemptPhase {
    Ready,
    Resolving,
    TransferInProgress,
    Paused,
    TransferBytesComplete,
    PublishingIntent,
    MediaStorePending,
    PublishedAwaitingDurableCommit,
    FailedSource,
    FailedTransfer,
    FailedPublish,
    CleanupRequired,
}

data class VideoOwnedMediaStoreAsset(
    val volumeName: String,
    val mediaStoreId: Long?,
    val contentUri: String,
) {
    init {
        require(volumeName.isNotBlank())
        require(mediaStoreId == null || mediaStoreId >= 0L)
        require(contentUri.isNotBlank())
    }
}

data class VideoPublishedAsset(
    val volumeName: String,
    val mediaStoreId: Long,
    val contentUri: String,
    val byteSize: Long,
) {
    init {
        require(volumeName.isNotBlank())
        require(mediaStoreId >= 0L)
        require(contentUri.isNotBlank())
        require(byteSize > 0L)
    }
}

data class VideoDownloadAttempt(
    val operationId: VideoDownloadOperationId,
    val managedVideoDownloadId: String,
    val identity: VideoDownloadIdentity,
    val presentation: VideoDownloadPresentation,
    val partialPath: String,
    val phase: VideoDownloadAttemptPhase,
    val partial: VideoDownloadPartialDescriptor? = null,
    val publicationIntent: VideoDownloadPublicationIntent? = null,
    val ownedMediaStoreAsset: VideoOwnedMediaStoreAsset? = null,
    val publishedAsset: VideoPublishedAsset? = null,
    val updatedAtEpochMillis: Long,
    val failureDetail: String? = null,
    val sourceRefreshFailures: Int = 0,
) {
    init {
        require(sourceRefreshFailures >= 0)
        require(managedVideoDownloadId == identity.managedVideoDownloadId)
        require(partialPath.isNotBlank())
        require(updatedAtEpochMillis >= 0L)
        partial?.let { require(it.identity == identity) }
        publicationIntent?.let { intent ->
            require(intent.managedVideoDownloadId == managedVideoDownloadId)
            require(intent.expectedTotalBytes == identity.expectedTotalBytes)
            require(intent.containerFamily == identity.rendition.containerFamily?.normalizedEvidence())
        }
        if (phase == VideoDownloadAttemptPhase.PublishingIntent) {
            require(publicationIntent != null) { "PublishingIntent requires durable publication locator evidence." }
            require(ownedMediaStoreAsset == null)
            require(publishedAsset == null)
        }
        if (phase == VideoDownloadAttemptPhase.MediaStorePending ||
            phase == VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit
        ) {
            require(publicationIntent != null) { "$phase requires durable publication intent evidence." }
            require(ownedMediaStoreAsset != null) { "$phase requires an exact owned MediaStore asset." }
        }
        if (phase == VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit) {
            require(publishedAsset != null)
        }
        publishedAsset?.let { published ->
            val owned = requireNotNull(ownedMediaStoreAsset) { "A finalized Video asset requires its owned MediaStore handle." }
            require(published.volumeName == owned.volumeName)
            require(owned.mediaStoreId != null && published.mediaStoreId == owned.mediaStoreId)
            require(published.contentUri == owned.contentUri)
        }
    }
}

data class CompletedVideoDownload(
    val operationId: VideoDownloadOperationId,
    val managedVideoDownloadId: String,
    val identity: VideoDownloadIdentity,
    val presentation: VideoDownloadPresentation,
    val asset: VideoPublishedAsset,
    val completedAtEpochMillis: Long,
) {
    init {
        require(managedVideoDownloadId == identity.managedVideoDownloadId)
        require(completedAtEpochMillis >= 0L)
        identity.expectedTotalBytes?.let { require(asset.byteSize == it) }
    }
}

data class VideoDownloadPersistentState(
    val activeAttemptsById: Map<String, VideoDownloadAttempt> = emptyMap(),
    val completedById: Map<String, CompletedVideoDownload> = emptyMap(),
)

data class VideoDownloadPublicationIntent(
    val managedVideoDownloadId: String,
    val publicationToken: String,
    val collectionUri: String,
    val volumeName: String,
    val relativePath: String,
    val pendingDisplayName: String,
    val finalDisplayName: String,
    val containerFamily: String,
    val extension: String,
    val mimeType: String,
    val presentation: VideoDownloadPresentation,
    val expectedTotalBytes: Long,
) {
    init {
        require(managedVideoDownloadId.matches(Regex("[A-Za-z0-9._-]+")))
        require(publicationToken.matches(Regex("[A-Za-z0-9_-]{16,128}")))
        require(collectionUri.isNotBlank())
        require(volumeName.isNotBlank())
        require(relativePath.isNotBlank())
        require(pendingDisplayName.isNotBlank())
        require(finalDisplayName.isNotBlank())
        require(pendingDisplayName != finalDisplayName)
        require(containerFamily.isNotBlank())
        require(extension.isNotBlank())
        require(mimeType.isNotBlank())
        require(expectedTotalBytes > 0L)
    }
}

sealed interface VideoDownloadPendingLookup {
    data object None : VideoDownloadPendingLookup
    data class One(val asset: VideoOwnedMediaStoreAsset) : VideoDownloadPendingLookup
    data class Ambiguous(val matches: Int) : VideoDownloadPendingLookup {
        init {
            require(matches > 1)
        }
    }
}

sealed interface VideoOwnedPublicationLookup {
    data object Missing : VideoOwnedPublicationLookup
    data class Pending(val asset: VideoOwnedMediaStoreAsset) : VideoOwnedPublicationLookup
    data class Published(val asset: VideoPublishedAsset) : VideoOwnedPublicationLookup
    data class Inconsistent(val detail: String) : VideoOwnedPublicationLookup {
        init {
            require(detail.isNotBlank())
        }
    }
}

interface VideoDownloadPublisher {
    /** Name persisted before insert, so recovery never depends on the device's current OS version. */
    fun pendingDisplayName(token: String, extension: String): String = ".samoyed_pending_$token.$extension"
    fun createPending(intent: VideoDownloadPublicationIntent): VideoOwnedMediaStoreAsset
    fun findPending(intent: VideoDownloadPublicationIntent): VideoDownloadPendingLookup
    fun inspectOwned(
        asset: VideoOwnedMediaStoreAsset,
        intent: VideoDownloadPublicationIntent,
    ): VideoOwnedPublicationLookup = VideoOwnedPublicationLookup.Inconsistent(
        "Owned Video publication inspection is unavailable.",
    )
    fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long
    fun finalizePending(
        asset: VideoOwnedMediaStoreAsset,
        intent: VideoDownloadPublicationIntent,
        byteSize: Long,
    ): VideoPublishedAsset
    fun delete(asset: VideoOwnedMediaStoreAsset): Boolean
}

internal const val VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME = "external_primary"
internal const val VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI = "content://media/external_primary/video/media"
internal const val VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH = "Movies/Samoyed Music/Downloads/"

internal fun VideoDownloadIdentity.publicationExtension(): String? = when (rendition.containerFamily?.lowercase(Locale.ROOT)) {
    "mp4" -> "mp4"
    "m4v" -> "m4v"
    else -> null
}

internal fun VideoDownloadIdentity.publicationMimeType(): String? = when (rendition.containerFamily?.lowercase(Locale.ROOT)) {
    "mp4", "m4v" -> "video/mp4"
    else -> null
}

private const val VIDEO_DOWNLOAD_IDENTITY_SCHEMA_VERSION = 2
private const val VIDEO_DOWNLOAD_OPERATION_IDENTITY_SCHEMA_VERSION = 1
private val HEX_DIGITS = "0123456789abcdef".toCharArray()

private fun String.normalizedEvidence(): String = trim().lowercase(Locale.ROOT)

private fun DataOutputStream.writeCanonicalString(value: String) {
    val bytes = value.toByteArray(StandardCharsets.UTF_8)
    writeInt(bytes.size)
    write(bytes)
}

private fun DataOutputStream.writeNullableCanonicalString(value: String?) {
    writeBoolean(value != null)
    if (value != null) writeCanonicalString(value)
}

private fun DataOutputStream.writeNullableInt(value: Int?) {
    writeBoolean(value != null)
    if (value != null) writeInt(value)
}

private fun DataOutputStream.writeNullableLong(value: Long?) {
    writeBoolean(value != null)
    if (value != null) writeLong(value)
}

private fun sha256Hex(value: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value)
    return CharArray(digest.size * 2).also { output ->
        digest.forEachIndexed { index, byte ->
            val unsigned = byte.toInt() and 0xff
            output[index * 2] = HEX_DIGITS[unsigned ushr 4]
            output[index * 2 + 1] = HEX_DIGITS[unsigned and 0x0f]
        }
    }.concatToString()
}

private fun VideoDownloadIdentity.legacyOperationIdentityBytes(): ByteArray {
    val sink = ByteArrayOutputStream()
    DataOutputStream(sink).use { output ->
        output.writeCanonicalString("samoyed-video-download-operation-identity")
        output.writeInt(VIDEO_DOWNLOAD_OPERATION_IDENTITY_SCHEMA_VERSION)
        output.writeCanonicalString(videoRef.canonicalId())
        output.writeCanonicalString(rendition.providerFamily.namespace)
        output.writeNullableCanonicalString(rendition.codecFamily?.normalizedEvidence())
        output.writeNullableCanonicalString(rendition.providerTier?.normalizedEvidence())
        output.writeNullableInt(rendition.width)
        output.writeNullableInt(rendition.height)
        output.writeNullableLong(rendition.bitrate)
        output.writeNullableLong(rendition.declaredFileSize)
        output.writeNullableCanonicalString(rendition.providerHash?.normalizedEvidence())
    }
    return sink.toByteArray()
}
