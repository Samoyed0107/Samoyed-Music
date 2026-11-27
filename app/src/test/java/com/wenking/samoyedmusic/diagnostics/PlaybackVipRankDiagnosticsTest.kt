package com.wenking.samoyedmusic.diagnostics

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityInvalidReason
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityObservationCategory
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouTrackerAuthenticatedPolicy
import com.wenking.samoyedmusic.data.remote.kugou.auth.UnacceptedAuthProviderWireException
import com.wenking.samoyedmusic.data.remote.kugou.auth.kugouTrackerUserVerifyRequest
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackVipRankDiagnosticsTest {
    @Test
    fun missingDfidIsVisibleBeforeUserVerifyNetworkStart() {
        val lines = mutableListOf<String>()
        val sink = PlaybackVipRankDiagnosticSink(enabled = true, sink = lines::add)
        val attempt = PlaybackDiagnosticAttempt(7L)
        attempt.beginTrackerStage(PlaybackTrackerStage.USER_VERIFY)
        val credential = AccountCredentialEnvelope(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "424242"),
            token = "synthetic-token-never-logged",
            credentialVersion = 1,
        )
        val missingDfidDevice = InstallDeviceIdentity(
            installationId = "install-1",
            providerSeed = "seed-1",
            mid = "0123456789abcdef0123456789abcdef",
            uuid = "uuid-1",
            deviceCode = "android-test",
            dfid = null,
        )

        val prepared = KugouTrackerAuthenticatedPolicy().prepare(
            kugouTrackerUserVerifyRequest(),
            credential,
            missingDfidDevice,
        )
        assertEquals("-", prepared.request.url.queryParameter("dfid"))
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            KugouTrackerAuthenticatedPolicy().prepare(
                kugouTrackerUserVerifyRequest().copy(query = mapOf("token" to "bad")),
                credential,
                missingDfidDevice,
            )
        }
        val wire = attempt.trackerObservation(PlaybackTrackerStage.USER_VERIFY)

        sink.emit(PlaybackDiagnosticRecords.dfid(attempt, present = false))
        sink.emit(PlaybackDiagnosticRecords.deviceState(attempt, PlaybackDeviceRegisteredState.MISSING))
        sink.emit(
            PlaybackDiagnosticRecords.trackerStage(
                attempt = attempt,
                stage = PlaybackTrackerStage.USER_VERIFY,
                attempted = true,
                networkStarted = wire.networkStarted,
                httpStatus = wire.httpStatus,
                providerStatus = wire.providerStatus,
                providerErrorCode = wire.providerErrorCode,
                failureClass = PlaybackDiagnosticFailureClass.MISSING_DFID,
                authPresent = false,
                openTimePresent = false,
            ),
        )

        assertTrue(lines[0].contains("event=DFID_PRESENT"))
        assertTrue(lines[0].contains("present=false"))
        assertTrue(lines[1].contains("state=MISSING"))
        assertTrue(lines[2].contains("event=USER_VERIFY"))
        assertTrue(lines[2].contains("network_started=false"))
        assertFalse(lines.joinToString(" ").contains(credential.token))
    }

    @Test
    fun rankSourceProvenanceRegistryContainsOnlyAuthoritativeOccurrenceAuthority() {
        val methodNames = RankPlaybackDiagnosticRegistry::class.java.declaredMethods.map { it.name }.toSet()
        val fieldNames = RankPlaybackDiagnosticRegistry::class.java.declaredFields.map { it.name }.toSet()

        assertFalse("process-global pending queue marker survived", "markPendingQueue" in methodNames)
        assertFalse("process-global pending queue consumer survived", "consumePendingQueue" in methodNames)
        assertFalse(
            "process-global Song-ID pending authority survived",
            fieldNames.any { it.contains("pendingRankQueueSongIds", ignoreCase = true) },
        )

        RankPlaybackDiagnosticRegistry.markOccurrence("rank-occurrence")
        assertTrue(RankPlaybackDiagnosticRegistry.containsOccurrence("rank-occurrence"))
        assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence("search-occurrence"))

        RankPlaybackDiagnosticRegistry.removeOccurrence("rank-occurrence")
        assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence("rank-occurrence"))
    }

    @Test
    fun privilegeEvidenceRetainsBusinessOnlyDataClassShape() {
        val methods = KugouPrivilegeEvidence::class.java.declaredMethods.map { it.name }.toSet()
        assertTrue("component1 missing", "component1" in methods)
        assertTrue("component2 missing", "component2" in methods)
        assertTrue("quality-specific business access evidence missing", "component3" in methods)
        assertTrue("independent top rendition business evidence missing", "component4" in methods)
        assertTrue("quality-specific favorite-write business metadata missing", "component5" in methods)
        assertFalse("diagnostic metadata changed data-class component semantics", "component6" in methods)

        val evidence = KugouPrivilegeEvidence(PlaybackAccess.Free, emptyMap())
        assertEquals(evidence, evidence.copy())
    }

    @Test
    fun rendererCannotExposeProviderSecrets() {
        val line = PlaybackDiagnosticRecords.finalSource(
            attempt = PlaybackDiagnosticAttempt(11L, PlaybackDiagnosticSourceKind.SEARCH_RESTRICTED),
            attempted = true,
            networkStarted = true,
            httpStatus = 200,
            providerStatus = 1,
            providerErrorCode = 0,
            failureClass = PlaybackDiagnosticFailureClass.NONE,
            authPresent = true,
            openTimePresent = true,
            failProcess = setOf(PlaybackFailProcessCategory.PKG, PlaybackFailProcessCategory.BUY),
            urlCandidateCount = 3,
            safeCandidateCount = 1,
            selectedUri = true,
            requestedQuality = PlaybackPrivilegeQualityCategory.HIRES,
            effectiveQuality = PlaybackPrivilegeQualityCategory.SQ,
            authIdentityType = RuntimeIdentityType.ALBUM_AUDIO_ID,
        ).render()

        assertTrue(line.contains("requested_quality=HIRES"))
        assertTrue(line.contains("effective_quality=SQ"))
        assertTrue(line.contains("auth_identity_type=ALBUM_AUDIO_ID"))

        for (secret in listOf(
            "token=", "vipToken", "authorization=", "open_time=170", "signature=", "key=",
            "https://", "cookie=", "e255c7511aed08294d531664b0be6805", "dfid-", "mid=", "uuid-",
            "本次请求需要验证",
        )) {
            assertFalse("diagnostic leaked $secret: $line", line.contains(secret, ignoreCase = true))
        }
    }

    @Test
    fun preFinalInvalidReasonIsClosedCategoryOnly() {
        val line = PlaybackDiagnosticRecords.preFinalInvalid(
            PlaybackDiagnosticAttempt(12L, PlaybackDiagnosticSourceKind.SEARCH_RESTRICTED),
            PlaybackPreFinalInvalidReason.IDENTITY_QUALITY_HASH_CONFLICT,
        ).render()

        assertTrue(line.contains("event=PRE_FINAL_INVALID"))
        assertTrue(line.contains("reason=IDENTITY_QUALITY_HASH_CONFLICT"))
        for (secret in listOf(
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "mixsongid=",
            "album_audio_id=",
            "token=",
            "authorization=",
            "https://",
        )) {
            assertFalse("pre-final diagnostic leaked $secret: $line", line.contains(secret, ignoreCase = true))
        }
    }

    @Test
    fun identityObservationRejectAndPrivilegeTupleAreClosedCategoryOnly() {
        val attempt = PlaybackDiagnosticAttempt(13L, PlaybackDiagnosticSourceKind.SEARCH_RESTRICTED)
        val observation = PlaybackDiagnosticRecords.identityObservation(
            attempt,
            KugouAudioIdentityObservationCategory.HQ_HASH_CONFLICT,
        ).render()
        val reject = PlaybackDiagnosticRecords.identityReject(
            attempt,
            KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT,
        ).render()
        val tuple = PlaybackDiagnosticRecords.privilegeTuple(
            attempt = attempt,
            backend = PlaybackPrivilegeBackend.LITE,
            quality = PlaybackPrivilegeQualityCategory.HQ,
            status = PlaybackPrivilegeStatusCategory.STATUS_0,
            privilege = PlaybackPrivilegeValueCategory.PRIVILEGE_10,
            failProcess = PlaybackPrivilegeFailProcessTupleCategory.FAIL_PROCESS_4,
            payType = PlaybackPrivilegePayTypeCategory.PAY_TYPE_3,
        ).render()

        assertTrue(observation.contains("event=IDENTITY_OBSERVATION"))
        assertTrue(observation.contains("category=HQ_HASH_CONFLICT"))
        assertTrue(reject.contains("event=IDENTITY_REJECT"))
        assertTrue(reject.contains("reason=HQ_HASH_CONFLICT"))
        assertTrue(tuple.contains("event=PRIVILEGE_TUPLE"))
        assertTrue(tuple.contains("backend=LITE"))
        assertTrue(tuple.contains("quality=HQ"))
        assertTrue(tuple.contains("status_category=STATUS_0"))
        assertTrue(tuple.contains("privilege_category=PRIVILEGE_10"))
        assertTrue(tuple.contains("fail_process_category=FAIL_PROCESS_4"))
        assertTrue(tuple.contains("pay_type_category=PAY_TYPE_3"))

        assertEquals(PlaybackPrivilegeStatusCategory.STATUS_2, privilegeStatusCategory(2))
        assertEquals(PlaybackPrivilegeStatusCategory.STATUS_MISSING, privilegeStatusCategory(null))
        assertEquals(PlaybackPrivilegeValueCategory.PRIVILEGE_8, privilegeValueCategory(8))
        assertEquals(
            PlaybackPrivilegeFailProcessTupleCategory.FAIL_PROCESS_12,
            privilegeFailProcessTupleCategory(12),
        )
        assertEquals(PlaybackPrivilegePayTypeCategory.PAY_TYPE_2, privilegePayTypeCategory(2))
        assertEquals(PlaybackPrivilegeQualityCategory.HIRES, privilegeProviderQualityCategory("high"))

        val combined = listOf(observation, reject, tuple).joinToString(" ")
        for (secret in listOf(
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "mixsongid=",
            "album_audio_id=",
            "token=",
            "userid=",
            "authorization=",
            "https://",
            "cookie=",
        )) {
            assertFalse("closed-category diagnostics leaked $secret: $combined", combined.contains(secret, ignoreCase = true))
        }
    }

    @Test
    fun freeAndRestrictedAttemptsAreDistinguishable() {
        val free = PlaybackDiagnosticRecords.privilege(
            PlaybackDiagnosticAttempt(1L, PlaybackDiagnosticSourceKind.SEARCH_FREE),
            attempted = true,
            httpStatus = 200,
            providerStatus = 1,
            providerErrorCode = 0,
            access = PlaybackDiagnosticAccess.FREE,
            failProcess = emptySet(),
            failureClass = PlaybackDiagnosticFailureClass.NONE,
        ).render()
        val restricted = PlaybackDiagnosticRecords.privilege(
            PlaybackDiagnosticAttempt(2L, PlaybackDiagnosticSourceKind.SEARCH_RESTRICTED),
            attempted = true,
            httpStatus = 200,
            providerStatus = 1,
            providerErrorCode = 0,
            access = PlaybackDiagnosticAccess.VIP_REQUIRED,
            failProcess = setOf(PlaybackFailProcessCategory.VIP),
            failureClass = PlaybackDiagnosticFailureClass.NONE,
        ).render()

        assertTrue(free.contains("source_kind=SEARCH_FREE"))
        assertTrue(restricted.contains("source_kind=SEARCH_RESTRICTED"))
        assertNotEquals(free, restricted)
    }

    @Test
    fun rankFingerprintExposesOnlyStructureAndDurationUnitEvidence() {
        val row = JsonParser.parseString(
            """{
              "mixsongid":123,
              "ID":"456",
              "FileHash":"RAW_FILE_HASH_SECRET",
              "HQFileHash":"RAW_HQ_HASH_SECRET",
              "SQFileHash":"RAW_SQ_HASH_SECRET",
              "AlbumID":789,
              "Duration":245000,
              "privilege":10,
              "SongName":"SECRET SONG TITLE",
              "info":{"MixSongID":"123","hash":"RAW_INFO_HASH_SECRET","duration":245}
            }""".trimIndent(),
        ).asJsonObject

        val line = rankRowStructuralFingerprint(row).render()

        assertTrue(line.contains("event=RANK_ROW_FINGERPRINT"))
        assertTrue(line.contains("mixsongid=NUMBER"))
        assertTrue(line.contains("MixSongID=STRING"))
        assertTrue(line.contains("FileHash=STRING"))
        assertTrue(line.contains("hq_resource_hash_present=true"))
        assertTrue(line.contains("sq_resource_hash_present=true"))
        assertTrue(line.contains("Duration_unit=MILLISECONDS"))
        assertTrue(line.contains("duration_unit=SECONDS"))
        assertFalse(line.contains("RAW_FILE_HASH_SECRET"))
        assertFalse(line.contains("RAW_HQ_HASH_SECRET"))
        assertFalse(line.contains("RAW_SQ_HASH_SECRET"))
        assertFalse(line.contains("RAW_INFO_HASH_SECRET"))
        assertFalse(line.contains("SECRET SONG TITLE"))
    }

    @Test
    fun finalSourceAndMedia3AreDistinctStages() {
        val attempt = PlaybackDiagnosticAttempt(4L, PlaybackDiagnosticSourceKind.SEARCH_FREE)
        val source = PlaybackDiagnosticRecords.finalSource(
            attempt, true, true, 200, 1, 0, PlaybackDiagnosticFailureClass.NONE,
            authPresent = false, openTimePresent = false, failProcess = emptySet(),
            urlCandidateCount = 1, safeCandidateCount = 1, selectedUri = true,
        ).render()
        val media3 = PlaybackDiagnosticRecords.media3(
            attempt = attempt,
            attempted = true,
            attached = true,
            playbackState = PlaybackDiagnosticMediaState.READY,
            errorClass = PlaybackMedia3ErrorClass.NONE,
            errorCode = PlaybackMedia3ErrorCode.NONE,
        ).render()

        assertTrue(source.contains("event=FINAL_SOURCE"))
        assertTrue(media3.contains("event=MEDIA3_ATTACH"))
        assertNotEquals(source, media3)
    }
}
