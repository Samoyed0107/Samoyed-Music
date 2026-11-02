package com.wenking.samoyedmusic.feature.cloud.provider

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

data class CloudUploadAuthorityBinding(
    val accountIdentity: AccountIdentity,
    val sessionNamespace: KugouSessionNamespace,
    val sessionGeneration: SessionGeneration,
) {
    fun matches(context: AuthenticatedRequestContext): Boolean =
        accountIdentity == context.accountIdentity &&
            sessionNamespace == context.sessionNamespace &&
            sessionGeneration == context.sessionGeneration &&
            context.sessionGeneration.namespace == context.sessionNamespace
}

fun AuthenticatedRequestContext.cloudUploadAuthorityBinding(): CloudUploadAuthorityBinding =
    CloudUploadAuthorityBinding(accountIdentity, sessionNamespace, sessionGeneration)

data class CloudUploadLocalAsset(
    val stableAssetId: String,
    val contentLocation: String,
    val displayName: String,
    val artist: String,
    val extension: String,
    val expectedSizeBytes: Long?,
    val durationMs: Long,
    val providerAlbumAudioId: Long? = null,
) {
    init {
        require(stableAssetId.isNotBlank())
        require(contentLocation.isNotBlank())
        require(displayName.isNotBlank())
        require(extension.matches(Regex("[A-Za-z0-9]{1,16}")))
        require(expectedSizeBytes == null || expectedSizeBytes >= 0L)
        require(durationMs >= 0L)
        require(providerAlbumAudioId == null || providerAlbumAudioId > 0L)
    }
}

data class CloudUploadFingerprint(
    val md5: String,
    val sizeBytes: Long,
    val tail64KiB: ByteArray,
) {
    init {
        require(md5.matches(Regex("[0-9a-f]{32}")))
        require(sizeBytes > 0L)
        require(tail64KiB.size <= 64 * 1024)
    }
}

data class CloudUploadReconciliationBaseline(
    val authority: CloudUploadAuthorityBinding,
    val stableAssetId: String,
    val fingerprintMd5: String,
    val fingerprintSizeBytes: Long,
    val preExistingFilenameSizeMembershipIds: List<String>,
    val filenameSizeEvidenceComplete: Boolean,
) {
    init {
        require(stableAssetId.isNotBlank())
        require(fingerprintMd5.matches(Regex("[0-9a-f]{32}")))
        require(fingerprintSizeBytes > 0L)
        require(preExistingFilenameSizeMembershipIds.size <= 64)
        require(preExistingFilenameSizeMembershipIds.all(String::isNotBlank))
    }

    fun matches(
        context: AuthenticatedRequestContext,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
    ): Boolean =
        authority.matches(context) &&
            stableAssetId == asset.stableAssetId &&
            fingerprintMd5 == fingerprint.md5 &&
            fingerprintSizeBytes == fingerprint.sizeBytes
}

interface CloudUploadAssetReader {
    suspend fun fingerprint(asset: CloudUploadLocalAsset): Result<CloudUploadFingerprint>
    suspend fun streamParts(
        asset: CloudUploadLocalAsset,
        partSizeBytes: Int,
        onPart: suspend (partNumber: Int, bytes: ByteArray, totalBytesRead: Long) -> Unit,
    ): Result<CloudUploadFingerprint>
}

enum class CloudUploadPhase {
    Preparing, Hashing, Authorizing, Uploading, Finalizing, AddingFiles, Reconciling,
    Succeeded, Failed, Cancelled, Ambiguous,
}

enum class CloudUploadMutationBoundary {
    PossiblyCommitted,
}

data class CloudUploadProgress(
    val phase: CloudUploadPhase,
    val bytesUploaded: Long = 0L,
    val totalBytes: Long? = null,
)

data class CloudUploadProviderCommitHint(
    val providerKvId: String?,
    val providerListVersion: Long?,
)

sealed interface CloudUploadOutcome {
    data class Succeeded(val membership: CloudProviderItem, val fingerprint: CloudUploadFingerprint) : CloudUploadOutcome
    data class AlreadyPresent(val membership: CloudProviderItem, val fingerprint: CloudUploadFingerprint) : CloudUploadOutcome
    data class Failed(val message: String, val fingerprint: CloudUploadFingerprint? = null) : CloudUploadOutcome
    data class Ambiguous(
        val message: String,
        val fingerprint: CloudUploadFingerprint,
        val providerCommitHint: CloudUploadProviderCommitHint? = null,
    ) : CloudUploadOutcome
}

interface CloudUploadRepository {
    suspend fun upload(
        context: AuthenticatedRequestContext,
        asset: CloudUploadLocalAsset,
        onMutationBoundary: (CloudUploadFingerprint, CloudUploadReconciliationBaseline) -> Boolean = { _, _ -> true },
        onProviderCommitHint: (CloudUploadProviderCommitHint) -> Boolean = { true },
        onProgress: (CloudUploadProgress) -> Unit,
    ): CloudUploadOutcome

    suspend fun reconcile(
        context: AuthenticatedRequestContext,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        baseline: CloudUploadReconciliationBaseline? = null,
        providerCommitHint: CloudUploadProviderCommitHint? = null,
    ): CloudUploadOutcome
}
