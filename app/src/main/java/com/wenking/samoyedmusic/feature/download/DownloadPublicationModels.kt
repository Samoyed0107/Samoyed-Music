package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class ManagedDownloadPublicationRequest(
    val managedDownloadId: String,
    val artifact: ValidatedDownloadArtifact,
    val presentation: ManagedDownloadPresentationMetadata,
) {
    init {
        require(managedDownloadId.isNotBlank())
    }
}

data class MediaStorePublicationTicket(val assetKey: MediaStoreAssetKey)

sealed interface MediaStoreAssetInspection {
    data class Present(
        val sizeBytes: Long?,
        val isPending: Boolean,
        val ownerPackageName: String? = null,
        val relativePath: String? = null,
    ) : MediaStoreAssetInspection

    data object Missing : MediaStoreAssetInspection
    data class Unverified(val detail: String? = null) : MediaStoreAssetInspection
}

sealed interface MediaStoreDeleteResult {
    data object Deleted : MediaStoreDeleteResult
    data object Missing : MediaStoreDeleteResult
    data class Failure(val detail: String? = null) : MediaStoreDeleteResult
}

interface ManagedDownloadMediaStoreGateway {
    fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket
    fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long
    fun finalize(ticket: MediaStorePublicationTicket): Int
    fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection
    fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult

    /**
     * Deletes only pending rows that the platform can prove belong to this app and the dedicated
     * Samoyed Music publication path. Finalized rows are deliberately outside orphan cleanup.
     */
    fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int
}

fun managedDownloadDisplayName(request: ManagedDownloadPublicationRequest): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(request.artifact.requestIdentity.stableId.toByteArray(StandardCharsets.UTF_8))
        .take(6)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    val artist = sanitizeManagedDownloadFileNamePart(request.presentation.artist)
    val title = sanitizeManagedDownloadFileNamePart(request.presentation.title)
    val base = listOf(artist, title)
        .filter(String::isNotBlank)
        .joinToString(" - ")
        .takeIf(String::isNotBlank)
        ?: "song"
    return "$base [$digest].${request.artifact.extension}"
}

private fun sanitizeManagedDownloadFileNamePart(value: String): String = value
    .trim()
    .replace(Regex("[\\u0000-\\u001f\\\\/:*?\"<>|]"), "_")
    .trim(' ', '.')
    .take(100)
    .ifBlank { "unknown" }
