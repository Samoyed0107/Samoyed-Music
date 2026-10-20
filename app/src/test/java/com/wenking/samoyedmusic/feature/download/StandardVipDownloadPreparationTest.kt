package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.download.data.persistence.FileVipPreparationLedger
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StandardVipDownloadPreparationTest {
    @get:Rule val temporary = TemporaryFolder()
    private val authority = VipPreparationAuthority("a".repeat(64), "b".repeat(64))
    private val request = DownloadRequestIdentity(
        RemoteCatalogRef.parseCanonicalId("remote_kugou_song_MTIz")!!,
        AudioQuality.HighQuality, "c".repeat(32),
    )
    private val target = VipPreparationTarget(request, "456", "d".repeat(32))
    private val intent get() = VipDownloadIntent(target, authority, VipPreparationTrigger.ConfirmedDownload)
    private val unavailable = DownloadSourceResult.Failure(DownloadSourceFailure.ProviderFailure("fixture status=2"))

    private fun ledger(file: File = File(temporary.root, "ledger")) = FileVipPreparationLedger(file)
    private fun source() = DownloadSourceDescriptor(
        request, request.requestedQuality, request.requestedQuality, target.resourceHash,
        DownloadContainerFamily.Mp3, "mp3", 320000, 1234, null,
        listOf("https://fixture.invalid/audio"), false, DownloadSourceAuthorityScope.CurrentAccountSession,
    )
    private fun coordinator(
        source: DownloadSourceRepository,
        port: StandardVipPreparationPort,
        store: VipPreparationLedger = ledger(),
        current: (VipPreparationAuthority) -> Boolean = { it == authority },
        timeout: Long = 1000,
    ) = StandardVipDownloadPreparation(source, port, store, current, timeout)

    @Test fun exactExistingSourceSkipsPreparationAndAdmits() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        var admissions = 0
        val states = mutableListOf<VipPreparationState>()
        val result = coordinator(DownloadSourceRepository { DownloadSourceResult.Success(source()) }, port)
            .confirm(intent, onState = states::add) { admissions++ }
        assertEquals(VipPreparationState.ExactSourceAvailable, result.state)
        assertEquals(1, admissions)
        assertEquals(0, port.calls)
        assertTrue(states.contains(VipPreparationState.NotRequired))
    }

    @Test fun pickerProbePlaybackAndRefreshCannotPrepareOrAdmit() = runBlocking {
        for (trigger in VipPreparationTrigger.entries.filter { it != VipPreparationTrigger.ConfirmedDownload }) {
            val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
            var probes = 0
            val result = coordinator(DownloadSourceRepository { probes++; unavailable }, port)
                .confirm(intent.copy(trigger = trigger)) { fail("non-download intent admitted") }
            assertEquals(VipPreparationState.NotRequired, result.state)
            assertEquals(0, port.calls)
            assertEquals(0, probes)
        }
    }

    @Test fun explicitConfirmationReservesBeforeOperationThenResolvesExactSource() = runBlocking {
        var prepared = false
        val store = ledger()
        val states = mutableListOf<VipPreparationState>()
        val port = object : StandardVipPreparationPort {
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = syntheticPreparationNeeded(failure)
            override val supported = true
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                assertEquals(VipPreparationState.Preparing, store.read(binding.key)?.state)
                assertEquals(target, binding.target)
                assertEquals(authority, binding.authority)
                prepared = true
                return VipPreparationOperationResult.SuccessReported
            }
        }
        var admissions = 0
        val engine = coordinator(DownloadSourceRepository {
            if (prepared) DownloadSourceResult.Success(source()) else unavailable
        }, port, store)
        val result = engine.confirm(intent, onState = states::add) { admissions++ }
        assertEquals(VipPreparationState.ExactSourceAvailable, result.state)
        assertEquals(1, admissions)
        assertEquals(listOf(VipPreparationState.Preparing, VipPreparationState.SuccessReported,
            VipPreparationState.ExactSourceAvailable), states)
    }

    @Test fun operationSuccessWithStatus2NeverAdmitsOrResends() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val engine = coordinator(DownloadSourceRepository { unavailable }, port)
        repeat(2) {
            assertEquals(VipPreparationState.SuccessReported,
                engine.confirm(intent) { fail("status2 admitted") }.state)
        }
        assertEquals(1, port.calls)
    }

    @Test fun concurrentConfirmationsAcrossCoordinatorAndLedgerInstancesReserveOnlyOnce() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val port = object : StandardVipPreparationPort {
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = syntheticPreparationNeeded(failure)
            override val supported = true
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                calls++; entered.complete(Unit); release.await()
                return VipPreparationOperationResult.Unknown
            }
        }
        val first = async { coordinator(DownloadSourceRepository { unavailable }, port).confirm(intent) }
        entered.await()
        val second = coordinator(DownloadSourceRepository { unavailable }, port).confirm(intent)
        assertEquals(VipPreparationState.Unknown, second.state)
        release.complete(Unit)
        first.await()
        assertEquals(1, calls)
    }

    @Test fun interruptionAndProcessRecreationRetainUnknownAcrossNewSession() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        var calls = 0
        val port = object : StandardVipPreparationPort {
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = syntheticPreparationNeeded(failure)
            override val supported = true
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                calls++; entered.complete(Unit); awaitCancellation()
            }
        }
        val job = launch { coordinator(DownloadSourceRepository { unavailable }, port).confirm(intent) }
        entered.await(); job.cancelAndJoin()
        val restartedAuthority = authority.copy(sessionFence = "e".repeat(64))
        val result = coordinator(DownloadSourceRepository { unavailable }, port, current = { true })
            .confirm(intent.copy(authority = restartedAuthority))
        assertEquals(VipPreparationState.Unknown, result.state)
        assertEquals(1, calls)
    }

    @Test fun timeoutExceptionAndUnknownAllPersistWithoutAutomaticRetry() = runBlocking {
        for (mode in 0..2) {
            val store = ledger(File(temporary.root, "ledger-$mode"))
            var calls = 0
            val port = object : StandardVipPreparationPort {
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = syntheticPreparationNeeded(failure)
                override val supported = true
                override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                    calls++
                    return when (mode) {
                        0 -> awaitCancellation()
                        1 -> throw IllegalStateException("fixture exception with untrusted detail")
                        else -> VipPreparationOperationResult.Unknown
                    }
                }
            }
            repeat(2) {
                val result = coordinator(DownloadSourceRepository { unavailable }, port, store, timeout = 20)
                    .confirm(intent) { fail("unknown admitted") }
                assertEquals(VipPreparationState.Unknown, result.state)
            }
            assertEquals(1, calls)
        }
    }

    @Test fun explicitRejectionIsDurableAndNeverAdmits() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.Rejected)
        repeat(2) {
            val result = coordinator(DownloadSourceRepository { unavailable }, port)
                .confirm(intent) { fail("rejection admitted") }
            assertEquals(VipPreparationState.Rejected, result.state)
        }
        assertEquals(1, port.calls)
    }

    @Test fun staleSessionBeforeOrDuringOperationCannotAdmit() = runBlocking {
        var current = false
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val engine = coordinator(DownloadSourceRepository { unavailable }, port, current = { current })
        assertEquals(VipPreparationState.Unknown, engine.confirm(intent).state)
        assertEquals(0, port.calls)
        current = true
        val switchingPort = object : StandardVipPreparationPort {
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = syntheticPreparationNeeded(failure)
            override val supported = true
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                current = false
                return VipPreparationOperationResult.SuccessReported
            }
        }
        val result = coordinator(DownloadSourceRepository { unavailable }, switchingPort, current = { current })
            .confirm(intent) { fail("old session admitted") }
        assertEquals(VipPreparationState.Unknown, result.state)
    }

    @Test fun sessionChangeDuringSourceResolutionBlocksAdmission() = runBlocking {
        var current = true
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val engine = coordinator(DownloadSourceRepository {
            current = false; DownloadSourceResult.Success(source())
        }, port, current = { current })
        engine.confirm(intent) { fail("stale source admitted") }
        assertEquals(0, port.calls)
    }

    @Test fun changedAccountQualityHashAlbumOrCanonicalIdentityCannotReuseLedgerKey() {
        val binding = VipPreparationBinding(target, authority)
        val variants = listOf(
            binding.copy(authority = authority.copy(accountNamespace = "f".repeat(64))),
            binding.copy(target = target.copy(resourceHash = "e".repeat(32))),
            binding.copy(target = target.copy(albumAudioId = "457")),
            binding.copy(target = target.copy(request = DownloadRequestIdentity(request.songRef,
                AudioQuality.SuperQuality, request.providerContentKey))),
            binding.copy(target = target.copy(request = DownloadRequestIdentity(
                RemoteCatalogRef.parseCanonicalId("remote_kugou_song_MTI0")!!,
                request.requestedQuality, request.providerContentKey))),
        )
        assertEquals(6, (variants + binding).map { it.key }.toSet().size)
        assertEquals(binding.key, binding.copy(authority = authority.copy(sessionFence = "0".repeat(64))).key)
    }

    @Test fun oldSessionSuccessCannotBeUsedAsNewSessionPermission() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        coordinator(DownloadSourceRepository { unavailable }, port).confirm(intent)
        val result = coordinator(DownloadSourceRepository { unavailable }, port, current = { true })
            .confirm(intent.copy(authority = authority.copy(sessionFence = "0".repeat(64))))
        assertEquals(VipPreparationState.Unknown, result.state)
        assertEquals(1, port.calls)
    }

    @Test fun wrongHashQualityFormatRequestAndFallbackNeverAdmitAfterPreparation() = runBlocking {
        val exact = source()
        val mismatches = listOf(
            exact.copy(providerRenditionHash = "e".repeat(32)),
            exact.copy(resolvedQuality = AudioQuality.Standard),
            exact.copy(extension = "ogg", containerFamily = DownloadContainerFamily.Unknown),
            exact.copy(extension = "mgg"),
            exact.copy(containerFamily = DownloadContainerFamily.Flac),
            exact.copy(providerFallback = true),
            exact.copy(expectedFileSize = 0),
            exact.copy(sourceCandidates = listOf("http://fixture.invalid/audio")),
            exact.copy(sourceCandidates = listOf("https://user:secret@fixture.invalid/audio")),
            exact.copy(requestIdentity = DownloadRequestIdentity(
                RemoteCatalogRef.parseCanonicalId("remote_kugou_song_OTk5")!!,
                request.requestedQuality, request.providerContentKey)),
        )
        for ((index, mismatch) in mismatches.withIndex()) {
            var queries = 0
            val result = coordinator(DownloadSourceRepository {
                if (++queries == 1) unavailable else DownloadSourceResult.Success(mismatch)
            }, FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported),
                ledger(File(temporary.root, "mismatch-$index")))
                .confirm(intent) { fail("mismatch $index admitted") }
            assertEquals(VipPreparationState.SuccessReported, result.state)
        }
    }

    @Test fun transportFailureMissingAndMalformedSourceDoNotStartOperation() = runBlocking {
        val failures = listOf(DownloadSourceFailure.Transport(RemoteDataError.Timeout),
            DownloadSourceFailure.SourceMissing, DownloadSourceFailure.InvalidResponse,
            DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired))
        for (failure in failures) {
            val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
            coordinator(DownloadSourceRepository { DownloadSourceResult.Failure(failure) }, port)
                .confirm(intent) { fail("invalid source admitted") }
            assertEquals(0, port.calls)
        }
    }

    @Test fun corruptOrUnwritableLedgerFailsClosedWithoutDispatch() = runBlocking {
        val file = File(temporary.root, "broken").apply { writeText("corrupt token grant signed-url") }
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val result = coordinator(DownloadSourceRepository { unavailable }, port, ledger(file)).confirm(intent)
        assertEquals(VipPreparationState.Unknown, result.state)
        assertEquals(0, port.calls)
        val directory = temporary.newFolder("directory")
        coordinator(DownloadSourceRepository { unavailable }, port, ledger(directory)).confirm(intent)
        assertEquals(0, port.calls)
    }

    @Test fun durableLedgerContainsOnlyDigestsAndFixedStates() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        coordinator(DownloadSourceRepository { unavailable }, port).confirm(intent)
        val bytes = File(temporary.root, "ledger").readBytes().toString(Charsets.ISO_8859_1)
        for (forbidden in listOf("token", "grant", "https://", "fixture.invalid", "kugou:song", "456", target.resourceHash)) {
            assertFalse(forbidden, bytes.contains(forbidden))
        }
        assertEquals(VipPreparationState.SuccessReported,
            ledger().read(VipPreparationBinding(target, authority).key)?.state)
    }

    @Test fun unclassifiedProviderFailureDoesNotAuthorizePreparation() = runBlocking {
        for (detail in listOf("illegal key", "provider status 500", "unknown code 31310")) {
            val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
            coordinator(DownloadSourceRepository {
                DownloadSourceResult.Failure(DownloadSourceFailure.ProviderFailure(detail))
            }, port).confirm(intent) { fail("unclassified failure admitted") }
            assertEquals(0, port.calls)
        }
    }

    @Test fun portDisabledAfterReservationDoesNotDispatch() = runBlocking {
        var enabled = true
        var calls = 0
        val port = object : StandardVipPreparationPort {
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = syntheticPreparationNeeded(failure)
            override val supported get() = enabled
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                calls++; return VipPreparationOperationResult.Unknown
            }
        }
        coordinator(DownloadSourceRepository { unavailable }, port).confirm(intent,
            onState = { if (it == VipPreparationState.Preparing) enabled = false })
        assertEquals(0, calls)
    }

    @Test fun fourTiersKeepExactMp3OrFlacContainerWithoutFallback() = runBlocking {
        for (quality in AudioQuality.providerRequestable) {
            val tierRequest = DownloadRequestIdentity(request.songRef, quality, request.providerContentKey)
            val tierTarget = target.copy(request = tierRequest)
            val isMp3 = quality == AudioQuality.Standard || quality == AudioQuality.HighQuality
            val descriptor = source().copy(requestIdentity = tierRequest, requestedQuality = quality,
                resolvedQuality = quality, extension = if (isMp3) "mp3" else "flac",
                containerFamily = if (isMp3) DownloadContainerFamily.Mp3 else DownloadContainerFamily.Flac)
            var admitted = false
            val result = coordinator(DownloadSourceRepository { DownloadSourceResult.Success(descriptor) },
                FixtureVipPreparationPort(VipPreparationOperationResult.Unknown))
                .confirm(intent.copy(target = tierTarget)) { admitted = true }
            assertTrue(quality.name, admitted)
            assertEquals(VipPreparationState.ExactSourceAvailable, result.state)
        }
    }

    @Test fun resultPersistenceFailureKeepsUncertainReservationAndDoesNotAdmitOrRetry() = runBlocking {
        val durable = ledger()
        val failing = object : VipPreparationLedger by durable {
            override fun finish(key: String, sessionFence: String, state: VipPreparationState) {
                throw java.io.IOException("fixture disk error")
            }
        }
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val first = coordinator(DownloadSourceRepository { unavailable }, port, failing)
            .confirm(intent) { fail("unpersisted result admitted") }
        assertEquals(VipPreparationState.Unknown, first.state)
        val second = coordinator(DownloadSourceRepository { unavailable }, port, ledger()).confirm(intent)
        assertEquals(VipPreparationState.Unknown, second.state)
        assertEquals(1, port.calls)
    }

    @Test fun independentThreadsCanAcquireOnlyOneFileReservation() {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        val start = java.util.concurrent.CountDownLatch(1)
        val binding = VipPreparationBinding(target, authority)
        try {
            val results = (1..8).map {
                pool.submit<Boolean> { start.await(); ledger().reserve(binding.key, authority.sessionFence).acquired }
            }
            start.countDown()
            assertEquals(1, results.count { it.get(10, java.util.concurrent.TimeUnit.SECONDS) })
        } finally { pool.shutdownNow() }
    }
}
