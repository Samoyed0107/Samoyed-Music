package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * R37 regression from the R36 RED: real controller/coordinator/guard/runtime and durable task.
 * The new non-secret ownership field is seeded for an independently known fixture account.
 * Legacy unowned tasks are tested separately and must remain retained, never silently rebound.
 * The source fixture represents fresh current-account evidence for a Free Standard rendition.
 * No Provider operation port, network client, Android device, or real media publication is used.
 */
class R36RecoveryAuditTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun startupDoesNotRestorePermitOrDispatchReadOnlyAuthorization() = runBlocking {
        val fixture = fixture()
        try {
            fixture.controller.recoverStartup()
            assertEquals(0, fixture.sourceReads)
            assertEquals(0, fixture.capabilityReads)
            assertEquals(0, fixture.transportOpens)
            assertTrue(fixture.guard.resolve(fixture.request) is DownloadSourceResult.Failure)
            assertEquals(0, fixture.transportOpens)
            assertEquals(ManagedDownloadAttemptPhase.Paused,
                fixture.repository.getAttempt(fixture.request.stableId)?.phase)
            assertEquals("abcd", fixture.partial.readText())
        } finally { fixture.scope.cancel() }
    }

    @Test fun explicitResumeMustReauthorizeFreshFreeStandardSourceAfterRestart() = runBlocking {
        val fixture = fixture()
        try {
            fixture.controller.recoverStartup()
            assertTrue(fixture.controller.resume(fixture.request.stableId))
            // Resume alone performs read-only reauthorization; startup never restores the permit.
            assertEquals("Explicit Resume must reauthorize current-account Free Standard evidence",
                1, fixture.transportOpens)
            assertEquals(8L, fixture.repository.getCompleted(fixture.request.stableId)?.byteSize)
        } finally { fixture.scope.cancel() }
    }

    @Test fun explicitReadOnlyAuthorizationControlRestoresRealResumeWithoutPreparation() = runBlocking {
        val fixture = fixture()
        try {
            fixture.controller.recoverStartup()
            // Existing explicit guard API remains read-only; Resume validates independently again.
            assertTrue(fixture.guard.authorizeExisting(fixture.request, fixture.authority))
            assertTrue(fixture.controller.resume(fixture.request.stableId))
            assertEquals(1, fixture.transportOpens)
            assertEquals(3, fixture.capabilityReads)
            assertEquals(3, fixture.sourceReads)
            assertEquals(8L, fixture.repository.getCompleted(fixture.request.stableId)?.byteSize)
            assertTrue(fixture.repository.listAttempts().isEmpty())
        } finally { fixture.scope.cancel() }
    }

    private fun fixture(backend: KugouBackend = KugouBackend.STANDARD) =
        Fixture(temporary.newFile("resume-${System.nanoTime()}.part"), backend)

    @Test fun knownDifferentAccountAndUnownedLegacyTasksKeepPartialWithoutSourceOrTransfer() = runBlocking {
        for (owner in listOf(null, "e".repeat(64))) {
            val f = fixture()
            try {
                val old = f.repository.getAttempt(f.request.stableId)!!
                f.repository.putAttempt(old.copy(accountNamespace = owner))
                f.controller.recoverStartup()
                assertTrue(f.controller.resume(f.request.stableId))
                assertEquals(0, f.sourceReads)
                assertEquals(0, f.transportOpens)
                assertEquals("abcd", f.partial.readText())
                val retained = f.repository.getAttempt(f.request.stableId)!!
                assertEquals(owner, retained.accountNamespace)
                assertEquals(old.partialDescriptor, retained.partialDescriptor)
                assertEquals(if (owner == null) "ResumeAuthorization:UnprovenTaskAccount"
                    else "ResumeAuthorization:AccountMismatch", retained.failureDetail)
            } finally { f.scope.cancel() }
        }
    }

    @Test fun changedHashContainerSizeDeniedRightsOrPartialCannotTruncateOrOpenTransport() = runBlocking {
        val changes: List<(Fixture) -> Unit> = listOf(
            { it.hash = "d".repeat(32) }, { it.size = 9L },
            { it.extension = "ogg"; it.family = DownloadContainerFamily.Unknown },
            { it.capabilityDenied = true }, { it.partial.writeText("abcde") },
        )
        for (change in changes) {
            val f = fixture()
            try {
                change(f)
                val old = f.repository.getAttempt(f.request.stableId)!!
                val bytes = f.partial.readText()
                f.controller.recoverStartup()
                assertTrue(f.controller.resume(f.request.stableId))
                assertEquals(0, f.transportOpens)
                assertEquals(bytes, f.partial.readText())
                val retained = f.repository.getAttempt(f.request.stableId)!!
                assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, retained.phase)
                assertEquals(old.partialDescriptor, retained.partialDescriptor)
                assertTrue(retained.failureDetail!!.startsWith("ResumeAuthorization:"))
            } finally { f.scope.cancel() }
        }
    }

    @Test fun sessionSwitchDuringFreshSourceRejectsOldAsyncResultAndRetainsPartial() = runBlocking {
        val f = fixture()
        try {
            f.onSource = { f.authority = f.authority.copy(sessionFence = "f".repeat(64)) }
            f.controller.recoverStartup()
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals(0, f.transportOpens)
            assertEquals("abcd", f.partial.readText())
            assertEquals("ResumeAuthorization:SessionChanged",
                f.repository.getAttempt(f.request.stableId)?.failureDetail)
        } finally { f.scope.cancel() }
    }

    @Test fun duplicateResumeAndPauseDuringAuthorizationStayInsideOneManagedJob() = authorizationCancellation(false)
    @Test fun cancelDuringAuthorizationRetainsTaskAndPartialWithoutTransfer() = authorizationCancellation(true)

    private fun authorizationCancellation(cancel: Boolean) = runBlocking {
        val f = fixture()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        try {
            f.onSource = { entered.complete(Unit); release.await() }
            f.controller.recoverStartup()
            assertTrue(f.controller.resume(f.request.stableId))
            entered.await()
            assertEquals(1, f.controller.activeJobCount)
            org.junit.Assert.assertFalse(f.controller.resume(f.request.stableId))
            assertTrue(if (cancel) f.controller.cancel(f.request.stableId) else f.controller.pause(f.request.stableId))
            release.complete(Unit)
            assertEquals(0, f.transportOpens)
            assertEquals("abcd", f.partial.readText())
            assertEquals(ManagedDownloadAttemptPhase.Paused,
                f.repository.getAttempt(f.request.stableId)?.phase)
            assertEquals(0, f.controller.activeJobCount)
        } finally { f.scope.cancel() }
    }

    @Test fun sameAccountFreshSessionCanExplicitlyReauthorizeAfterRecreation() = runBlocking {
        val f = fixture()
        try {
            f.authority = f.authority.copy(sessionFence = "f".repeat(64))
            f.controller.recoverStartup()
            assertEquals(0, f.sourceReads)
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals(1, f.transportOpens)
            assertEquals(8L, f.repository.getCompleted(f.request.stableId)?.byteSize)
        } finally { f.scope.cancel() }
    }

    @Test fun actualCapabilityDenialHasAccurateDurableResumeReason() = runBlocking {
        val f = fixture()
        try {
            f.capabilityDenied = true
            f.controller.recoverStartup()
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals(0, f.transportOpens)
            assertEquals("ResumeAuthorization:AccessDenied", f.repository.getAttempt(f.request.stableId)?.failureDetail)
            assertEquals("abcd", f.partial.readText())
        } finally { f.scope.cancel() }
    }

    @Test fun changedContainerHasAccurateDurableResumeReason() = runBlocking {
        val f = fixture()
        try {
            f.extension = "ogg"
            f.family = DownloadContainerFamily.Unknown
            f.controller.recoverStartup()
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals(0, f.transportOpens)
            assertEquals("ResumeAuthorization:RenditionChanged", f.repository.getAttempt(f.request.stableId)?.failureDetail)
            assertEquals("abcd", f.partial.readText())
        } finally { f.scope.cancel() }
    }

    @Test fun replacementPermitAfterResumeAuthorizationCannotStartOldExecutor() = runBlocking {
        val f = fixture()
        try {
            f.afterAuthorization = {
                f.authority = f.authority.copy(sessionFence = "f".repeat(64))
                assertTrue(f.guard.authorizeExisting(f.request, f.authority))
            }
            f.controller.recoverStartup()
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals(0, f.transportOpens)
            assertEquals("ResumeAuthorization:SessionChanged", f.repository.getAttempt(f.request.stableId)?.failureDetail)
            assertEquals("abcd", f.partial.readText())
        } finally { f.scope.cancel() }
    }

    @Test fun sameSessionReplacementPermitCannotTruncateTheResumedPartial() = runBlocking {
        val f = fixture()
        try {
            f.transportExpectedOffset = 0L // old incompatible runtime would truncate and open at zero
            f.afterAuthorization = {
                f.size = 9L
                assertTrue(f.guard.authorizeExisting(f.request, f.authority))
            }
            f.controller.recoverStartup()
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals("A later permit must not cause truncation of the retained partial", "abcd", f.partial.readText())
            assertEquals("A later same-session confirmation cannot replace the task's persisted fingerprint", 0, f.transportOpens)
            assertEquals(4L, f.repository.getAttempt(f.request.stableId)?.partialDescriptor?.bytesStored)
            assertEquals("ResumeAuthorization:RenditionChanged", f.repository.getAttempt(f.request.stableId)?.failureDetail)
        } finally { f.scope.cancel() }
    }

    @Test fun liteResumeDoesNotDependOnStandardAccountTransition() = runBlocking {
        val f = fixture(KugouBackend.LITE)
        try {
            f.afterAuthorization = { f.authority = f.authority.copy(sessionFence = "f".repeat(64)) }
            f.controller.recoverStartup()
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals("Lite Resume must not be vetoed by a Standard session change", 1, f.transportOpens)
            assertEquals(0, f.capabilityReads)
            assertEquals(8L, f.repository.getCompleted(f.request.stableId)?.byteSize)
        } finally { f.scope.cancel() }
    }

    @Test fun interruptedOwnedStartupRequiresExplicitResumeWithoutMisreportingAccountMismatch() = runBlocking {
        val f = fixture()
        try {
            val attempt = f.repository.getAttempt(f.request.stableId)!!
            f.repository.putAttempt(attempt.copy(phase = ManagedDownloadAttemptPhase.TransferInProgress))
            f.controller.recoverStartup()
            assertEquals(0, f.sourceReads)
            assertEquals(0, f.transportOpens)
            assertEquals("ResumeAuthorization:ExplicitResumeRequired", f.repository.getAttempt(f.request.stableId)?.failureDetail)
            assertEquals("abcd", f.partial.readText())
            assertTrue(f.controller.resume(f.request.stableId))
            assertEquals(1, f.transportOpens)
            assertEquals(8L, f.repository.getCompleted(f.request.stableId)?.byteSize)
        } finally { f.scope.cancel() }
    }

    private class Fixture(val partial: File, private val backend: KugouBackend) {
        val request = DownloadRequestIdentity(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123"),
            AudioQuality.Standard, "c".repeat(32),
            backendProvenance = KugouBackendProvenance.Known(backend),
        )
        var authority = VipPreparationAuthority("a".repeat(64), "b".repeat(64))
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        var sourceReads = 0
        var capabilityReads = 0
        var transportOpens = 0
        var transportExpectedOffset = 4L
        var hash = "c".repeat(32)
        var size = 8L
        var extension = "mp3"
        var family = DownloadContainerFamily.Mp3
        var onSource: suspend () -> Unit = {}
        var afterAuthorization: suspend () -> Unit = {}
        var capabilityDenied = false
        private val source get() = DownloadSourceDescriptor(
            request, AudioQuality.Standard, AudioQuality.Standard, hash,
            family, extension, 128_000, size, null,
            listOf("https://fixture.invalid/r36-free-standard"), false,
            if (backend == KugouBackend.STANDARD) DownloadSourceAuthorityScope.CurrentAccountSession
            else DownloadSourceAuthorityScope.PublicSource,
        )
        val guard = PreparedStandardTransferSource(
            DownloadSourceRepository {
                assertEquals(request, it)
                sourceReads++
                onSource()
                DownloadSourceResult.Success(source)
            },
            DownloadQualityCapabilityRepository {
                capabilityReads++
                DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(
                    AudioQuality.Standard, source.providerRenditionHash, if (capabilityDenied) DownloadAccess.Unavailable() else DownloadAccess.Free,
                )))
            },
            { authority },
        )
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        private val publisher = FixtureMediaStore()
        val controller: ProductionDownloadRootController

        init {
            partial.writeText("abcd")
            repository.putAttempt(ManagedDownloadAttempt(
                managedDownloadId = request.stableId,
                requestIdentity = request,
                presentation = ManagedDownloadPresentationMetadata("Fixture", "Artist", null, null, null),
                partialPath = partial.absolutePath,
                phase = ManagedDownloadAttemptPhase.Paused,
                resolvedQuality = AudioQuality.Standard,
                providerRenditionHash = source.providerRenditionHash,
                containerFamily = DownloadContainerFamily.Mp3,
                extension = "mp3",
                expectedFileSize = 8L,
                partialDescriptor = DownloadPartialDescriptor.from(source, 4L),
                updatedAtEpochMillis = 1L,
                accountNamespace = if (backend == KugouBackend.STANDARD) authority.accountNamespace else null,
            ))
            val runtime = DownloadTransferRuntime(guard, DownloadTransferEngine(DownloadTransferTransport { _, offset ->
                transportOpens++
                assertEquals(transportExpectedOffset, offset)
                DownloadTransferResponse(206, ByteArrayInputStream("efgh".toByteArray()),
                    4L, 4L, 7L, 8L)
            }))
            controller = ProductionDownloadRootController(
                repository, ManagedDownloadCoordinator(repository, publisher),
                RuntimeDownloadAttemptExecutor(runtime), scope, { partial }, { 2L },
                authorizeExplicitResume = { attempt, file ->
                    guard.reauthorizeResume(attempt, file).also { if (it == null) afterAuthorization() }
                },
                currentStandardAuthority = { authority },
            )
        }
    }

    private class MemoryStateFile : ManagedDownloadStateFile {
        private var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) { this.payload = payload }
    }

    private class FixtureMediaStore : ManagedDownloadMediaStoreGateway {
        private val key = MediaStoreAssetKey("external_primary", 36L)
        private var copied = 0L
        private var finalized = false
        override fun insertPending(request: ManagedDownloadPublicationRequest) = MediaStorePublicationTicket(key)
        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long =
            privatePartial.length().also { copied = it }
        override fun finalize(ticket: MediaStorePublicationTicket): Int { finalized = true; return 1 }
        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            MediaStoreAssetInspection.Present(copied, isPending = !finalized)
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult = MediaStoreDeleteResult.Deleted
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int = 0
    }
}
