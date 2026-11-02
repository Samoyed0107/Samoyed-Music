package com.wenking.samoyedmusic.feature.cloud

import com.google.gson.Gson
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadLocalAsset
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadMutationBoundary
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadProviderCommitHint
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadReconciliationBaseline
import com.wenking.samoyedmusic.feature.cloud.provider.cloudUploadAuthorityBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudUploadAttributionPersistenceTest {
    @Test
    fun mutationAttributionBaseline_survivesTaskJsonRoundTrip() {
        val context = context()
        val task = task(
            CloudUploadReconciliationBaseline(
                authority = context.cloudUploadAuthorityBinding(),
                stableAssetId = "external:1",
                fingerprintMd5 = "abcdef0123456789abcdef0123456789",
                fingerprintSizeBytes = 4L,
                preExistingFilenameSizeMembershipIds = listOf("kv-old"),
                filenameSizeEvidenceComplete = true,
            ),
        )

        val restored = Gson().fromJson(Gson().toJson(task), CloudUploadTask::class.java)

        assertEquals(listOf("kv-old"), restored.reconciliationBaseline?.preExistingFilenameSizeMembershipIds)
        val restoredBaseline = requireNotNull(restored.reconciliationBaseline)
        assertTrue(restoredBaseline.authority.matches(context))
        assertEquals("external:1", restoredBaseline.stableAssetId)
        assertEquals("abcdef0123456789abcdef0123456789", restoredBaseline.fingerprintMd5)
        assertEquals(4L, restoredBaseline.fingerprintSizeBytes)
        assertEquals(CloudUploadMutationBoundary.PossiblyCommitted, restored.mutationBoundary)
        assertEquals("kv-upload", restored.providerCommitHint?.providerKvId)
        assertEquals(10L, restored.providerCommitHint?.providerListVersion)
    }

    @Test
    fun oldTaskWithoutAttributionBaseline_remainsReadableAndBaselineIsAbsent() {
        val restored = Gson().fromJson(Gson().toJson(task(null)), CloudUploadTask::class.java)

        assertNull(restored.reconciliationBaseline)
        assertNull(restored.providerCommitHint)
        assertEquals(CloudUploadPhase.Ambiguous, restored.phase)
    }

    private fun task(baseline: CloudUploadReconciliationBaseline?) = CloudUploadTask(
        taskId = "task-1",
        accountNativeId = "upload-user",
        namespaceToken = context().sessionNamespace.storageToken,
        admittedGeneration = 7L,
        asset = CloudUploadLocalAsset(
            stableAssetId = "external:1",
            contentLocation = "content://media/external/audio/media/1",
            displayName = "Upload song",
            artist = "Artist",
            extension = "mp3",
            expectedSizeBytes = 4L,
            durationMs = 180_000L,
            providerAlbumAudioId = 123L,
        ),
        phase = CloudUploadPhase.Ambiguous,
        bytesUploaded = 4L,
        totalBytes = 4L,
        md5 = "abcdef0123456789abcdef0123456789",
        fingerprintSizeBytes = 4L,
        mutationBoundary = CloudUploadMutationBoundary.PossiblyCommitted,
        reconciliationBaseline = baseline,
        providerCommitHint = baseline?.let { CloudUploadProviderCommitHint("kv-upload", 10L) },
    )

    private fun context() = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "upload-user"),
        sessionGeneration = SessionGeneration(7),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { error("unused") },
    )
}
