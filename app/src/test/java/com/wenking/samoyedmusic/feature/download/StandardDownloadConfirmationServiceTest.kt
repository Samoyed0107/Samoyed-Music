package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.data.persistence.FileVipPreparationLedger
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StandardDownloadConfirmationServiceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val song = Song("remote_kugou_song_MTIz", "c".repeat(32), "Fixture", "Artist", null,
        null, null, AudioQuality.HighQuality, PlaybackAccess.VipRequired, providerAlbumAudioId = "456")
    private val authority = VipPreparationAuthority("a".repeat(64), "b".repeat(64))
    private val target get() = VipPreparationTarget(downloadRequestFor(song, song.quality)!!, "456", "d".repeat(32))
    private fun managed(songs: Collection<Song>, quality: AudioQuality) = ManagedDownloadBatchResult(
        songs.size, songs.size, 0, 0, 0, 0,
    ).also { assertEquals(song.quality, quality) }

    @Test fun androidViewModelFactoryCanFindApplicationConstructor() {
        assertNotNull(ProductionDownloadRootViewModel::class.java.getConstructor(android.app.Application::class.java))
    }

    @Test fun enabledPreparationDoesNotRequireMetadataForAlreadyAuthorizedPublicSource() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val service = StandardDownloadConfirmationService(
            StandardDownloadAdmissionRepository { _, quality -> StandardDownloadQualityAdmission.Authorized(quality, 1234) },
            DownloadSourceRepository { error("authorized source already verified") },
            FileVipPreparationLedger(File(temporary.root, "unused")),
            authority = { null }, isCurrent = { false }, targetFor = { _, _ -> null }, port = port,
        )
        val result = service.confirm(listOf(song.copy(providerAlbumAudioId = null)), song.quality, admit = ::managed)
        assertEquals(1, result.newlyAdmittedCount)
        assertEquals(0, port.calls)
    }

    @Test fun disabledProductionDefaultUsesExistingAdmissionWithoutAnyPreparationDependencies() = runBlocking {
        var checks = 0
        val service = StandardDownloadConfirmationService(
            admissionRepository = StandardDownloadAdmissionRepository { _, quality ->
                checks++; StandardDownloadQualityAdmission.Authorized(quality, null)
            },
            sourceRepository = DownloadSourceRepository { error("default must use existing admission") },
            ledger = FileVipPreparationLedger(File(temporary.root, "unused")),
            authority = { error("default must not request preparation identity") },
            isCurrent = { error("default must not request preparation authority") },
            targetFor = { _, _ -> error("default must not request preparation metadata") },
        )
        val result = service.confirm(listOf(song), song.quality, admit = ::managed)
        assertEquals(1, result.newlyAdmittedCount)
        assertEquals(1, checks)
        assertFalse(File(temporary.root, "unused").exists())
    }

    @Test fun injectedFixtureExercisesActualConfirmationSeamAndSourceGate() = runBlocking {
        var prepared = false
        var transfers = 0
        val port = object : StandardVipPreparationPort {
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = syntheticPreparationNeeded(failure)
            override val supported = true
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                prepared = true
                return VipPreparationOperationResult.SuccessReported
            }
        }
        val sources = DownloadSourceRepository {
            if (!prepared) DownloadSourceResult.Failure(DownloadSourceFailure.ProviderFailure("fixture status2"))
            else DownloadSourceResult.Success(DownloadSourceDescriptor(
                target.request, song.quality, song.quality, target.resourceHash,
                DownloadContainerFamily.Mp3, "mp3", 320000, 1234, null,
                listOf("https://fixture.invalid/audio"), false, DownloadSourceAuthorityScope.CurrentAccountSession,
            ))
        }
        val gate = PreparedStandardTransferSource(sources, DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(song.quality,
                target.resourceHash, DownloadAccess.VipRequired)))
        }, { authority })
        val service = service(port, sources, gate)
        val result = service.confirm(listOf(song, song), song.quality) { songs, quality ->
            assertTrue(gate.resolve(target.request) is DownloadSourceResult.Success)
            transfers++; managed(songs, quality)
        }
        assertTrue(prepared)
        assertEquals(1, transfers)
        assertEquals(1, result.newlyAdmittedCount)
        assertEquals(1, result.requestedCount)
    }

    @Test fun preparationSuccessCannotBypassUnchangedSourceFailure() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val service = service(port, DownloadSourceRepository {
            DownloadSourceResult.Failure(DownloadSourceFailure.ProviderFailure("fixture status2"))
        })
        val result = service.confirm(listOf(song), song.quality) { _, _ -> error("must not transfer") }
        assertEquals(0, result.newlyAdmittedCount)
        assertEquals(1, result.admissionFailedCount)
        assertEquals(1, port.calls)
    }

    @Test fun pickerAdmissionAndSourceOnlyProbeHaveNoOperationPort() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        var queries = 0
        val sources = DownloadSourceRepository {
            queries++; DownloadSourceResult.Failure(DownloadSourceFailure.ProviderFailure("fixture status2"))
        }
        service(port, sources) // assembly alone performs no operation
        DownloadSourceStandardAdmissionRepository(sources).verify(song, song.quality)
        sources.resolve(target.request)
        assertEquals(2, queries)
        assertEquals(0, port.calls)
    }

    @Test fun missingPreparationIdentityFailsClosedWithoutOperationOrAdmission() = runBlocking {
        val port = FixtureVipPreparationPort(VipPreparationOperationResult.SuccessReported)
        val service = StandardDownloadConfirmationService(
            StandardDownloadAdmissionRepository { _, _ -> StandardDownloadQualityAdmission.Unresolved },
            DownloadSourceRepository { error("missing identity") },
            FileVipPreparationLedger(File(temporary.root, "ledger")),
            authority = { null }, isCurrent = { true }, targetFor = { _, _ -> null }, port = port,
        )
        val result = service.confirm(listOf(song), song.quality) { _, _ -> error("missing identity admitted") }
        assertEquals(1, result.admissionFailedCount)
        assertEquals(0, port.calls)
    }

    @Test fun disabledAssemblyCannotEnablePreparationByTogglingPortLater() = runBlocking {
        var enabled = false
        var calls = 0
        val port = object : StandardVipPreparationPort {
            override val supported get() = enabled
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) = true
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                calls++; return VipPreparationOperationResult.SuccessReported
            }
        }
        val service = StandardDownloadConfirmationService(
            StandardDownloadAdmissionRepository { _, quality -> StandardDownloadQualityAdmission.Authorized(quality, null) },
            DownloadSourceRepository { error("must stay in original assembly") },
            FileVipPreparationLedger(File(temporary.root, "unused")),
            authority = { null }, isCurrent = { false }, targetFor = { _, _ -> null }, port = port)
        enabled = true
        val result = service.confirm(listOf(song), song.quality, admit = ::managed)
        assertEquals(1, result.newlyAdmittedCount)
        assertEquals(0, calls)
    }

    @Test fun preparationTargetUsesAdvertisedQualityHashAndRejectsMissingOrAmbiguousIdentity() = runBlocking {
        val capability = DownloadQualityCapability(song.quality, "d".repeat(32), DownloadAccess.VipRequired)
        val repository = DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Success(listOf(capability))
        }
        assertEquals(target.copy(displayName = "Artist - Fixture"),
            resolveVipPreparationTarget(song, song.quality, repository))
        assertNull(resolveVipPreparationTarget(song.copy(providerAlbumAudioId = null), song.quality, repository))
        val hydrated = resolveVipPreparationTarget(
            song.copy(providerAlbumAudioId = null), song.quality, repository,
            hydrate = { request, hashes, _ ->
                assertEquals("123", request.songRef?.nativeId)
                assertEquals("d".repeat(32), hashes[song.quality])
                "987" to "654"
            },
        )
        assertEquals("987", hydrated?.albumAudioId)
        assertEquals("654", hydrated?.albumId)
        assertNull(resolveVipPreparationTarget(
            song.copy(providerAlbumAudioId = null, providerAlbumId = "999"),
            song.quality, repository,
            hydrate = { _, _, _ -> "987" to "654" },
        ))
        assertNull(resolveVipPreparationTarget(song, song.quality, DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Success(listOf(capability, capability.copy(providerRenditionHash = "e".repeat(32))))
        }))
    }

    private fun service(port: StandardVipPreparationPort, sources: DownloadSourceRepository,
        transferSources: PreparedStandardTransferSource? = null) =
        StandardDownloadConfirmationService(
            StandardDownloadAdmissionRepository { _, _ -> StandardDownloadQualityAdmission.Unresolved }, sources,
            FileVipPreparationLedger(File(temporary.root, "ledger")),
            authority = { authority }, isCurrent = { it == authority }, targetFor = { _, _ -> target }, port = port,
            transferSources = transferSources,
        )
}
