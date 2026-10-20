package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.download.*
import com.wenking.samoyedmusic.feature.download.data.persistence.*
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Pins actual production assembly admission ownership and persistence, not a test-only row fix. */
class R37DownloadAccountOwnershipTest {
    @get:Rule val temporary = TemporaryFolder()
    private val request = DownloadRequestIdentity(RemoteCatalogRef(RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Song, "123"), AudioQuality.HighQuality, "a".repeat(32))
    private var sourceSize = 8L
    private val source get() = DownloadSourceDescriptor(request, AudioQuality.HighQuality, AudioQuality.HighQuality,
        "b".repeat(32), DownloadContainerFamily.Mp3, "mp3", 320000, sourceSize, null,
        listOf("https://fixture.invalid/audio"), false, DownloadSourceAuthorityScope.CurrentAccountSession)
    private var current = VipPreparationAuthority("c".repeat(64), "d".repeat(64))
    private val capability = DownloadQualityCapability(AudioQuality.HighQuality, "b".repeat(32), DownloadAccess.VipRequired)
    private fun assembly() = StandardVipProductionAssembly(
        fixtureStandardAuthority(KugouDownloadPrivilegeDataSource {
            RemoteDataResult.Success(KugouDownloadPrivilegeEvidence(mapOf(AudioQuality.HighQuality to
                KugouDownloadRenditionEvidence(capability, KugouDownloadProviderPrivilege(0, 10, 4, 3)))))
        }), DownloadSourceRepository { DownloadSourceResult.Success(source) },
        FileVipPreparationLedger(File(temporary.root, "ledger")), { current },
        object : StandardVipPreparationPort {
            override val supported = true
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult =
                error("Ownership and Resume must never prepare")
        },
    )

    @Test fun admissionPersistsOnlyStableOwnerAndRestartRequiresFreshPermit() = runBlocking {
        val state = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(state)
        val coordinator = ManagedDownloadCoordinator(repository, UnusedPublisher())
        val graph = assembly()
        val partial = temporary.newFile("owned.part")
        assertTrue(graph.transferSources!!.authorizeExisting(request, current))
        graph.admitTransfer(coordinator, request,
            ManagedDownloadPresentationMetadata("Fixture", "Artist", null, null, null), partial, 1L)
        val reopened = AtomicFileManagedDownloadRepository(state).getAttempt(request.stableId)!!
        assertEquals("c".repeat(64), reopened.accountNamespace)
        assertFalse(state.payload!!.contains(current.sessionFence))
        assertFalse(state.payload!!.contains("sourceCandidates"))
        assertFalse(state.payload!!.contains("fixture.invalid"))
        current = current.copy(sessionFence = "e".repeat(64))
        val fresh = assembly().transferSources!!
        assertTrue(fresh.resolve(request) is DownloadSourceResult.Failure)
        assertNull(fresh.reauthorizeResume(reopened, partial))
        assertTrue(fresh.resolve(request) is DownloadSourceResult.Success)
    }

    @Test fun accountSwitchBetweenAuthorizationAndDurableAdmissionCannotAssignNewOwner() = runBlocking {
        val state = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(state)
        val graph = assembly()
        val captured = current
        assertTrue(graph.transferSources!!.authorizeExisting(request, current))
        current = VipPreparationAuthority("f".repeat(64), "e".repeat(64))
        try {
            withContext(StandardTransferAuthorization(captured)) {
                graph.admitTransfer(ManagedDownloadCoordinator(repository, UnusedPublisher()), request,
                    ManagedDownloadPresentationMetadata("Fixture", "Artist", null, null, null),
                    temporary.newFile("switch.part"), 1L)
            }
            fail("A new account must not take ownership of an old authorized operation")
        } catch (_: IllegalStateException) { }
        assertTrue(repository.listAttempts().isEmpty())
    }

    @Test fun directExplicitAdmissionObtainsReadOnlyExactAuthorizationBeforeCreatingTask() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val graph = assembly()
        val result = runCatching {
            graph.admitTransfer(ManagedDownloadCoordinator(repository, UnusedPublisher()), request,
                ManagedDownloadPresentationMetadata("Fixture", "Artist", null, null, null),
                temporary.newFile("direct.part"), 1L)
        }.getOrNull()
        assertTrue("Direct explicit Standard admission must read-only authorize an exact current-account source",
            result is ManagedDownloadAdmission.Admitted)
        assertEquals(current.accountNamespace, repository.getAttempt(request.stableId)?.accountNamespace)
        assertFalse(File(temporary.root, "ledger").exists())
    }

    @Test fun existingConfirmationPermitCannotBeRenewedToChangedSizeAtAdmission() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val graph = assembly()
        assertTrue(graph.transferSources!!.authorizeExisting(request, current))
        sourceSize = 9L
        val result = runCatching {
            graph.admitTransfer(ManagedDownloadCoordinator(repository, UnusedPublisher()), request,
                ManagedDownloadPresentationMetadata("Fixture", "Artist", null, null, null),
                temporary.newFile("changed-size.part"), 1L)
        }.getOrNull()
        assertNull("A confirmed fingerprint must not be silently replaced by a later read", result)
        assertTrue(repository.listAttempts().isEmpty())
    }

    @Test fun malformedOwnerFailsClosedAndAbsentLegacyOwnerIsNeverInvented() = runBlocking {
        val state = MemoryStateFile()
        val repository = AtomicFileManagedDownloadRepository(state)
        val graph = assembly()
        assertTrue(graph.transferSources!!.authorizeExisting(request, current))
        graph.admitTransfer(ManagedDownloadCoordinator(repository, UnusedPublisher()), request,
            ManagedDownloadPresentationMetadata("Fixture", "Artist", null, null, null),
            temporary.newFile("legacy.part"), 1L)
        val original = state.payload!!
        state.payload = original.replace("\"accountNamespace\":\"${current.accountNamespace}\"", "\"accountNamespace\":\"invalid\"")
        assertThrows(ManagedDownloadStorageException::class.java) { AtomicFileManagedDownloadRepository(state).loadState() }
        state.payload = original.replace(",\"accountNamespace\":\"${current.accountNamespace}\"", "")
        val legacy = AtomicFileManagedDownloadRepository(state).getAttempt(request.stableId)!!
        assertNull(legacy.accountNamespace)
        assertEquals(DownloadResumeRejection.UnprovenTaskAccount,
            graph.transferSources!!.reauthorizeResume(legacy, File(legacy.partialPath)))
    }

    @Test fun pendingInitialTaskCannotBorrowReplacementAccountPermitForSameRequest() = pendingInitialTaskFence(true)
    @Test fun pendingInitialTaskCannotBorrowReplacementSessionPermitForSameAccount() = pendingInitialTaskFence(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun pendingInitialTaskFence(changeAccount: Boolean) = runTest {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val coordinator = ManagedDownloadCoordinator(repository, UnusedPublisher())
        val graph = assembly()
        val guard = graph.transferSources!!
        var opens = 0
        val runtime = DownloadTransferRuntime(guard, DownloadTransferEngine(DownloadTransferTransport { _, _ ->
            opens++
            throw IOException("Offline transport boundary; no media is transferred")
        }))
        val partial = temporary.newFile("pending.part")
        val controller = ProductionDownloadRootController(repository, coordinator,
            RuntimeDownloadAttemptExecutor(runtime), this, { partial }, { 1L },
            admitTransfer = { identity, presentation, file, time ->
                graph.admitTransfer(coordinator, identity, presentation, file, time)
            },
            authorizeExplicitResume = guard::reauthorizeResume,
            currentStandardAuthority = { current },
        )
        controller.recoverStartup()
        val owner = current.accountNamespace
        val song = Song(request.songRef!!.canonicalId(), request.providerContentKey, "Fixture", "Artist",
            null, null, null, AudioQuality.HighQuality, PlaybackAccess.VipRequired)
        assertTrue(guard.authorizeExisting(request, current))
        assertEquals(ManagedDownloadAdmissionOutcome.Admitted,
            controller.admitAndAwait(song, AudioQuality.HighQuality))
        assertEquals(owner, repository.getAttempt(request.stableId)?.accountNamespace)
        assertEquals(1, controller.activeJobCount)
        current = VipPreparationAuthority(if (changeAccount) "f".repeat(64) else owner, "e".repeat(64))
        assertTrue(guard.authorizeExisting(request, current))
        assertEquals(ManagedDownloadAdmissionOutcome.AlreadyManaged,
            controller.admitAndAwait(song, AudioQuality.HighQuality))
        runCurrent()
        assertEquals("An old admitted job must not use another confirmation's replacement permit", 0, opens)
        assertEquals(owner, repository.getAttempt(request.stableId)?.accountNamespace)
        assertTrue(partial.exists())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun capturedConfirmationCannotSwitchAccountInsideSuspendedManagedAdmission() = runTest {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val coordinator = ManagedDownloadCoordinator(repository, UnusedPublisher())
        val graph = assembly()
        val partial = temporary.newFile("confirmation.part")
        val controller = ProductionDownloadRootController(repository, coordinator,
            RuntimeDownloadAttemptExecutor(DownloadTransferRuntime(graph.transferSources!!,
                DownloadTransferEngine(DownloadTransferTransport { _, _ -> error("Old confirmation must not transfer") }))),
            this, { partial }, { 1L },
            admitTransfer = { identity, presentation, file, time -> graph.admitTransfer(coordinator, identity, presentation, file, time) },
            authorizeExplicitResume = graph.transferSources!!::reauthorizeResume,
            currentStandardAuthority = { current },
        )
        controller.recoverStartup()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val song = Song(request.songRef!!.canonicalId(), request.providerContentKey, "Fixture", "Artist",
            null, null, null, AudioQuality.HighQuality, PlaybackAccess.VipRequired)
        val work = async {
            graph.confirmation.confirm(listOf(song), AudioQuality.HighQuality,
                StandardDownloadAuthorityGeneration(KugouBackend.STANDARD,
                    com.wenking.samoyedmusic.feature.account.auth.SessionGeneration(1)), { true }) { songs, quality ->
                entered.complete(Unit)
                release.await()
                controller.admitDownloads(songs, quality)
            }
        }
        runCurrent()
        entered.await()
        current = VipPreparationAuthority("f".repeat(64), "e".repeat(64))
        assertTrue(graph.transferSources!!.authorizeExisting(request, current))
        release.complete(Unit)
        runCurrent()
        assertEquals(0, work.await().newlyAdmittedCount)
        assertTrue(repository.listAttempts().isEmpty())
        assertEquals(0, controller.activeJobCount)
    }

    private class MemoryStateFile : ManagedDownloadStateFile {
        var payload: String? = null
        override fun read() = payload
        override fun write(payload: String) { this.payload = payload }
    }
    private class UnusedPublisher : ManagedDownloadMediaStoreGateway {
        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket = error("No publication")
        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long = error("No publication")
        override fun finalize(ticket: MediaStorePublicationTicket): Int = error("No publication")
        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection = error("No publication")
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult = error("No deletion")
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>) = 0
    }
}
