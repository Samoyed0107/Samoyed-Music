package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.data.remote.kugou.download.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.download.data.persistence.FileVipPreparationLedger
import com.wenking.samoyedmusic.feature.playlist.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * R37 regressions derived from R36 A/B/B2/C/D/E/F. The real production dependency factory
 * supplies authenticated target and guard capabilities. Anonymous repositories are conflicting
 * controls only, never injected into this Standard assembly. External responses are offline.
 * No real purchase, Android ViewModel, or physical media acceptance is claimed.
 */
class R36AccountCapabilityIntegrationTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun ledgerFile() = File(temporary.root, "ledger-${System.nanoTime()}")

    private class Fixture(val quality: AudioQuality = AudioQuality.HighQuality) {
        var current = true
        var generation = 1L
        var account = "42"
        var vip = 6
        var standardTuple = "0,8,4,3"
        var higherTuple = "0,10,4,3"
        var prepared = true
        var operationResult = VipPreparationOperationResult.SuccessReported
        var operationCalls = 0
        var sourceCalls = 0
        var capabilityCalls = 0
        var admissionCalls = 0
        var transferChecks = 0
        var transferResult: DownloadSourceResult? = null
        val dispatches = mutableListOf<String>()
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
        val song get() = Song(ref.canonicalId(), STD, "Audit fixture", "Synthetic", null, null,
            1000, quality, PlaybackAccess.VipRequired, providerAlbumAudioId = "222", providerAlbumId = "444")
        val request get() = downloadRequestFor(song, quality)!!
        val context get() = AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, account), SessionGeneration(generation, KugouSessionNamespace.STANDARD),
            AccountProvider.KUGOU, AuthenticatedDeviceContext("fixture-mid", "fixture-uuid", "fixture-dfid", "fixture-device"),
            AuthenticatedRequestExecutor { request ->
                dispatches += request.endpoint
                when (request.endpoint) {
                    "/kmr/v2/audio" -> AuthenticatedResponse(200,
                        """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD"}}]}""")
                    "/v3/get_my_info" -> AuthenticatedResponse(200,
                        """{"status":1,"error_code":0,"data":{"userid":$account,"vip_type":$vip}}""")
                    STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(200, privilegeBody())
                    else -> error("Unexpected offline dispatch: ${request.endpoint}")
                }
            }, sessionNamespace = KugouSessionNamespace.STANDARD,
        )
        val authority = KugouStandardDownloadPrivilegeAuthority({ context }, {
            current && it.accountIdentity.nativeUserId == account && it.sessionGeneration.value == generation
        })
        val accountCapabilities = KugouStandardDownloadQualityCapabilityRepository(authority)
        val generationSnapshot get() = StandardDownloadAuthorityGeneration(KugouBackend.STANDARD, context.sessionGeneration)
        val preparationAuthority get() = context.takeIf { current }?.let(VipPreparationAuthority::from)
        fun isCurrent(value: StandardDownloadAuthorityGeneration) = current && value == generationSnapshot
        val sources = KugouDownloadSourceRepository(
            standardPrivilegeAuthority = authority,
            privilegeDataSource = KugouDownloadPrivilegeDataSource { error("Standard source cannot use anonymous authority") },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ -> error("VIP exact source must use authenticated route") },
            authenticatedSourceDataSource = object : KugouAuthenticatedDownloadSourceDataSource {
                override suspend fun fetch(albumAudioId: String, fileHash: String, requestedQuality: AudioQuality): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> = error("Identity hydration route required")
                override suspend fun fetchWithIdentity(fileHash: String, requestedQuality: AudioQuality, identityLookup: KugouAudioIdentityLookup): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> {
                    sourceCalls++
                    assertEquals(hash(requestedQuality), fileHash)
                    assertEquals("123", identityLookup.mixSongId)
                    val flac = requestedQuality in listOf(AudioQuality.SuperQuality, AudioQuality.HiRes)
                    return KugouAuthenticatedTrackerDataResult.Success(KugouDownloadSourceEvidence(
                        if (prepared) 1 else 2, null, null, null,
                        listOf("https://fixture.invalid/media"), emptyList(), if (flac) "flac" else "mp3",
                        1000, if (flac) null else if (requestedQuality == AudioQuality.Standard) 128000 else 320000, 1234, fileHash, null,
                        marker(requestedQuality), emptyList(), 0,
                    ))
                }
            },
        )
        val admission = DownloadSourceStandardAdmissionRepository(sources)
        val port = object : StandardVipPreparationPort {
            override val supported = true
            override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure) =
                failure == DownloadSourceFailure.ProviderFailure("Kugou Download source status 2") &&
                    binding.target.request.requestedQuality != AudioQuality.Standard
            override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
                operationCalls++
                assertEquals(hash(quality), binding.target.resourceHash)
                assertEquals("222", binding.target.albumAudioId)
                if (operationResult == VipPreparationOperationResult.SuccessReported) prepared = true
                return operationResult
            }
        }
        fun anonymous(access: DownloadAccess) = DownloadQualityCapabilityRepository {
            capabilityCalls++
            DownloadCapabilityResult.Success(AudioQuality.providerRequestable.map {
                DownloadQualityCapability(it, hash(it), access)
            })
        }
        fun assembly(ledgerFile: File) = StandardVipProductionAssembly(
            authority, sources, FileVipPreparationLedger(ledgerFile), { preparationAuthority }, port,
        )

        suspend fun assertPickerCanConfirm() {
            val capabilities = (accountCapabilities.query(DownloadCapabilityQuery.fromSong(song)!!) as DownloadCapabilityResult.Success).capabilities
            val advertised = capabilities.map { PlaylistDownloadOption(it.quality, it.quality.name, null, true, downloadAccess = it.access) }
            val snapshot = generationSnapshot
            val batch = verifyStandardDownloadAdmissions(song, advertised, admission, snapshot, ::isCurrent)
            val options = standardUpgradeOptions(advertised, emptySet(), admissions = batch.admissions, vipPreparationSupported = true)
            assertTrue("Current-account picker must allow the fixture tier", options.single { it.quality == quality }.enabled)
            val selection = PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(song.id))
            val state = PlaylistDownloadQualityState.Content(selection, listOf(song), options)
            assertNotNull(standardDownloadConfirmation(selection, state, quality, listOf(song), batch, snapshot, ::isCurrent, true))
            assertEquals("Picker cannot prepare", 0, operationCalls)
        }

        suspend fun confirm(service: StandardDownloadConfirmationService, guard: PreparedStandardTransferSource): ManagedDownloadBatchResult =
            service.confirm(listOf(song, song), quality, generationSnapshot, ::isCurrent) { songs, _ ->
                admissionCalls++
                transferChecks++
                transferResult = guard.resolve(request)
                // Production controller counts admission before its asynchronously launched
                // transfer. A later guard refusal cannot retroactively mean "no task".
                ManagedDownloadBatchResult(songs.size, 1, 0, 0, 0, 0)
            }

        private fun privilegeBody(): String {
            fun row(q: AudioQuality, tuple: String): String {
                val t = tuple.split(',')
                return """"quality":"${marker(q)}","hash":"${hash(q)}","status":${t[0]},"privilege":${t[1]},"fail_process":${t[2]},"pay_type":${t[3]}"""
            }
            return """{"status":1,"error_code":0,"userinfo":{"vip_type":$vip},"data":[{${row(AudioQuality.Standard, standardTuple)},"album_id":"444","album_audio_id":222,"relate_goods":[${listOf(AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes).joinToString(",") { "{${row(it, higherTuple)},\"id\":777,\"album_id\":444,\"album_audio_id\":222}" }}]}]}"""
        }
    }

    @Test fun r37StandardTupleOverlayRetainsAuthenticatedGoodsForAllHigherTiers() = runBlocking {
        val f = Fixture()
        val snapshot = (f.authority.fetch(DownloadCapabilityQuery.fromSong(f.song)!!) as RemoteDataResult.Success).value
        assertEquals(DownloadAccess.VipRequired, snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access)
        assertEquals(3, snapshot.evidence.goodsCandidates.size)
        for (quality in listOf(AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes)) {
            val goods = snapshot.evidence.goodsCandidates.single { it.quality == quality }
            assertEquals(hash(quality), goods.renditionHash)
            assertEquals(KugouDownloadGoodsIdentity(777, 444, 222), goods.identity)
            assertEquals(DownloadAccess.VipRequired, goods.access)
        }
    }

    @Test fun fixtureA_existingAuthenticatedHqMustSurviveAnonymousUnavailableGuard() = runBlocking {
        val f = Fixture()
        f.assertPickerCanConfirm()
        val anonymous = f.anonymous(DownloadAccess.Unavailable())
        assertTrue((anonymous.query(DownloadCapabilityQuery.fromSong(f.song)!!) as DownloadCapabilityResult.Success)
            .capabilities.all { it.access is DownloadAccess.Unavailable })
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        val result = f.confirm(assembly.confirmation, guard)
        assertEquals(0, f.operationCalls)
        assertEquals("A: rejected at authorizeExisting -> anonymous validatedResolution, before managed callback", 1, result.newlyAdmittedCount)
    }

    @Test fun fixtureB_status2MustBuildTargetAndPrepareOnceDespiteAnonymousDenial() = runBlocking {
        val f = Fixture().apply { prepared = false }
        f.assertPickerCanConfirm()
        val anonymous = f.anonymous(DownloadAccess.Unavailable())
        assertTrue((anonymous.query(DownloadCapabilityQuery.fromSong(f.song)!!) as DownloadCapabilityResult.Success)
            .capabilities.all { it.access is DownloadAccess.Unavailable })
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        val result = f.confirm(assembly.confirmation, guard)
        assertEquals("B: targetFor returned null from anonymous Unavailable; operation never called", 1, f.operationCalls)
        assertEquals(1, result.newlyAdmittedCount)
    }

    @Test fun fixtureB2_successfulPreparationMustSurviveLaterAnonymousDenialAtTransfer() = runBlocking {
        val f = Fixture().apply { prepared = false }
        var anonymousReads = 0
        val anonymous = DownloadQualityCapabilityRepository {
            anonymousReads++
            DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(f.quality, hash(f.quality),
                if (!f.prepared) DownloadAccess.VipRequired else DownloadAccess.Unavailable())))
        }
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        val result = f.confirm(assembly.confirmation, guard)
        assertEquals(1, f.operationCalls)
        assertEquals(1, f.admissionCalls)
        assertTrue(f.prepared)
        assertTrue((anonymous.query(DownloadCapabilityQuery.fromSong(f.song)!!) as DownloadCapabilityResult.Success)
            .capabilities.single().access is DownloadAccess.Unavailable)
        assertEquals(1, result.newlyAdmittedCount)
        assertTrue("B2: task admission was reached after status1, but anonymous capability vetoed the transfer source",
            f.transferResult is DownloadSourceResult.Success)
    }

    @Test fun fixtureC_currentAccountDenialCannotBorrowAnonymousFreeSource() = runBlocking {
        val f = Fixture().apply { higherTuple = "0,2,4,1" }
        val anonymous = f.anonymous(DownloadAccess.Free)
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        val result = f.confirm(assembly.confirmation, guard)
        assertEquals(0, result.newlyAdmittedCount)
        assertEquals(0, f.sourceCalls)
        assertEquals(0, f.operationCalls)
        assertEquals(0, f.admissionCalls)
    }

    @Test fun fixtureD_r20hStandardCandidateExactSourceMustSurviveIntegratedGuard() = runBlocking {
        val f = Fixture(AudioQuality.Standard)
        val capability = (f.accountCapabilities.query(DownloadCapabilityQuery.fromSong(f.song)!!) as DownloadCapabilityResult.Success)
            .capabilities.single { it.quality == AudioQuality.Standard }
        assertEquals(DownloadAccess.VipRequired, capability.access)
        assertTrue(f.admission.verify(f.song, AudioQuality.Standard) is StandardDownloadQualityAdmission.Authorized)
        val anonymous = KugouDownloadQualityCapabilityRepository(privilegeDataSource = KugouDownloadPrivilegeDataSource {
            // The actual anonymous tuple parser, not a fixture granting the VIP exception.
            KugouDownloadPrivilegeResponseParser().parse("""{"status":1,"error_code":0,"data":[{"quality":"128","hash":"$STD","status":0,"privilege":8,"fail_process":4,"pay_type":3}]}""")
        })
        val anonymousResult = anonymous.query(DownloadCapabilityQuery.fromSong(f.song)!!)
        assertTrue("D precondition: anonymous evidence must parse successfully", anonymousResult is DownloadCapabilityResult.Success)
        assertTrue((anonymousResult as DownloadCapabilityResult.Success).capabilities.single().access is DownloadAccess.Unavailable)
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        val result = f.confirm(assembly.confirmation, guard)
        assertEquals(0, f.operationCalls)
        assertEquals("D: R20H source success rejected by R33 guard's anonymous Standard tuple", 1, result.newlyAdmittedCount)
    }

    @Test fun fixtureE_hqWithOneAccountCapabilityAdmitsExactMp3() = runBlocking { unifiedCapabilityControl(AudioQuality.HighQuality) }
    @Test fun fixtureE_sqWithOneAccountCapabilityAdmitsExactFlac() = runBlocking { unifiedCapabilityControl(AudioQuality.SuperQuality) }
    @Test fun fixtureE_hiresWithOneAccountCapabilityAdmitsExactFlac() = runBlocking { unifiedCapabilityControl(AudioQuality.HiRes) }

    private suspend fun unifiedCapabilityControl(quality: AudioQuality) {
        val f = Fixture(quality).apply { prepared = false }
        f.assertPickerCanConfirm()
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        val result = f.confirm(assembly.confirmation, guard)
        assertEquals(1, f.operationCalls)
        assertEquals(1, result.newlyAdmittedCount)
        val source = (f.transferResult as DownloadSourceResult.Success).descriptor
        assertEquals(hash(quality), source.providerRenditionHash)
        assertEquals(quality, source.resolvedQuality)
        assertFalse(source.providerFallback)
        assertEquals(if (quality == AudioQuality.HighQuality) DownloadContainerFamily.Mp3 else DownloadContainerFamily.Flac, source.containerFamily)
        assertFalse(source.matchesExact(source.requestIdentity, hash(AudioQuality.Standard)))
        assertFalse(source.copy(resolvedQuality = AudioQuality.Standard, providerFallback = true).matchesExact(source.requestIdentity, hash(quality)))
        assertFalse(source.copy(extension = "ogg", containerFamily = DownloadContainerFamily.Unknown).matchesExact(source.requestIdentity, hash(quality)))
        // Repeat confirmation uses exact source and cannot repeat an operation.
        f.confirm(assembly.confirmation, guard)
        assertEquals(1, f.operationCalls)
    }

    @Test fun fixtureF_unknownPersistsAcrossRecreationAndDoesNotPrepareAgain() = runBlocking {
        val f = Fixture().apply { prepared = false; operationResult = VipPreparationOperationResult.Unknown }
        val ledger = ledgerFile()
        val assembly = f.assembly(ledger)
        val guard = assembly.transferSources!!
        assertEquals(0, f.confirm(assembly.confirmation, guard).newlyAdmittedCount)
        val recreated = f.assembly(ledger)
        assertEquals(0, f.confirm(recreated.confirmation, recreated.transferSources!!).newlyAdmittedCount)
        assertEquals(1, f.operationCalls)
        val target = resolveVipPreparationTarget(f.song, f.quality, f.accountCapabilities)!!
        val key = VipPreparationBinding(target, f.preparationAuthority!!).key
        assertEquals(VipPreparationState.Unknown, FileVipPreparationLedger(ledger).read(key)?.state)
        assertEquals(0, f.admissionCalls)
    }

    @Test fun fixtureF_expiredSessionCannotBorrowAnonymousFreeCapability() = runBlocking {
        val f = Fixture().apply { current = false }
        val anonymous = f.anonymous(DownloadAccess.Free)
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        assertEquals(0, f.confirm(assembly.confirmation, guard).newlyAdmittedCount)
        assertEquals(0, f.operationCalls)
        assertEquals(0, f.sourceCalls)
        assertEquals(0, f.admissionCalls)
    }

    @Test fun fixtureF_oldPermitCannotFollowAccountOrGenerationSwitch() = runBlocking {
        val f = Fixture()
        val assembly = f.assembly(ledgerFile())
        val guard = assembly.transferSources!!
        assertTrue(guard.authorizeExisting(f.request, f.preparationAuthority))
        f.generation++
        assertTrue(guard.resolve(f.request) is DownloadSourceResult.Failure)
        assertTrue(guard.authorizeExisting(f.request, f.preparationAuthority))
        f.account = "99"
        assertTrue(guard.resolve(f.request) is DownloadSourceResult.Failure)
        assertEquals(0, f.operationCalls)
    }

    @Test fun fixtureD_sameStandardTupleDoesNotPromoteFreeAccount() = runBlocking {
        val f = Fixture(AudioQuality.Standard).apply { vip = 0 }
        val capabilities = (f.accountCapabilities.query(DownloadCapabilityQuery.fromSong(f.song)!!) as DownloadCapabilityResult.Success).capabilities
        assertTrue(capabilities.single { it.quality == AudioQuality.Standard }.access is DownloadAccess.Unavailable)
        assertTrue(f.admission.verify(f.song, AudioQuality.Standard) is StandardDownloadQualityAdmission.Restricted)
        assertEquals(0, f.sourceCalls)
        assertEquals(0, f.operationCalls)
    }

    companion object {
        private val STD = "a".repeat(32)
        private fun hash(q: AudioQuality) = when(q) {
            AudioQuality.Standard -> STD
            AudioQuality.HighQuality -> "b".repeat(32)
            AudioQuality.SuperQuality -> "c".repeat(32)
            AudioQuality.HiRes -> "d".repeat(32)
            else -> error("Unsupported fixture quality")
        }
        private fun marker(q: AudioQuality) = when(q) {
            AudioQuality.Standard -> "128"
            AudioQuality.HighQuality -> "320"
            AudioQuality.SuperQuality -> "flac"
            AudioQuality.HiRes -> "high"
            else -> error("Unsupported fixture quality")
        }
    }
}
