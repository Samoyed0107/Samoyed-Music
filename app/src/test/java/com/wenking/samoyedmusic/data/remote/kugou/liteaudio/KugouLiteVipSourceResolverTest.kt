package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KugouLiteVipSourceResolverTest {
    @Test fun providerNativeHiResResolvesUnderOneAuthorityAndLeaseRetires() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequest>()
        var elapsed = 100L
        val session = SessionFixture { request ->
            calls += request
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, "auth"))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HI, "flac"))
                else -> error("Unexpected " + request.purpose.value)
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { elapsed })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
            as LiteVipSourceResult.Success
        assertEquals(AudioQuality.HiRes, result.source.effectiveQuality)
        assertEquals(HI, result.source.effectiveRenditionHash)
        assertEquals(AudioQuality.HiRes, result.source.resolvedQuality)
        assertEquals(
            listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            calls.map { it.purpose },
        )
        val guard = requireNotNull(result.source.playable.guard)
        assertTrue(guard.isCurrent())
        elapsed += KugouLiteVipSourceResolver.SOURCE_LEASE_MS
        assertFalse(guard.isCurrent())
    }

    @Test fun pageAndModuleContextReachChargedLogicalRequestWithoutCredentialInjection() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals("967177915", request.query["page_id"])
                    assertEquals("356753938,823673182", request.query["ppage_id"])
                    assertEquals("player", request.query["module"])
                    assertFalse(request.query.containsKey("token"))
                    assertFalse(request.query.containsKey("userid"))
                    AuthenticatedResponse(200, source(HI, "flac"))
                }
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(
                providerNativeRequest(AudioQuality.HiRes),
                pageContext = LiteVipPageContext("967177915", "356753938,823673182"),
                module = "player",
            ),
        )
        assertTrue(result is LiteVipSourceResult.Success)
    }

    @Test fun unsupportedImplicitPageTicketReturnsTypedFailureBeforeProviderDispatch() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequest>()
        val session = SessionFixture { request ->
            calls += request
            error("Special page ticket authority is not owned by Stage A")
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.UnsupportedPageAuthorization),
            KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(
                    providerNativeRequest(AudioQuality.Standard),
                    pageContext = LiteVipPageContext("810079944", "356753938"),
                ),
            ),
        )
        assertTrue(calls.isEmpty())
    }

    @Test fun backupUrlAndDeviceValidationRemainFirstClassOutcomes() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"errcode":0,"error_code":0,"url":[],"backup_url":["https://backup.kugou.com/a.flac"],"hash":"$HI","std_hash":"$STD","extName":"flac"}""",
                )
                else -> error("Unexpected")
            }
        }
        val success = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
            as LiteVipSourceResult.Success
        assertEquals("https://backup.kugou.com/a.flac", success.source.playable.uri)

        val validating = object : LiteVipAuthRuntime {
            override fun availability() = ProductionMediaAuthAvailability.ReAuthRequired(
                AuthFailure.DeviceValidationRequired("synthetic"),
            )
            override fun isCurrent(context: AuthenticatedRequestContext) = false
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.DeviceValidationRequired),
            KugouLiteVipSourceResolver(validating, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.Standard))),
        )
    }

    @Test fun deniedHiResFallsToFreeSqButExactManualCannot() = runBlocking {
        fun session() = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithFreeSq())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals(SQ, request.query["hash"])
                    assertEquals("flac", request.query["quality"])
                    AuthenticatedResponse(200, source(SQ, "flac"))
                }
                else -> error("Unexpected")
            }
        }
        val fallback = KugouLiteVipSourceResolver(session().runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
            as LiteVipSourceResult.Success
        assertEquals(AudioQuality.SuperQuality, fallback.source.effectiveQuality)
        assertEquals(AudioQuality.SuperQuality, fallback.source.resolvedQuality)
        val exact = KugouLiteVipSourceResolver(session().runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes), LiteVipQualityIntent.EXACT_MANUAL),
        )
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.InsufficientEntitlement), exact)
    }

    @Test fun incompleteGrantFailsClosedBeforeChargedSource() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, "incomplete"))
                else -> error("Charged source must not run")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.MissingContentAuthorization), result)
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE), calls)
    }

    @Test fun canonicalMixSongHydratesAlbumAudioIdWithoutInventingIt() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequest>()
        val session = SessionFixture { request ->
            calls += request
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null, false))
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$HI"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals("222", request.query["album_audio_id"])
                    AuthenticatedResponse(200, source(HI, "flac"))
                }
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(canonicalRequest()))
        assertTrue(result is LiteVipSourceResult.Success)
        assertEquals(
            listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_IDENTITY_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            calls.map { it.purpose },
        )
    }

    @Test fun canonicalHydrationMismatchIsRejectedInsteadOfInventingIdentity() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null, false))
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":333,"album_id":999},"audio_info":{"hash":"$STD","hash_high":"$HI"}}]}""",
                )
                else -> error("Charged source must not run after identity mismatch")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalRequest())),
        )
    }

    @Test fun staleAuthorityDuringOperationCannotPublishSource() = runBlocking {
        lateinit var session: SessionFixture
        session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> {
                    session.current = false
                    AuthenticatedResponse(200, entitlement(true))
                }
                else -> error("No later dispatch after stale authority")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
    }

    @Test fun restoringAndLoggedOutNeverDispatchProviderRequests() = runBlocking {
        fun runtime(availability: ProductionMediaAuthAvailability) = object : LiteVipAuthRuntime {
            override fun availability() = availability
            override fun isCurrent(context: AuthenticatedRequestContext) = false
        }
        val request = LiteVipSourceRequest(providerNativeRequest(AudioQuality.Standard))
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.Restoring),
            KugouLiteVipSourceResolver(
                runtime(ProductionMediaAuthAvailability.Restoring),
                { 1L },
            ).resolve(request),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut),
            KugouLiteVipSourceResolver(
                runtime(ProductionMediaAuthAvailability.LoggedOut),
                { 1L },
            ).resolve(request),
        )
    }

    @Test fun transportFailuresRemainTyped() = runBlocking {
        fun resolver(response: AuthenticatedResponse): KugouLiteVipSourceResolver {
            val session = SessionFixture { response }
            return KugouLiteVipSourceResolver(session.runtime, { 1L })
        }
        val request = LiteVipSourceRequest(providerNativeRequest(AudioQuality.Standard))
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.Timeout),
            resolver(AuthenticatedResponse(599, "Timeout")).resolve(request),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.Network),
            resolver(AuthenticatedResponse(599, "Network")).resolve(request),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.RateLimited),
            resolver(AuthenticatedResponse(429, "rate")).resolve(request),
        )
    }

    @Test fun hashMismatchUnsafeUriWrongBackendAndWrongNamespaceAreRejected() = runBlocking {
        fun failureSession(sourceBody: String) = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, sourceBody)
                else -> error("Unexpected")
            }
        }
        val mismatch = failureSession(source(SQ, "flac"))
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            KugouLiteVipSourceResolver(mismatch.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
        val wrongContainer = failureSession(source(HI, "mp3"))
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            KugouLiteVipSourceResolver(wrongContainer.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
        val unsafe = failureSession(
            """{"status":1,"errcode":0,"error_code":0,"url":["https://evil.example/a.flac"],"hash":"$HI","std_hash":"$STD","extName":"flac","timeLength":210,"bitRate":1000000,"fileSize":123456}""",
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.MediaUriRejected),
            KugouLiteVipSourceResolver(unsafe.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
        val ordinary = SessionFixture { error("No dispatch") }
        val wrongBackend = providerNativeRequest(AudioQuality.Standard).copy(
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.Known(KugouBackend.STANDARD),
                KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222"),
            ),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.WrongBackend),
            KugouLiteVipSourceResolver(ordinary.runtime, { 1L }).resolve(LiteVipSourceRequest(wrongBackend)),
        )
        val wrongNamespace = SessionFixture(KugouSessionNamespace.STANDARD) { error("No dispatch") }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession),
            KugouLiteVipSourceResolver(wrongNamespace.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.Standard))),
        )
    }

    @Test fun duplicateSameTierHashKeepsTheExactSelectedGrantAndAccessRow() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222,"tracker_info":{"auth":"incomplete"}},{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HI, "flac"))
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
        assertTrue(result is LiteVipSourceResult.Success)
        assertEquals(
            listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            calls,
        )
    }

    @Test fun malformedTrackerCannotCollapseIntoOrdinaryNoGrantChargedRequest() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"tracker_info":[]}]}]}""",
                )
                else -> error("Charged source must not run for malformed grant evidence")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.MissingContentAuthorization),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE), calls)
    }

    @Test fun stringBusinessErrorCannotBeErasedIntoSourceSuccess() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, false, null))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":"39901","url":["https://fsandroid.kugou.com/a.flac"],"hash":"$HI","std_hash":"$STD","extName":"flac"}""",
                )
                else -> error("Unexpected")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(39901)),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
    }

    @Test fun explicitUnrelatedPrivilegeResourceIsRejectedBeforeChargedDispatch() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$OTHER","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0}]}]}""",
                )
                else -> error("Unrelated resource must not reach charged source")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidIdentity),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE), calls)
    }

    @Test fun impossibleCalendarEntitlementCannotAuthorizeChargedSource() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":"2020-01-01 00:00:00","vip_end_time":"2030-02-30 00:00:00"}]}}""",
                )
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null))
                else -> error("Invalid entitlement must not reach charged source")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InsufficientEntitlement),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(
                    LiteVipSourceRequest(
                        providerNativeRequest(AudioQuality.HiRes),
                        qualityIntent = LiteVipQualityIntent.EXACT_MANUAL,
                    ),
                ),
        )
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE), calls)
    }

    @Test fun canonicalHydrationUsesSelectedExactRowInsteadOfFirstSameTierRow() = runBlocking {
        fun privilegeBody() =
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"$OTHER","status":0,"privilege":10,"fail_process":12,"pay_type":3},{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0,"tracker_info":{"ticket":"selected-ticket","open_time":171}}]}]}"""

        val successCalls = mutableListOf<AuthenticatedRequestPurpose>()
        val successSession = SessionFixture { request ->
            successCalls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeBody())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$HI"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals(HI, request.query["hash"])
                    assertEquals("selected-ticket", request.query["grant_ticket"])
                    AuthenticatedResponse(200, source(HI, "flac"))
                }
                else -> error("Unexpected")
            }
        }
        assertTrue(
            KugouLiteVipSourceResolver(successSession.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalRequest())) is LiteVipSourceResult.Success,
        )
        assertEquals(
            listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_IDENTITY_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            successCalls,
        )

        val conflictCalls = mutableListOf<AuthenticatedRequestPurpose>()
        val conflictSession = SessionFixture { request ->
            conflictCalls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeBody())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$OTHER"}}]}""",
                )
                else -> error("Conflicting selected-row hydration must not reach charged source")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
            KugouLiteVipSourceResolver(conflictSession.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalRequest())),
        )
        assertEquals(
            listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_IDENTITY_PURPOSE),
            conflictCalls,
        )
    }

    @Test fun canonicalStandardChildCannotShadowRequestedBaseHash() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"128","level":2,"hash":"$OTHER","status":1,"privilege":0,"fail_process":0,"pay_type":0},{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0}]}]}""",
                )
                else -> error("Contradictory Standard child must fail before canonical hydration or charged source")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalRequest())),
        )
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_PRIVILEGE_PURPOSE), calls)
    }

    @Test fun conflictingChargedBusinessCodesPreserveTheNonzeroDiagnostic() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, false, null))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"errcode":39901,"error_code":0,"url":["https://fsandroid.kugou.com/a.flac"],"hash":"$HI","std_hash":"$STD","extName":"flac"}""",
                )
                else -> error("Unexpected")
            }
        }
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(39901)),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
    }

    private class SessionFixture(
        namespace: KugouSessionNamespace = KugouSessionNamespace.LITE,
        execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse,
    ) {
        var current = true
        private val context = AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            SessionGeneration(7, namespace),
            AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            AuthenticatedRequestExecutor { execute(it) },
            namespace,
        )
        val runtime = object : LiteVipAuthRuntime {
            override fun availability() = ProductionMediaAuthAvailability.Available(context)
            override fun isCurrent(context: AuthenticatedRequestContext) =
                current && context == this@SessionFixture.context
        }
    }

    private fun providerNativeRequest(quality: AudioQuality) = RemotePlaybackSourceRequest(
        RemotePlaybackSourceIdentity.KugouProviderNative("222", "444"),
        STD, PlaybackAccess.Unresolved, quality,
        KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222"),
        ),
    )

    private fun canonicalRequest() = RemotePlaybackSourceRequest(
        RemotePlaybackSourceIdentity.CanonicalCatalog(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001"),
            null, "444",
        ),
        STD, PlaybackAccess.Unresolved, AudioQuality.HiRes,
        KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001"),
        ),
    )

    private fun entitlement(active: Boolean): String {
        val flag = if (active) "1" else "0"
        return """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":$flag,"is_paid_vip":$flag,"purchased_type":1,"userid":42,"vip_begin_time":"2026-01-01","vip_end_time":"2030-01-01","y_type":7}]}}"""
    }

    private fun privilege(hash: String, vip: Boolean, grant: String?, includeAlbumAudio: Boolean = true): String {
        val tracker = when (grant) {
            "auth" -> ""","tracker_info":{"auth":"grant-auth","module_id":9,"open_time":"170"}"""
            "incomplete" -> ""","tracker_info":{"auth":"half-only"}"""
            else -> ""
        }
        val album = if (includeAlbumAudio) ""","album_audio_id":222""" else ""
        val access = if (vip) "\"status\":0,\"privilege\":10,\"fail_process\":12,\"pay_type\":3"
        else "\"status\":1,\"privilege\":0,\"fail_process\":0,\"pay_type\":0"
        return """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0$album,"relate_goods":[{"quality":"high","level":6,"hash":"$hash",$access$album$tracker}]}]}"""
    }

    private fun privilegeWithFreeSq() =
        """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222},{"quality":"flac","level":5,"hash":"$SQ","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}]}"""

    private fun source(hash: String, ext: String) =
        """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.$ext"],"hash":"$hash","std_hash":"$STD","extName":"$ext","timeLength":210,"bitRate":1000000,"fileSize":123456}"""

    private companion object {
        const val OTHER = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val SQ = "cccccccccccccccccccccccccccccccc"
        const val HI = "dddddddddddddddddddddddddddddddd"
    }
}
