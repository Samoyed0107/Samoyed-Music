package com.wenking.samoyedmusic.feature.download.data.persistence

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.RuntimeSessionIncarnation
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.DownloadSourceDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadSourceRepository
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import com.wenking.samoyedmusic.feature.download.DownloadTransferCommand
import com.wenking.samoyedmusic.feature.download.DownloadTransferControl
import com.wenking.samoyedmusic.feature.download.DownloadTransferEngine
import com.wenking.samoyedmusic.feature.download.DownloadTransferResult
import com.wenking.samoyedmusic.feature.download.DownloadTransferTransport
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttempt
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.download.PreparedStandardTransferSource
import com.wenking.samoyedmusic.feature.download.ProviderNativeCloudDownloadIdentity
import com.wenking.samoyedmusic.feature.download.VipPreparationAuthority
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedDownloadSchemaV4PurchasedCompatibilityIntegrationTest {
    @Test
    fun legacySchemasOneThroughThreeReadAndRewriteAsV4WithoutLosingPurchasedState() {
        for (schema in 1..3) {
            val file = MemoryStateFile()
            AtomicFileManagedDownloadRepository(file).putAttempt(purchasedAttempt())
            file.committed = requireNotNull(file.committed)
                .replace("\"schemaVersion\":4", "\"schemaVersion\":$schema")

            val reopened = AtomicFileManagedDownloadRepository(file)
            val restored = reopened.getAttempt(PURCHASED_ID)!!
            assertEquals(purchasedRequest(), restored.requestIdentity)
            assertEquals(4L, restored.partialDescriptor?.bytesStored)
            assertEquals(PURCHASED_ACCOUNT_NAMESPACE, restored.accountNamespace)

            reopened.putAttempt(restored)
            assertTrue(requireNotNull(file.committed).contains("\"schemaVersion\":4"))
        }
    }

    @Test
    fun schema3PurchasedAndCloudTasksRoundTripTogetherAndFutureSchemaFailsWithoutOverwrite() {
        val file = MemoryStateFile()
        AtomicFileManagedDownloadRepository(file).putAttempt(purchasedAttempt())
        file.committed = requireNotNull(file.committed)
            .replace("\"schemaVersion\":4", "\"schemaVersion\":3")

        val mixed = AtomicFileManagedDownloadRepository(file)
        val cloud = cloudAttempt()
        mixed.putAttempt(cloud)

        val payload = requireNotNull(file.committed)
        assertTrue(payload.contains("\"schemaVersion\":4"))
        assertTrue(payload.contains("\"identityKind\":\"CanonicalSong\""))
        assertTrue(payload.contains("\"identityKind\":\"ProviderNativeCloud\""))

        val reopened = AtomicFileManagedDownloadRepository(file).loadState()
        val purchased = reopened.activeAttemptsById.getValue(PURCHASED_ID)
        val restoredCloud = reopened.activeAttemptsById.getValue(cloud.managedDownloadId)

        assertEquals(purchasedRequest(), purchased.requestIdentity)
        assertEquals(ManagedDownloadAttemptPhase.Paused, purchased.phase)
        assertEquals(4L, purchased.partialDescriptor?.bytesStored)
        assertEquals(PURCHASED_ACCOUNT_NAMESPACE, purchased.accountNamespace)

        assertEquals(cloud.requestIdentity, restoredCloud.requestIdentity)
        assertEquals(ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit, restoredCloud.phase)
        assertEquals(cloud.mediaStoreAssetKey, restoredCloud.mediaStoreAssetKey)
        assertEquals(
            cloud.requestIdentity.nativeCloud?.sessionGeneration,
            restoredCloud.requestIdentity.nativeCloud?.sessionGeneration,
        )

        val future = payload.replace("\"schemaVersion\":4", "\"schemaVersion\":5")
        file.committed = future
        assertThrows(ManagedDownloadStorageException::class.java) {
            AtomicFileManagedDownloadRepository(file).loadState()
        }
        assertEquals("Unsupported future schema must not be rewritten", future, file.committed)
    }

    @Test
    fun restoredPurchasedResumeReauthorizesUnresolvedAccessAgainstExactProviderSource() = runBlocking {
        val request = purchasedRequest()
        val authority = VipPreparationAuthority(PURCHASED_ACCOUNT_NAMESPACE, "b".repeat(64))
        val source = purchasedSource(request)
        var sourceCalls = 0
        val prepared = PreparedStandardTransferSource(
            sources = DownloadSourceRepository {
                sourceCalls++
                DownloadSourceResult.Success(source)
            },
            capabilities = DownloadQualityCapabilityRepository {
                DownloadCapabilityResult.Success(
                    listOf(
                        DownloadQualityCapability(
                            quality = request.requestedQuality,
                            providerRenditionHash = source.providerRenditionHash,
                            access = DownloadAccess.Unresolved,
                        ),
                    ),
                )
            },
            authority = { authority },
        )

        val file = MemoryStateFile()
        AtomicFileManagedDownloadRepository(file).putAttempt(
            purchasedAttempt().copy(
                resolvedQuality = null,
                providerRenditionHash = null,
                containerFamily = null,
                extension = null,
                expectedFileSize = null,
                partialDescriptor = null,
            ),
        )
        file.committed = requireNotNull(file.committed)
            .replace("\"schemaVersion\":4", "\"schemaVersion\":3")
        val restored = AtomicFileManagedDownloadRepository(file).getAttempt(PURCHASED_ID)!!
        val partial = Files.createTempFile("integration-purchased-resume", ".part").toFile().apply {
            deleteOnExit()
        }

        assertNull(prepared.reauthorizeResume(restored, partial))
        assertEquals(1, sourceCalls)
        assertTrue(prepared.resolve(request) is DownloadSourceResult.Success)
        assertEquals(2, sourceCalls)
    }

    @Test
    fun pauseAndCancelPreflightNeverOpenTransferTransport() {
        val request = purchasedRequest()
        val source = purchasedSource(request)
        var opens = 0
        val engine = DownloadTransferEngine(
            DownloadTransferTransport { _, _ ->
                opens++
                error("Pause/Cancel preflight must not open transport")
            },
        )

        val pausedFile = Files.createTempFile("integration-pause", ".part").toFile().apply {
            delete()
            deleteOnExit()
        }
        val pause = DownloadTransferControl().apply { request(DownloadTransferCommand.Pause) }
        assertTrue(engine.transfer(source, pausedFile, control = pause) is DownloadTransferResult.Paused)

        val cancelledFile = Files.createTempFile("integration-cancel", ".part").toFile().apply {
            delete()
            deleteOnExit()
        }
        val cancel = DownloadTransferControl().apply { request(DownloadTransferCommand.Cancel) }
        assertTrue(engine.transfer(source, cancelledFile, control = cancel) is DownloadTransferResult.Cancelled)
        assertEquals(0, opens)
        assertFalse(cancelledFile.exists())
    }

    private fun purchasedRequest() = DownloadRequestIdentity(
        songRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "855700298",
        ),
        requestedQuality = AudioQuality.Standard,
        providerContentKey = HASH,
        backendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
    )

    private fun purchasedAttempt(): ManagedDownloadAttempt {
        val request = purchasedRequest()
        return ManagedDownloadAttempt(
            managedDownloadId = PURCHASED_ID,
            requestIdentity = request,
            presentation = presentation(),
            partialPath = "C:/app/files/downloads/$PURCHASED_ID.part",
            phase = ManagedDownloadAttemptPhase.Paused,
            resolvedQuality = AudioQuality.Standard,
            providerRenditionHash = HASH,
            containerFamily = DownloadContainerFamily.Flac,
            extension = "flac",
            expectedFileSize = 8L,
            partialDescriptor = DownloadPartialDescriptor(
                requestIdentity = request,
                providerRenditionHash = HASH,
                requestedQuality = AudioQuality.Standard,
                resolvedQuality = AudioQuality.Standard,
                containerFamily = DownloadContainerFamily.Flac,
                extension = "flac",
                expectedFileSize = 8L,
                bytesStored = 4L,
            ),
            mediaStoreAssetKey = null,
            updatedAtEpochMillis = 123L,
            failureDetail = null,
            accountNamespace = PURCHASED_ACCOUNT_NAMESPACE,
        )
    }

    private fun purchasedSource(request: DownloadRequestIdentity) = DownloadSourceDescriptor(
        requestIdentity = request,
        requestedQuality = request.requestedQuality,
        resolvedQuality = request.requestedQuality,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = 128_000,
        expectedFileSize = 8L,
        durationMs = 180_000L,
        sourceCandidates = listOf("https://fixture.invalid/integration.mp3"),
        providerFallback = false,
        authorityScope = DownloadSourceAuthorityScope.CurrentAccountSession,
    )

    private fun cloudRequest(): DownloadRequestIdentity {
        val native = ProviderNativeCloudDownloadIdentity(
            backend = KugouBackend.LITE,
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "cloud-user"),
            sessionGeneration = SessionGeneration(
                value = 17,
                namespace = KugouSessionNamespace.LITE,
                runtimeIncarnation = RuntimeSessionIncarnation(23),
            ),
            providerKvId = "opaque-kv-99",
            providerHash = HASH,
            fileName = "provider original.m4a",
            expectedFileSize = 4096,
            audioId = "701",
            albumAudioId = "801",
            durationMs = 180_000,
            bitrate = 256_000,
        )
        return DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Unknown,
            providerContentKey = HASH,
            nativeCloud = native,
            backendProvenance = native.provenance,
        )
    }

    private fun cloudAttempt(): ManagedDownloadAttempt {
        val request = cloudRequest()
        return ManagedDownloadAttempt(
            managedDownloadId = request.stableId,
            requestIdentity = request,
            presentation = presentation(),
            partialPath = "C:/app/files/downloads/cloud-integration.part",
            phase = ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            resolvedQuality = AudioQuality.Unknown,
            providerRenditionHash = HASH,
            containerFamily = DownloadContainerFamily.ProviderOriginal,
            extension = "m4a",
            expectedFileSize = 4096,
            partialDescriptor = DownloadPartialDescriptor(
                requestIdentity = request,
                providerRenditionHash = HASH,
                requestedQuality = AudioQuality.Unknown,
                resolvedQuality = AudioQuality.Unknown,
                containerFamily = DownloadContainerFamily.ProviderOriginal,
                extension = "m4a",
                expectedFileSize = 4096,
                bytesStored = 4096,
            ),
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 99L),
            updatedAtEpochMillis = 456L,
            failureDetail = null,
        )
    }

    private fun presentation() = ManagedDownloadPresentationMetadata(
        title = "Integration Song",
        artist = "Integration Artist",
        album = "Integration Album",
        artworkUrl = "https://img.example/integration.jpg",
        durationMs = 180_000L,
    )

    private class MemoryStateFile(initial: String? = null) : ManagedDownloadStateFile {
        var committed: String? = initial
        override fun read(): String? = committed
        override fun write(payload: String) {
            committed = payload
        }
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
        const val PURCHASED_ID = "integration-purchased-managed"
        val PURCHASED_ACCOUNT_NAMESPACE = "a".repeat(64)
    }
}
