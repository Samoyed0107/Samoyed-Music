package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.purchased.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class KugouLiteVipShortPathResolverTest {
    @Test fun hydrationFailureOriginIsVisibleWithoutDroppingExistingTransportDiagnostics() = runBlocking {
        val lines = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            for ((category, expected) in listOf(
                AuthFailureDiagnosticCategory.TLS to "FAILURE",
                AuthFailureDiagnosticCategory.PROVIDER to "FAILURE",
                AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT to "LOCAL_POLICY_REJECT",
                AuthFailureDiagnosticCategory.PROVIDER_HTTP_ERROR to "PROVIDER_HTTP_ERROR",
            )) {
                lines.clear()
                val status = if (category == AuthFailureDiagnosticCategory.TLS || category == AuthFailureDiagnosticCategory.PROVIDER) 599 else 400
                val session = SessionFixture { request ->
                    when (request.purpose) {
                        LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                        LITE_VIP_SHORT_IDENTITY_PURPOSE -> AuthenticatedResponse(status, "secret-token-sentinel", failureCategory = category)
                        else -> error("Failed hydration must not dispatch authorization or source")
                    }
                }
                val result = withContext(PlaybackDiagnosticAttempt(503L)) {
                    KugouLiteVipShortPathResolver(session.runtime, { 1L })
                        .resolve(LiteVipSourceRequest(canonicalStandardRequest()))
                }
                assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(status)), result)
                assertTrue("$category: $lines", lines.any { it.contains("stage=VIP_IDENTITY_HYDRATION category=$expected http_status=$status") })
                assertFalse(lines.any { it.contains("secret-token-sentinel") })
            }
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
        }
    }

    @Test fun nonVipPurchasedHintDoesNotPreblockExactSongAuthorizationAndChargedSource() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        var purchasedLookups = 0
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"userid":42,"album_audio_id":222,"hash":"$STD","auth":"song-auth","open_time":1787673734,"module_id":51}}""",
                    )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals("0", request.query["vip_type"])
                    AuthenticatedResponse(200, source())
                }
                else -> error("Unexpected Purchased short-path dispatch")
            }
        }
        val purchased = PurchasedPlaybackEvidenceSource { context, probe ->
            purchasedLookups++
            assertEquals(KugouSessionNamespace.LITE, context.sessionNamespace)
            assertEquals(AudioQuality.Standard, probe.renditionQuality)
            assertEquals(STD, probe.renditionHash)
            PurchasedPlaybackEvidenceResult.Current(
                PurchasedContentEvidence(
                    context.accountIdentity,
                    context.sessionGeneration,
                    context.sessionNamespace,
                    probe.trackIdentity(),
                    PurchasedPurchaseScope.Single,
                ),
            )
        }

        val result = KugouLiteVipShortPathResolver(
            authRuntime = session.runtime,
            elapsedMs = { 1L },
            purchasedPlaybackEvidenceSource = purchased,
        ).resolve(LiteVipSourceRequest(providerNativeRequest()))

        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertEquals(0, purchasedLookups)
        assertEquals(
            listOf(
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            calls,
        )
    }

    @Test fun vipAndFreeListenShortPathSuccessNeverQueryPurchased() = runBlocking {
        var lookups = 0
        val purchased = PurchasedPlaybackEvidenceSource { _, _ ->
            lookups++
            error("Baseline short-path success must be terminal")
        }

        suspend fun run(freeListen: Boolean): LiteVipSourceResult {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> {
                        if (freeListen) error("FreeListen must not request entitlement")
                        AuthenticatedResponse(200, entitlement(true))
                    }
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                    else -> error("Unexpected baseline short-path dispatch")
                }
            }
            return KugouLiteVipShortPathResolver(
                session.runtime,
                { 1L },
                purchasedPlaybackEvidenceSource = purchased,
            ).resolve(
                LiteVipSourceRequest(
                    providerNativeRequest(),
                    allowProviderFreeListenAuthorization = freeListen,
                ),
            )
        }

        assertTrue(run(false) is LiteVipSourceResult.Success)
        assertTrue(run(true) is LiteVipSourceResult.Success)
        assertEquals(0, lookups)
    }

    @Test fun unknownMembershipStillReachesPerSongProviderAuthorization() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected provider-first short-path dispatch")
            }
        }

        val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest()))

        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertEquals(
            listOf(
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            calls,
        )
    }

    @Test fun membershipOrdinaryBusinessFailuresAreAdvisoryAndReachExactSongSource() = runBlocking {
        val membershipFailures = listOf(
            """{"status":0,"error_code":500,"message":"temporary membership failure"}""",
            """{"status":1,"error_code":500,"data":{"userid":42}}""",
        )

        membershipFailures.forEach { membershipBody ->
            val calls = mutableListOf<AuthenticatedRequestPurpose>()
            val session = SessionFixture { request ->
                calls += request.purpose
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, membershipBody)
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                    else -> error("Unexpected provider-first membership failure dispatch")
                }
            }

            val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest()))

            assertTrue("$membershipBody -> $result", result is LiteVipSourceResult.Success)
            assertEquals(
                listOf(
                    LITE_VIP_ENTITLEMENT_PURPOSE,
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                    LITE_VIP_CHARGED_SOURCE_PURPOSE,
                ),
                calls,
            )
        }
    }

    @Test fun malformedMembershipSuccessStillFailsClosedBeforeSongAuthorization() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":{"unexpected":42},"vip_type":7}}""",
                )
                else -> error("Malformed membership success must stop before exact-song authorization")
            }
        }

        val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest()))

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            result,
        )
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE), calls)
    }

    @Test fun membershipReauthRemainsTerminalBeforeSongAuthorization() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(401, "reauth required")
                else -> error("Re-auth must stop before exact-song authorization")
            }
        }

        val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest()))

        assertTrue(
            "$result",
            result is LiteVipSourceResult.Failure && result.failure is LiteVipSourceFailure.ReAuthRequired,
        )
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE), calls)
    }

    @Test fun membershipAdvisoryFailureStillStopsWhenSessionBecomesStale() = runBlocking {
        val expectedContext = AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            SessionGeneration(17, KugouSessionNamespace.LITE),
            AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            AuthenticatedRequestExecutor {
                AuthenticatedResponse(200, """{"status":0,"error_code":500,"message":"temporary membership failure"}""")
            },
            KugouSessionNamespace.LITE,
        )
        var currentChecks = 0
        val runtime = object : LiteVipAuthRuntime {
            override fun availability() = ProductionMediaAuthAvailability.Available(expectedContext)
            override fun isCurrent(context: AuthenticatedRequestContext): Boolean {
                currentChecks++
                return context == expectedContext && currentChecks <= 3
            }
        }

        val result = KugouLiteVipShortPathResolver(runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest()))

        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession), result)
    }

    @Test fun malformedVipTimeMetadataDoesNotPreblockSongAuthorization() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE ->
                    AuthenticatedResponse(200, entitlement(true, beginTime = "not-a-provider-time"))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected provider-first short-path dispatch")
            }
        }

        val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest()))

        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertTrue(calls.contains(LITE_VIP_SHORT_USER_VERIFY_PURPOSE))
        assertTrue(calls.contains(LITE_VIP_SHORT_SONG_AUTH_PURPOSE))
        assertTrue(calls.contains(LITE_VIP_CHARGED_SOURCE_PURPOSE))
    }

    @Test fun purchasedEvidenceFailuresDoNotPreblockProviderSongAuthorization() = runBlocking {
        val cases = listOf<suspend (AuthenticatedRequestContext, PurchasedPlaybackProbe) -> PurchasedPlaybackEvidenceResult>(
            { context, probe ->
                PurchasedPlaybackEvidenceResult.Current(
                    PurchasedContentEvidence(
                        context.accountIdentity,
                        SessionGeneration(context.sessionGeneration.value, KugouSessionNamespace.STANDARD),
                        KugouSessionNamespace.STANDARD,
                        probe.trackIdentity(),
                        PurchasedPurchaseScope.Single,
                    ),
                )
            },
            { context, probe ->
                PurchasedPlaybackEvidenceResult.Current(
                    PurchasedContentEvidence(
                        AccountIdentity(AccountProvider.KUGOU, "99"),
                        context.sessionGeneration,
                        context.sessionNamespace,
                        probe.trackIdentity(),
                        PurchasedPurchaseScope.Single,
                    ),
                )
            },
            { context, probe ->
                PurchasedPlaybackEvidenceResult.Current(
                    PurchasedContentEvidence(
                        context.accountIdentity,
                        SessionGeneration(context.sessionGeneration.value + 1, KugouSessionNamespace.LITE),
                        KugouSessionNamespace.LITE,
                        probe.trackIdentity(),
                        PurchasedPurchaseScope.Single,
                    ),
                )
            },
            { _, _ -> PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.Transport) },
            { _, _ -> PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.RateLimited) },
            { _, _ -> PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.ProviderFailure(503, "HTTP 503")) },
        )

        cases.forEach { lookup ->
            var purchasedLookups = 0
            val calls = mutableListOf<AuthenticatedRequestPurpose>()
            val session = SessionFixture { request ->
                calls += request.purpose
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                    else -> error("Unexpected provider-first dispatch")
                }
            }
            val result = KugouLiteVipShortPathResolver(
                session.runtime,
                { 1L },
                purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { context, probe ->
                    purchasedLookups++
                    lookup(context, probe)
                },
            ).resolve(LiteVipSourceRequest(providerNativeRequest()))
            assertTrue("$result", result is LiteVipSourceResult.Success)
            assertEquals(0, purchasedLookups)
            assertEquals(
                listOf(
                    LITE_VIP_ENTITLEMENT_PURPOSE,
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                    LITE_VIP_CHARGED_SOURCE_PURPOSE,
                ),
                calls,
            )
        }
    }

    @Test fun providerFirstShortPathRemainsSessionBoundAndRejectsPartialSource() = runBlocking {
        lateinit var staleSession: SessionFixture
        staleSession = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE -> {
                    staleSession.current = false
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                }
                else -> error("Stale session must stop before later song authorization")
            }
        }
        val stale = KugouLiteVipShortPathResolver(
            staleSession.runtime,
            { 1L },
        ).resolve(LiteVipSourceRequest(providerNativeRequest()))
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession), stale)

        for (partial in listOf(
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$STD","std_hash":"$STD","hash_offset":{"start":1}}""",
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$STD","std_hash":"$STD","fail_process":["buy"]}""",
        )) {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, partial)
                    else -> error("Unexpected Purchased partial-source dispatch")
                }
            }
            val result = KugouLiteVipShortPathResolver(
                session.runtime,
                { 1L },
                purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { context, probe ->
                    PurchasedPlaybackEvidenceResult.Current(
                        PurchasedContentEvidence(
                            context.accountIdentity,
                            context.sessionGeneration,
                            context.sessionNamespace,
                            probe.trackIdentity(),
                            PurchasedPurchaseScope.Single,
                        ),
                    )
                },
            ).resolve(LiteVipSourceRequest(providerNativeRequest()))
            assertTrue("Partial Purchased source must never become success: $result", result is LiteVipSourceResult.Failure)
        }
    }

    @Test fun shortCanonicalHydrationExplicitAlbumConflictFailsBeforeAuthorization() = runBlocking {
        var lookups = 0
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                LITE_VIP_SHORT_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"album_id":999}}]}""",
                )
                else -> error("Conflicting short-path canonical identity must stop before authorization")
            }
        }
        val base = canonicalStandardRequest()
        val result = KugouLiteVipShortPathResolver(
            session.runtime,
            { 1L },
            purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                error("Conflict must fail before Purchased lookup")
            },
        ).resolve(LiteVipSourceRequest(base))
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
            result,
        )
        assertEquals(0, lookups)
    }

    @Test fun activeVipSongGrantProducesStandardSourceWithoutPrivilegeV2() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequest>()
        var elapsed = 10L
        val session = SessionFixture { request ->
            calls += request
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> {
                    assertEquals("222", request.query["album_audio_id"])
                    assertEquals(STD, request.query["hash"])
                    assertEquals("user-auth", request.query["authorization"])
                    AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"userid":42,"album_audio_id":222,"hash":"$STD","auth":"song-auth","open_time":1787673734,"module_id":51}}""",
                    )
                }
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals(STD, request.query["hash"])
                    assertEquals("128", request.query["quality"])
                    assertFalse(request.query.containsKey("need_ogg"))
                    assertEquals("auth", request.query["grant_kind"])
                    assertEquals("song-auth", request.query["grant_auth"])
                    assertEquals("51", request.query["grant_module_id"])
                    assertEquals("1787673734", request.query["grant_open_time"])
                    AuthenticatedResponse(200, source())
                }
                else -> error("Unexpected purpose")
            }
        }
        val result = KugouLiteVipShortPathResolver(session.runtime, { elapsed })
            .resolve(LiteVipSourceRequest(providerNativeRequest())) as LiteVipSourceResult.Success

        assertEquals(AudioQuality.Standard, result.source.resolvedQuality)
        assertEquals(STD, result.source.effectiveRenditionHash)
        assertEquals(STD, result.source.playable.favoriteWriteMetadata?.providerHash)
        assertEquals(210_000L, result.source.playable.favoriteWriteMetadata?.timelenMs)
        assertEquals(123456L, result.source.playable.favoriteWriteMetadata?.sizeBytes)
        assertEquals(128000, result.source.playable.favoriteWriteMetadata?.providerBitrate)
        assertFalse(calls.any { it.purpose == LITE_VIP_PRIVILEGE_PURPOSE })
        assertEquals(
            listOf(
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            calls.map { it.purpose },
        )
        val guard = requireNotNull(result.source.playable.guard)
        assertTrue(guard.isCurrent())
        elapsed += KugouLiteVipShortPathResolver.SOURCE_LEASE_MS
        assertFalse(guard.isCurrent())
    }

    @Test fun returnedEffectiveStandardResourceOwnsFavoriteWriteMetadata() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(OTHER))
                else -> error("Unexpected purpose")
            }
        }

        val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest())) as LiteVipSourceResult.Success

        assertEquals(OTHER, result.source.effectiveRenditionHash)
        assertEquals(OTHER, result.source.playable.favoriteWriteMetadata?.providerHash)
        assertNotEquals(STD, result.source.playable.favoriteWriteMetadata?.providerHash)
    }

    @Test fun activePlaybackPromotionSurvivesAdmissionLeaseButNotSessionRevocation() = runBlocking {
        var elapsed = 0L
        lateinit var session: SessionFixture
        session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipShortPathResolver(session.runtime, { elapsed })
            .resolve(LiteVipSourceRequest(providerNativeRequest())) as LiteVipSourceResult.Success
        val guard = requireNotNull(result.source.playable.guard)

        elapsed = KugouLiteVipShortPathResolver.SOURCE_LEASE_MS - 1
        assertTrue(guard.isCurrent())
        assertTrue(guard.activateForPlayback())
        elapsed = KugouLiteVipShortPathResolver.SOURCE_LEASE_MS
        assertTrue(guard.isCurrent())
        elapsed += KugouLiteVipShortPathResolver.SOURCE_LEASE_MS
        assertTrue(guard.isCurrent())

        session.current = false
        assertFalse(guard.isCurrent())
        session.current = true
        assertFalse(guard.isCurrent())
    }

    @Test fun nonVipEntitlementCanUseProviderAuthorized128Route() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false, vipType = 0))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected provider-first non-VIP dispatch")
            }
        }
        assertTrue(
            KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest())) is LiteVipSourceResult.Success,
        )
        assertEquals(
            listOf(
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            calls,
        )
    }

    @Test fun providerRequestedFreeListenUsesPerSongAuthorizationWithoutVipPromotion() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"userid":42,"album_audio_id":222,"hash":"$STD","auth":"song-auth","open_time":1787673734,"module_id":51}}""",
                    )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                LITE_VIP_ENTITLEMENT_PURPOSE -> error("FreeListen must not require VIP entitlement")
                else -> error("Unexpected FreeListen purpose")
            }
        }
        val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
            .resolve(
                LiteVipSourceRequest(
                    providerNativeRequest(),
                    allowProviderFreeListenAuthorization = true,
                ),
            )
        assertTrue(result is LiteVipSourceResult.Success)
        assertEquals(
            listOf(
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            calls,
        )
    }

    @Test fun providerReportedConceptVipDoesNotRequireLocalExpiryInterpretationForSongAuthAdmission() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(
                    200,
                    entitlement(active = true, vipType = 0, endTime = ""),
                )
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected")
            }
        }

        assertTrue(
            KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest())) is LiteVipSourceResult.Success,
        )
        assertTrue(calls.contains(LITE_VIP_SHORT_SONG_AUTH_PURPOSE))
    }

    @Test fun providerCurrentVipAllowsIndependentlyScopedValidTimesInShortPath() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(
                    200,
                    entitlement(
                        active = true,
                        vipType = 7,
                        beginTime = "2035-01-01",
                        endTime = "2030-01-01",
                    ),
                )
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected")
            }
        }

        assertTrue(
            KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest())) is LiteVipSourceResult.Success,
        )
        assertTrue(calls.contains(LITE_VIP_SHORT_SONG_AUTH_PURPOSE))
    }

    @Test fun canonicalSongHydratesAlbumAudioIdThroughOfficialShortIdentityRoute() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequest>()
        val session = SessionFixture { request ->
            calls += request
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_SHORT_IDENTITY_PURPOSE -> {
                    val body = com.google.gson.JsonParser.parseString(requireNotNull(request.body)).asJsonObject
                    val row = body.getAsJsonArray("data").single().asJsonObject
                    assertEquals("base", body["fields"].asString)
                    assertTrue(row["entity_id"].asJsonPrimitive.isNumber)
                    assertEquals("9001", row["entity_id"].asString)
                    assertEquals(setOf("entity_id"), row.keySet())
                    AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"album_id":444}}]}""",
                    )
                }
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> {
                    assertEquals("222", request.query["album_audio_id"])
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                }
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected")
            }
        }

        assertTrue(
            KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalStandardRequest())) is LiteVipSourceResult.Success,
        )
        assertTrue(calls.any { it.purpose == LITE_VIP_SHORT_IDENTITY_PURPOSE })
        assertFalse(calls.any { it.purpose == LITE_VIP_IDENTITY_PURPOSE })
    }

    @Test fun crossAccountAndWrongSongAuthorizationAreRejectedBeforeSource() {
        fun run(userVerifyBody: String, songAuthBody: String): LiteVipSourceResult = runBlocking {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE -> AuthenticatedResponse(200, userVerifyBody)
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> AuthenticatedResponse(200, songAuthBody)
                    else -> error("Rejected authorization must not reach charged source")
                }
            }
            KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest()))
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            run(
                """{"status":1,"error_code":0,"data":{"userid":999,"auth":"user-auth"}}""",
                """{"status":1,"error_code":0,"data":{"auth":"unused","open_time":1}}""",
            ),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            run(
                """{"status":1,"error_code":0,"data":{"userid":42,"auth":"user-auth"}}""",
                """{"status":1,"error_code":0,"data":{"userid":42,"album_audio_id":333,"hash":"$STD","auth":"song-auth","open_time":1787673734,"module_id":51}}""",
            ),
        )
    }

    @Test fun malformedOrAmbiguousAuthorizationFieldsAreRejectedBeforeChargedSource() {
        fun run(
            userVerifyBody: String,
            songAuthBody: String,
            entitlementBody: String = entitlement(true),
        ): Pair<LiteVipSourceResult, List<AuthenticatedRequestPurpose>> = runBlocking {
            val calls = mutableListOf<AuthenticatedRequestPurpose>()
            val session = SessionFixture { request ->
                calls += request.purpose
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlementBody)
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE -> AuthenticatedResponse(200, userVerifyBody)
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> AuthenticatedResponse(200, songAuthBody)
                    else -> error("Malformed authorization must not reach charged source")
                }
            }
            KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest())) to calls
        }

        val conflictingCodes = run(
            """{"status":1,"error_code":0,"errcode":20020,"data":{"auth":"user-auth"}}""",
            """{"status":1,"error_code":0,"data":{"auth":"unused","open_time":1}}""",
        )
        assertTrue(conflictingCodes.first is LiteVipSourceResult.Failure)
        assertFalse(conflictingCodes.second.contains(LITE_VIP_CHARGED_SOURCE_PURPOSE))

        val conflictingEntitlementCodes = run(
            """{"status":1,"error_code":0,"data":{"auth":"unused"}}""",
            """{"status":1,"error_code":0,"data":{"auth":"unused","open_time":1}}""",
            entitlement(true).replace("\"error_code\":0", "\"error_code\":0,\"errcode\":20020"),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            conflictingEntitlementCodes.first,
        )
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE), conflictingEntitlementCodes.second)

        val malformedSong = run(
            """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""",
            """{"status":1,"error_code":{},"data":{"userid":{"unexpected":999},"album_audio_id":[],"hash":{},"auth":"song-auth","open_time":1}}""",
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            malformedSong.first,
        )
        assertFalse(malformedSong.second.contains(LITE_VIP_CHARGED_SOURCE_PURPOSE))

        val duplicateIdentity = run(
            """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""",
            """{"status":1,"error_code":0,"data":{"userid":999,"userid":42,"auth":"song-auth","open_time":1}}""",
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            duplicateIdentity.first,
        )
        assertFalse(duplicateIdentity.second.contains(LITE_VIP_CHARGED_SOURCE_PURPOSE))
    }

    @Test fun partialOrIdentityMismatchedSourceCannotPublish() {
        fun resolve(sourceBody: String): LiteVipSourceResult = runBlocking {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, sourceBody)
                    else -> error("Unexpected")
                }
            }
            KugouLiteVipShortPathResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest()))
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable),
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$STD","std_hash":"$STD","extName":"mp3","fail_process":["preview"]}"""),
        )
        val redirected = resolve(
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$OTHER","std_hash":"$STD","extName":"mp3"}""",
        ) as LiteVipSourceResult.Success
        assertEquals(OTHER, redirected.source.effectiveRenditionHash)
        val redirectedWithDifferentStdHash = resolve(
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$OTHER","std_hash":"$OTHER","extName":"mp3"}""",
        ) as LiteVipSourceResult.Success
        assertEquals(OTHER, redirectedWithDifferentStdHash.source.effectiveRenditionHash)
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.MediaUriRejected),
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["https://evil.example/a.mp3"],"hash":"$STD","std_hash":"$STD","extName":"mp3"}"""),
        )

        val mismatchedMetadata = resolve("""{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$STD","std_hash":"$STD","extName":"flac"}""")
        assertTrue("$mismatchedMetadata", mismatchedMetadata is LiteVipSourceResult.Success)
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable),
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash_offset":{"start_byte":1,"end_byte":99}}"""),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":{}}"""),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse),
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash_offset":"preview"}"""),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(20020, null)),
            resolve("""{"status":1,"errcode":20020,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"]}"""),
        )
        assertTrue(
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["http://fsandroid.kugou.com/a.mp3"]}""")
                is LiteVipSourceResult.Success,
        )
        assertTrue(
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["http://fs.youthandroid2.kugou.com/a.mp3"]}""")
                is LiteVipSourceResult.Success,
        )
        assertTrue(
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["http://fs.youthandroid.kugou.com/a.mp3"]}""")
                is LiteVipSourceResult.Success,
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.MediaUriRejected),
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["http://login-user.kugou.com/a.mp3"]}"""),
        )
        assertTrue(
            resolve("""{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"]}""") is LiteVipSourceResult.Success,
        )
    }

    @Test fun currentSessionLossRetiresPublishedSource() = runBlocking {
        lateinit var session: SessionFixture
        session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"song-auth","open_time":1787673734}}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source())
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipShortPathResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest())) as LiteVipSourceResult.Success
        val guard = requireNotNull(result.source.playable.guard)
        assertTrue(guard.isCurrent())
        session.current = false
        assertFalse(guard.isCurrent())
    }

    private class SessionFixture(
        execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse,
    ) {
        var current = true
        private val context = AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            SessionGeneration(17, KugouSessionNamespace.LITE),
            AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            AuthenticatedRequestExecutor { execute(it) },
            KugouSessionNamespace.LITE,
        )
        val runtime = object : LiteVipAuthRuntime {
            override fun availability() = ProductionMediaAuthAvailability.Available(context)
            override fun isCurrent(context: AuthenticatedRequestContext) =
                current && context == this@SessionFixture.context
        }
    }

    private fun canonicalStandardRequest() = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.CanonicalCatalog(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001"),
            null,
            "444",
        ),
        fileHash = STD,
        playbackAccess = PlaybackAccess.VipRequired,
        requestedQuality = AudioQuality.Standard,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001"),
        ),
    )

    private fun providerNativeRequest() = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.KugouProviderNative("222", "444"),
        fileHash = STD,
        playbackAccess = PlaybackAccess.VipRequired,
        requestedQuality = AudioQuality.Standard,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.LITE),
            KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "222"),
        ),
    )

    private fun entitlement(
        active: Boolean,
        vipType: Int = 7,
        beginTime: String = "2026-01-01",
        endTime: String = "2030-01-01",
    ): String {
        val flag = if (active) "1" else "0"
        // qvip is in Concept 5.2.9 GetYoungVipInfoProtocol's official union-VIP product set.
        return """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":$vipType,"busi_vip":[{"busi_type":"concept","product_type":"qvip","is_vip":$flag,"is_paid_vip":$flag,"userid":42,"vip_begin_time":"$beginTime","vip_end_time":"$endTime"}]}}"""
    }

    private fun source(hash: String = STD) =
        """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$hash","std_hash":"$STD","extName":"mp3","timeLength":210,"bitRate":128000,"fileSize":123456}"""

    private companion object {
        const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val OTHER = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
