package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.*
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

class KugouLiteVipSourceResolverTest {
    @Test fun nonVipExactHqUsesProviderAuthorizationWithoutPurchasedPreblock() = runBlocking {
        var purchasedLookups = 0
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0,"busi_vip":[{"busi_type":"concept","product_type":"qvip","is_vip":0,"is_paid_vip":0,"userid":42,"vip_begin_time":"2026-01-01","vip_end_time":"2030-01-01"}]}}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals("0", request.query["vip_type"])
                    assertEquals(HQ, request.query["hash"])
                    assertEquals("320", request.query["quality"])
                    AuthenticatedResponse(200, source(HQ, "mp3"))
                }
                else -> error("Unexpected Purchased HQ dispatch")
            }
        }
        val purchased = PurchasedPlaybackEvidenceSource { context, probe ->
            purchasedLookups++
            assertEquals(KugouSessionNamespace.LITE, context.sessionNamespace)
            assertEquals(AudioQuality.HighQuality, probe.renditionQuality)
            assertEquals(HQ, probe.renditionHash)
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

        val result = KugouLiteVipSourceResolver(
            authRuntime = session.runtime,
            elapsedMs = { 1L },
            purchasedPlaybackEvidenceSource = purchased,
        ).resolve(
            LiteVipSourceRequest(
                providerNativeRequest(AudioQuality.HighQuality),
                LiteVipQualityIntent.EXACT_MANUAL,
            ),
        )

        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertEquals(AudioQuality.HighQuality, (result as LiteVipSourceResult.Success).source.resolvedQuality)
        assertEquals(0, purchasedLookups)
    }

    @Test fun baselineVipAndLowerFreeSuccessDoNotQueryPurchased() = runBlocking {
        var lookups = 0
        val purchased = PurchasedPlaybackEvidenceSource { _, _ ->
            lookups++
            error("Baseline success must be terminal")
        }

        val vipSession = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HQ, "mp3"))
                else -> error("Unexpected VIP dispatch")
            }
        }
        assertTrue(
            KugouLiteVipSourceResolver(
                vipSession.runtime,
                { 1L },
                purchasedPlaybackEvidenceSource = purchased,
            ).resolve(
                LiteVipSourceRequest(
                    providerNativeRequest(AudioQuality.HighQuality),
                    LiteVipQualityIntent.EXACT_MANUAL,
                ),
            ) is LiteVipSourceResult.Success,
        )

        val freeFallbackSession = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithFreeSq())
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> when (request.query["hash"]) {
                    HI -> AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                    SQ -> AuthenticatedResponse(200, source(SQ, "flac"))
                    else -> error("Unexpected fallback hash")
                }
                else -> error("Unexpected free fallback dispatch")
            }
        }
        val fallback = KugouLiteVipSourceResolver(
            freeFallbackSession.runtime,
            { 1L },
            purchasedPlaybackEvidenceSource = purchased,
        ).resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
        assertTrue("$fallback", fallback is LiteVipSourceResult.Success)
        assertEquals(AudioQuality.SuperQuality, (fallback as LiteVipSourceResult.Success).source.resolvedQuality)
        assertEquals(0, lookups)
    }

    @Test fun purchasedEvidenceFailuresDoNotPreblockHighTierProviderAuthorization() = runBlocking {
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
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HQ, "mp3"))
                    else -> error("Unexpected provider-first high-tier dispatch")
                }
            }
            val result = KugouLiteVipSourceResolver(
                session.runtime,
                { 1L },
                purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { context, probe ->
                    purchasedLookups++
                    lookup(context, probe)
                },
            ).resolve(
                LiteVipSourceRequest(
                    providerNativeRequest(AudioQuality.HighQuality),
                    LiteVipQualityIntent.EXACT_MANUAL,
                ),
            )
            assertTrue("$result", result is LiteVipSourceResult.Success)
            assertEquals(0, purchasedLookups)
        }
    }

    @Test fun providerFirstHqOggAlternateUsesAuthorizedSourceHashWithoutPurchasedPreblock() = runBlocking {
        var observedProbeHash: String? = null
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"trans_param":{"ogg_320_hash":"$HQ"},"relate_goods":[{"quality":"320","level":4,"hash":"$OTHER","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222,"tracker_info":{"auth":"hq-auth","module_id":4,"open_time":"170"}}]}]}""",
                )
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals("0", request.query["vip_type"])
                    assertEquals(HQ, request.query["hash"])
                    assertEquals("320", request.query["quality"])
                    AuthenticatedResponse(200, source(HQ, "ogg"))
                }
                else -> error("Unexpected OGG Purchased dispatch")
            }
        }
        val result = KugouLiteVipSourceResolver(
            session.runtime,
            { 1L },
            purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { context, probe ->
                observedProbeHash = probe.renditionHash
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
        ).resolve(
            LiteVipSourceRequest(
                providerNativeRequest(AudioQuality.HighQuality),
                LiteVipQualityIntent.EXACT_MANUAL,
            ),
        ) as LiteVipSourceResult.Success

        assertNull(observedProbeHash)
        assertEquals(HQ, result.source.effectiveRenditionHash)
        assertEquals(AudioQuality.HighQuality, result.source.resolvedQuality)
    }

    @Test fun providerFirstSourceRemainsSessionBoundAndPartialSourceFailsClosed() = runBlocking {
        lateinit var staleSession: SessionFixture
        staleSession = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    staleSession.current = false
                    AuthenticatedResponse(200, source(HQ, "mp3"))
                }
                else -> error("Stale source response must stop publication")
            }
        }
        val stale = KugouLiteVipSourceResolver(
            staleSession.runtime,
            { 1L },
        ).resolve(
            LiteVipSourceRequest(
                providerNativeRequest(AudioQuality.HighQuality),
                LiteVipQualityIntent.EXACT_MANUAL,
            ),
        )
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession), stale)

        for (partial in listOf(
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$HQ","std_hash":"$STD","hash_offset":{"start":1}}""",
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$HQ","std_hash":"$STD","fail_process":["buy"]}""",
        )) {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, partial)
                    else -> error("Unexpected partial Purchased dispatch")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(
                    providerNativeRequest(AudioQuality.HighQuality),
                    LiteVipQualityIntent.EXACT_MANUAL,
                ),
            )
            assertEquals(
                LiteVipSourceResult.Failure(LiteVipSourceFailure.MissingContentAuthorization),
                result,
            )
        }
    }

    @Test fun canonicalHydrationExplicitAlbumConflictFailsBeforeSource() = runBlocking {
        var lookups = 0
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, "auth"))
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"album_id":999},"audio_info":{"hash":"$STD","hash_high":"$HI"}}]}""",
                )
                else -> error("Conflicting canonical AlbumAudioID must stop before source")
            }
        }
        val base = canonicalRequest()
        val result = KugouLiteVipSourceResolver(
            session.runtime,
            { 1L },
            purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                error("Conflict must fail before Purchased lookup")
            },
        ).resolve(
            LiteVipSourceRequest(
                base,
                LiteVipQualityIntent.EXACT_MANUAL,
            ),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
            result,
        )
        assertEquals(0, lookups)
    }

    @Test fun chargedHttpHqProductionPathAdmitsOnlyApprovedMediaHost() = runBlocking {
        suspend fun resolve(url: String): LiteVipSourceResult {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        assertEquals(HQ, request.query["hash"])
                        AuthenticatedResponse(200,
                            """{"status":1,"errcode":0,"error_code":0,"url":["$url"],"hash":"$HQ","std_hash":"$STD","extName":"mp3"}""",
                        )
                    }
                    else -> error("Unexpected request in HQ charged production path")
                }
            }
            return KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(AudioQuality.HighQuality), LiteVipQualityIntent.EXACT_MANUAL),
            )
        }

        val good = resolve("http://fsandroid.kugou.com/a.mp3?token=opaque")
        assertTrue("$good", good is LiteVipSourceResult.Success)
        val successful = good as LiteVipSourceResult.Success
        assertEquals(AudioQuality.HighQuality, successful.source.resolvedQuality)
        assertEquals(HQ, successful.source.effectiveRenditionHash)
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.MediaUriRejected),
            resolve("ftp://fsandroid.kugou.com/a.mp3"),
        )
        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.MediaUriRejected),
            resolve("http://login-user.kugou.com/a.mp3"),
        )
    }

    @Test fun freeHqAndSqDoNotNeedVipEntitlement() = runBlocking {
        val cases = listOf(
            Triple(AudioQuality.HighQuality, "320", HQ),
            Triple(AudioQuality.SuperQuality, "flac", SQ),
        )
        for ((quality, wireQuality, hash) in cases) {
            val calls = mutableListOf<AuthenticatedRequestPurpose>()
            val body = """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"$wireQuality","hash":"$hash","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}]}"""
            val session = SessionFixture { wire ->
                calls += wire.purpose
                when (wire.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, body)
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                        200, source(hash, if (quality == AudioQuality.HighQuality) "mp3" else "flac"),
                    )
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(599, "Network")
                    else -> error("Unexpected dispatch")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(quality)),
            )
            assertTrue("$quality: $result", result is LiteVipSourceResult.Success)
            assertEquals(listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE), calls)
        }
    }
    @Test fun auditProviderFreeHiResMustNotBeBlockedByEntitlementTransportFailure() = runBlocking {
        val purposes = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { wire ->
            purposes += wire.purpose
            when (wire.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(599, "Network")
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, false, null))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HI, "flac"))
                else -> error("Unexpected request")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
        assertTrue(result is LiteVipSourceResult.Success)
        assertEquals(listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE), purposes)
    }

    @Test fun vipRequiredProviderAttemptSurvivesEntitlementTransportFailure() = runBlocking {
        val purposes = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { wire ->
            purposes += wire.purpose
            when (wire.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, "auth"))
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(599, "Network")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HI, "flac"))
                else -> error("Unexpected provider-first dispatch")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertEquals(
            listOf(
                LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            purposes,
        )
    }

    @Test fun privilegeNetworkNeverAssumesFreeOrVip() = runBlocking {
        val purposes = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { wire ->
            purposes += wire.purpose
            AuthenticatedResponse(599, "Network")
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.Network), result)
        assertEquals(listOf(LITE_VIP_PRIVILEGE_PURPOSE), purposes)
    }
    @Test fun denialWithPresentUnsafeUriOrMalformedExtNeverAdvancesTier() = runBlocking {
        val unsafeUrls = listOf(
            "https://evil.example/a.flac",
            "http://evil.example/a.flac",
            "ftp://fsandroid.kugou.com/a.flac",
            "https://fsandroid.kugou.com:8080/a.flac",
            "https://fsandroid.kugou.com/a.flac#fragment",
            "https://user@fsandroid.kugou.com/a.flac",
            "https://fsandroid.kugou.com/%2e%2e/a.flac",
            "not-a-url",
        )
        val malformedExts = listOf("{}", "[]", "123")
        val denialBodies = unsafeUrls.map { url ->
            """{"status":3,"errcode":0,"url":["$url"]}"""
        } + malformedExts.map { ext ->
            """{"status":3,"errcode":0,"extName":$ext}"""
        }
        for ((index, denial) in denialBodies.withIndex()) {
            val charged = mutableListOf<String>()
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        val hash = requireNotNull(request.query["hash"])
                        charged += hash
                        if (hash == HI) AuthenticatedResponse(200, denial)
                        else AuthenticatedResponse(200, source(hash, "flac"))
                    }
                    else -> error("Unexpected provider dispatch")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
            )
            assertTrue("case $index must reject, got $result", result is LiteVipSourceResult.Failure)
            assertEquals("case $index must not query lower tiers", listOf(HI), charged)
        }
    }

    @Test fun chargedUrlPresentMalformedCollectionsAreRejectedButAbsentAndEmptyRemainValid() {
        val parser = LiteChargedSourceParser()
        for (field in listOf("url", "backupUrl", "backup_url")) {
            for (invalid in listOf("{}", "123", "null", "[[]]", "[123]")) {
                val response = """{"status":3,"$field":$invalid}"""
                assertEquals("$field=$invalid", LiteChargedSourceParseResult.InvalidResponse, parser.parse(response))
            }
            assertTrue(parser.parse("""{"status":3,"$field":[]}""") is LiteChargedSourceParseResult.Success)
            assertTrue(parser.parse("""{"status":3,"$field":["https://example.org/a.mp3"]}""") is LiteChargedSourceParseResult.Success)
        }
        assertTrue(parser.parse("""{"status":3}""") is LiteChargedSourceParseResult.Success)
    }

    @Test fun chargedParserRejectionDiagnosticsClassifyWithoutChangingRejection() {
        val parser = LiteChargedSourceParser()
        val tooMany = (1..9).joinToString(",") { "\"https://fsandroid.kugou.com/$it.mp3\"" }
        val cases = listOf(
            "{" to LiteChargedSourceParseFailureReason.JSON_INVALID,
            "[]" to LiteChargedSourceParseFailureReason.ROOT_INVALID,
            """{"status":1,"status":2}""" to LiteChargedSourceParseFailureReason.PROTECTED_DUPLICATE_FIELD,
            """{"url":[]}""" to LiteChargedSourceParseFailureReason.STATUS_INVALID,
            """{"status":1,"url":{}}""" to LiteChargedSourceParseFailureReason.URL_FIELD_INVALID,
            """{"status":1,"backup_url":{}}""" to LiteChargedSourceParseFailureReason.BACKUP_URL_FIELD_INVALID,
            """{"status":1,"url":[$tooMany]}""" to LiteChargedSourceParseFailureReason.URL_CARDINALITY_INVALID,
            """{"status":1,"hash":{}}""" to LiteChargedSourceParseFailureReason.HASH_INVALID,
            """{"status":1,"std_hash":"bad"}""" to LiteChargedSourceParseFailureReason.STANDARD_HASH_INVALID,
            """{"status":1,"fail_process":{}}""" to LiteChargedSourceParseFailureReason.FAIL_PROCESS_INVALID,
            """{"status":1,"hash_offset":"preview"}""" to LiteChargedSourceParseFailureReason.HASH_OFFSET_INVALID,
            """{"status":1,"extName":{}}""" to LiteChargedSourceParseFailureReason.OTHER_PARSE_INVALID,
        )
        for ((body, expectedReason) in cases) {
            assertEquals(LiteChargedSourceParseResult.InvalidResponse, parser.parse(body))
            assertEquals(expectedReason, parser.failureReason(body))
        }
    }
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
            listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            calls.map { it.purpose },
        )
        val guard = requireNotNull(result.source.playable.guard)
        assertTrue(guard.isCurrent())
        elapsed += KugouLiteVipSourceResolver.SOURCE_LEASE_MS
        assertFalse(guard.isCurrent())
    }

    @Test fun activatedHighSourceOutlivesAdmissionDeadlineButRetirementIsPermanent() = runBlocking {
        var elapsed = 100L
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, "auth"))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HI, "flac"))
                else -> error("Unexpected")
            }
        }
        val resolver = KugouLiteVipSourceResolver(session.runtime, { elapsed })
        val active = (resolver.resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
            as LiteVipSourceResult.Success).source.playable.guard!!
        elapsed += 599_999L
        assertTrue(active.activateForPlayback())
        elapsed += 30L * 60_000L
        assertTrue(active.isCurrent())
        active.retire()
        assertFalse(active.isCurrent())
        assertFalse(active.activateForPlayback())

        val late = (resolver.resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
            as LiteVipSourceResult.Success).source.playable.guard!!
        elapsed += 600_001L
        assertFalse(late.activateForPlayback())
        assertFalse(late.isCurrent())
    }


    @Test fun syntheticAuthorizedHqSqAndHiResResolveWithExactEffectiveQuality() = runBlocking {
        data class Tier(val quality: AudioQuality, val wire: String, val level: Int, val hash: String, val ext: String)
        val tiers = listOf(
            Tier(AudioQuality.HighQuality, "320", 4, OTHER, "mp3"),
            Tier(AudioQuality.SuperQuality, "flac", 5, SQ, "flac"),
            Tier(AudioQuality.HiRes, "high", 6, HI, "flac"),
        )
        for (tier in tiers) {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"${tier.wire}","level":${tier.level},"hash":"${tier.hash}","album_audio_id":222,"status":0,"privilege":10,"fail_process":12,"pay_type":3}]}]}""",
                    )
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        assertEquals(tier.hash, request.query["hash"])
                        assertEquals(tier.wire, request.query["quality"])
                        AuthenticatedResponse(200, source(tier.hash, tier.ext))
                    }
                    else -> error("Unexpected provider dispatch")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(tier.quality), LiteVipQualityIntent.EXACT_MANUAL),
            ) as LiteVipSourceResult.Success
            assertEquals(tier.quality, result.source.effectiveQuality)
            assertEquals(tier.quality, result.source.resolvedQuality)
            assertEquals(tier.quality, result.source.playable.resolvedQuality)
            assertEquals(tier.hash, result.source.effectiveRenditionHash)
        }
    }

    @Test fun conceptHqUsesPrivilegeOgg320HashWithoutLosing320Authority() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true, "dvip"))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"trans_param":{"ogg_320_hash":"$HQ"},"relate_goods":[{"quality":"320","level":4,"hash":"$OTHER","status":0,"privilege":10,"fail_process":12,"pay_type":3}]}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals(HQ, request.query["hash"])
                    assertEquals("320", request.query["quality"])
                    AuthenticatedResponse(200, source(HQ, "ogg"))
                }
                else -> error("Unexpected provider dispatch")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(
                providerNativeRequest(AudioQuality.HighQuality),
                LiteVipQualityIntent.EXACT_MANUAL,
            ),
        ) as LiteVipSourceResult.Success
        assertEquals(AudioQuality.HighQuality, result.source.resolvedQuality)
        assertEquals(HQ, result.source.effectiveRenditionHash)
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

    @Test fun providerDeniedHiResFallsToFreeSqButExactManualStops() = runBlocking {
        fun session() = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithFreeSq())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    when (request.query["hash"]) {
                        HI -> AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                        SQ -> {
                            assertEquals("flac", request.query["quality"])
                            AuthenticatedResponse(200, source(SQ, "flac"))
                        }
                        else -> error("Unexpected provider-first candidate")
                    }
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
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable), exact)
    }

    @Test fun unresolvedRealWorldSqTupleStillReachesProviderInsteadOfDroppingToStandard() = runBlocking {
        val purposes = mutableListOf<AuthenticatedRequestPurpose>()
        val privilegeBody =
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":0,"privilege":10,"fail_process":4,"pay_type":2,"album_audio_id":222,"relate_goods":[{"quality":"flac","level":5,"hash":"$SQ","status":0,"privilege":10,"fail_process":4,"pay_type":2,"album_audio_id":222}]}]}"""
        val session = SessionFixture { request ->
            purposes += request.purpose
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeBody)
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(599, "Network")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals(SQ, request.query["hash"])
                    assertEquals("flac", request.query["quality"])
                    assertEquals("0", request.query["vip_type"])
                    AuthenticatedResponse(200, source(SQ, "flac"))
                }
                else -> error("Unexpected unresolved provider-first dispatch")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
        )

        val success = result as LiteVipSourceResult.Success
        assertEquals(AudioQuality.SuperQuality, success.source.effectiveQuality)
        assertEquals(AudioQuality.SuperQuality, success.source.resolvedQuality)
        assertEquals(
            listOf(
                LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            purposes,
        )
    }

    @Test fun unresolvedSqForbiddenWithoutGrantHydratesSongAuthorizationAndRetriesExactSqOnce() = runBlocking {
        val purposes = mutableListOf<AuthenticatedRequestPurpose>()
        val charged = mutableListOf<Pair<String?, String?>>()
        val privilegeBody =
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":0,"privilege":10,"fail_process":4,"pay_type":2,"album_audio_id":222,"relate_goods":[{"quality":"flac","level":5,"hash":"$SQ","status":0,"privilege":10,"fail_process":4,"pay_type":2,"album_audio_id":222}]}]}"""
        val session = SessionFixture { request ->
            purposes += request.purpose
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeBody)
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"auth":"user-auth"}}""")
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> {
                    assertEquals("222", request.query["album_audio_id"])
                    assertEquals(SQ, request.query["hash"])
                    AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"userid":42,"album_audio_id":222,"hash":"$SQ","auth":"song-auth","open_time":1787673734,"module_id":51}}""",
                    )
                }
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += request.query["hash"] to request.query["grant_auth"]
                    assertEquals(SQ, request.query["hash"])
                    assertEquals("flac", request.query["quality"])
                    if (request.query["grant_auth"] == null) {
                        AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                    } else {
                        assertEquals("song-auth", request.query["grant_auth"])
                        assertEquals("51", request.query["grant_module_id"])
                        assertEquals("1787673734", request.query["grant_open_time"])
                        AuthenticatedResponse(200, source(SQ, "flac"))
                    }
                }
                else -> error("Unexpected exact-SQ grant hydration dispatch: ${request.purpose}")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
        )

        val success = result as LiteVipSourceResult.Success
        assertEquals(AudioQuality.SuperQuality, success.source.effectiveQuality)
        assertEquals(AudioQuality.SuperQuality, success.source.resolvedQuality)
        assertEquals(listOf(SQ to null, SQ to "song-auth"), charged)
        assertEquals(
            listOf(
                LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            purposes,
        )
    }

    @Test fun grantHydrationTransportFailureDoesNotBecomeANewHighTierPreblock() = runBlocking {
        val purposes = mutableListOf<AuthenticatedRequestPurpose>()
        val privilegeBody =
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":0,"privilege":10,"fail_process":4,"pay_type":2,"album_audio_id":222,"relate_goods":[{"quality":"flac","level":5,"hash":"$SQ","status":0,"privilege":10,"fail_process":4,"pay_type":2,"album_audio_id":222}]}]}"""
        val session = SessionFixture { request ->
            purposes += request.purpose
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeBody)
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_CHARGED_SOURCE_PURPOSE ->
                    AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE -> AuthenticatedResponse(599, "Network")
                else -> error("Transport-failed grant hydration must not dispatch ${request.purpose}")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
        )

        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable), result)
        assertEquals(
            listOf(
                LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
            ),
            purposes,
        )
    }

    @Test fun preferenceRetriesFreshSqAfterExplicitHiResSourceDenial() = runBlocking {
        val charged = mutableListOf<Pair<String?, String?>>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += request.query["hash"] to request.query["grant_auth"]
                    when (request.query["hash"]) {
                        HI -> {
                            assertEquals("high", request.query["quality"])
                            assertEquals("hi-auth", request.query["grant_auth"])
                            AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                        }
                        SQ -> {
                            assertEquals("flac", request.query["quality"])
                            assertEquals("sq-auth", request.query["grant_auth"])
                            AuthenticatedResponse(200, source(SQ, "flac"))
                        }
                        else -> error("Unexpected fallback tier")
                    }
                }
                else -> error("Unexpected provider dispatch")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
        ) as LiteVipSourceResult.Success

        assertEquals(AudioQuality.SuperQuality, result.source.effectiveQuality)
        assertEquals(AudioQuality.SuperQuality, result.source.resolvedQuality)
        assertEquals(SQ, result.source.playable.favoriteWriteMetadata?.providerHash)
        assertEquals(210_000L, result.source.playable.favoriteWriteMetadata?.timelenMs)
        assertEquals(123456L, result.source.playable.favoriteWriteMetadata?.sizeBytes)
        assertEquals(1000000, result.source.playable.favoriteWriteMetadata?.providerBitrate)
        assertEquals(listOf(HI to "hi-auth", SQ to "sq-auth"), charged)
    }

    @Test fun preferenceRetriesHiResThenSqThenHqButNeverVipStandard() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    val hash = requireNotNull(request.query["hash"])
                    charged += hash
                    when (hash) {
                        HI -> AuthenticatedResponse(200, """{"status":0,"errcode":0,"error_code":35002,"url":[]}""")
                        SQ -> AuthenticatedResponse(200, """{"status":2,"errcode":0,"error_code":0,"url":[]}""")
                        HQ -> AuthenticatedResponse(200, source(HQ, "mp3"))
                        STD -> error("High-tier resolver must leave final Standard to Free-first/Short-Path routing")
                        else -> error("Unexpected fallback tier")
                    }
                }
                else -> error("Unexpected provider dispatch")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
        ) as LiteVipSourceResult.Success

        assertEquals(AudioQuality.HighQuality, result.source.effectiveQuality)
        assertEquals(AudioQuality.HighQuality, result.source.resolvedQuality)
        assertEquals(HQ, result.source.playable.favoriteWriteMetadata?.providerHash)
        assertEquals(listOf(HI, SQ, HQ), charged)
    }

    @Test fun status2WithoutPlayableSourceIsNeedProcessNotForbiddenAndDoesNotRetrySameCandidate() = runBlocking {
        val charged = mutableListOf<String>()
        val lines = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    val hash = requireNotNull(request.query["hash"])
                    charged += hash
                    when (hash) {
                        HI -> AuthenticatedResponse(200, """{"status":0,"errcode":0,"error_code":35002,"url":[]}""")
                        SQ -> AuthenticatedResponse(
                            200,
                            """{"status":2,"errcode":0,"error_code":0,"url":[],"fail_process":[]}""",
                        )
                        HQ -> AuthenticatedResponse(200, source(HQ, "mp3"))
                        else -> error("Unexpected status=2 fallback candidate")
                    }
                }
                else -> error("Unexpected provider dispatch")
            }
        }

        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        val result = try {
            withContext(PlaybackDiagnosticAttempt(8202L)) {
                KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                    LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
                )
            }
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
        } as LiteVipSourceResult.Success

        assertEquals(AudioQuality.HighQuality, result.source.effectiveQuality)
        assertEquals(listOf(HI, SQ, HQ), charged)
        assertTrue(lines.any {
            it.contains(
                "candidate=SQ reason=NEED_PROCESS_STATUS_2_NO_SOURCE decision=CANDIDATE_CONTINUE",
            )
        })
        assertFalse(lines.any { it.contains("candidate=SQ reason=QUALITY_DENIAL_STATUS_2") })
    }

    @Test fun allHighTierDenialsReturnSourceUnavailableWithoutVipStandardAttempt() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    val hash = requireNotNull(request.query["hash"])
                    charged += hash
                    if (hash == STD) error("Standard must be resolved outside the high-tier resolver")
                    AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                }
                else -> error("Unexpected provider dispatch")
            }
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable),
            KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
            ),
        )
        assertEquals(listOf(HI, SQ, HQ), charged)
    }

    @Test fun preferenceLaddersStartAtSqOrHqWithoutTryingHigherOrVipStandard() = runBlocking {
        suspend fun resolve(
            requested: AudioQuality,
            successHash: String?,
        ): Pair<LiteVipSourceResult, List<String>> {
            val charged = mutableListOf<String>()
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        val hash = requireNotNull(request.query["hash"])
                        charged += hash
                        when {
                            hash == STD || hash == HI -> error("Requested-tier ladder crossed a forbidden boundary")
                            hash == successHash -> AuthenticatedResponse(
                                200,
                                source(hash, if (hash == HQ) "mp3" else "flac"),
                            )
                            else -> AuthenticatedResponse(
                                200,
                                """{"status":3,"errcode":0,"error_code":0,"url":[]}""",
                            )
                        }
                    }
                    else -> error("Unexpected provider dispatch")
                }
            }
            return KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(requested)),
            ) to charged
        }

        val sq = resolve(AudioQuality.SuperQuality, HQ)
        assertEquals(AudioQuality.HighQuality, (sq.first as LiteVipSourceResult.Success).source.effectiveQuality)
        assertEquals(listOf(SQ, HQ), sq.second)

        val hq = resolve(AudioQuality.HighQuality, null)
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable), hq.first)
        assertEquals(listOf(HQ), hq.second)
    }

    @Test fun exactManualAndHardFailuresNeverRetryLowerQuality() = runBlocking {
        suspend fun resolve(exact: Boolean, body: String): Pair<LiteVipSourceResult, List<String>> {
            val charged = mutableListOf<String>()
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        charged += requireNotNull(request.query["hash"])
                        AuthenticatedResponse(200, body)
                    }
                    else -> error("Unexpected provider dispatch")
                }
            }
            val intent = if (exact) LiteVipQualityIntent.EXACT_MANUAL else LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
            return KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes), intent),
            ) to charged
        }

        val exact = resolve(true, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable), exact.first)
        assertEquals(listOf(HI), exact.second)

        val malformed = resolve(false, """{"status":1,"errcode":0,"error_code":0,"url":[],"hash":"$OTHER","extName":"flac"}""")
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidProviderResponse), malformed.first)
        assertEquals(listOf(HI), malformed.second)

        val unknownProviderFailure = resolve(false, """{"status":1,"errcode":39901,"error_code":0,"url":[]}""")
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.ProviderFailure(39901)), unknownProviderFailure.first)
        assertEquals(listOf(HI), unknownProviderFailure.second)
    }

    @Test fun denialWithContradictoryPresentFieldsOrRestrictedGrantMustNotFallback() = runBlocking {
        val blocked = listOf(
            """{"status":3,"url":[],"hash":"$OTHER"}""",
            """{"status":3,"url":[],"fail_process":["purchase"]}""",
            """{"status":1,"url":["https://example.org/full.flac"],"hash":"$HI","extName":"flac","hash_offset":{"start":10}}""",
            """{"status":1,"url":["https://example.org/full.flac"],"hash":"$HI","extName":"flac","fail_process":["extra_auth"]}""",
        )
        for (body in blocked) {
            var chargedCalls = 0
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        chargedCalls++
                        assertEquals(HI, request.query["hash"])
                        AuthenticatedResponse(200, body)
                    }
                    else -> error("Unexpected")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
            assertTrue("$body returned $result", result is LiteVipSourceResult.Failure)
            assertEquals("No SQ/HQ fallback for $body", 1, chargedCalls)
        }
    }

    @Test fun sessionGenerationChangeAtDeniedTierStopsBeforeLowerRetry() = runBlocking {
        val charged = mutableListOf<String>()
        lateinit var session: SessionFixture
        session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += requireNotNull(request.query["hash"])
                    session.current = false
                    AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                }
                else -> error("Unexpected provider dispatch")
            }
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.StaleSession),
            KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
            ),
        )
        assertEquals(listOf(HI), charged)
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
        assertEquals(listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_ENTITLEMENT_PURPOSE), calls)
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
            listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_IDENTITY_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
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

    @Test fun canonicalHydrationEmitsExactClosedRejectWithoutPayload() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null, false))
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444}},{"base":{"album_audio_id":333,"album_id":444}}]}""",
                )
                else -> error("Charged source must not run after identity rejection")
            }
        }
        val lines = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            val result = withContext(PlaybackDiagnosticAttempt(8201L)) {
                KugouLiteVipSourceResolver(session.runtime, { 1L })
                    .resolve(LiteVipSourceRequest(canonicalRequest()))
            }
            assertEquals(
                LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
                result,
            )
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
        }

        assertTrue(lines.any { it.contains("event=IDENTITY_REJECT") && it.contains("reason=DATA_MULTIPLE_ROWS") })
        assertTrue(lines.any {
            it.contains("event=PRE_FINAL_INVALID") && it.contains("reason=IDENTITY_RESPONSE_STRUCTURE")
        })
        assertTrue(lines.any { it.contains("event=PRIVILEGE_TUPLE") && it.contains("backend=LITE") })
        assertFalse(lines.joinToString(" ").contains(STD, ignoreCase = true))
        assertFalse(lines.joinToString(" ").contains(HI, ignoreCase = true))
        assertFalse(lines.joinToString(" ").contains("album_audio_id=", ignoreCase = true))
    }

    @Test fun canonicalHighTierRebindReauthorizesFreshBaseAndPreservesExactTier() = runBlocking {
        data class Case(
            val quality: AudioQuality,
            val hash: String,
            val wireQuality: String,
            val level: Int,
            val ext: String,
        )
        val cases = listOf(
            Case(AudioQuality.HighQuality, HQ, "320", 4, "mp3"),
            Case(AudioQuality.SuperQuality, SQ, "flac", 5, "flac"),
            Case(AudioQuality.HiRes, HI, "high", 6, "flac"),
        )
        for (item in cases) {
            var privilegeCalls = 0
            var identityCalls = 0
            var chargedCalls = 0
            fun privilegeBody(base: String) =
                """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$base","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"${item.wireQuality}","level":${item.level},"hash":"${item.hash}","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}]}"""
            val session = SessionFixture { wire ->
                when (wire.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> {
                        privilegeCalls++
                        AuthenticatedResponse(200, privilegeBody(if (privilegeCalls == 1) STD else OTHER))
                    }
                    LITE_VIP_IDENTITY_PURPOSE -> {
                        identityCalls++
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$OTHER","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"$HI"}}]}""",
                        )
                    }
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        chargedCalls++
                        assertEquals(item.hash, wire.query["hash"])
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/rebound.${item.ext}"],"hash":"${item.hash}","std_hash":"$OTHER","extName":"${item.ext}"}""",
                        )
                    }
                    else -> error("Unexpected operation")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(
                    LiteVipSourceRequest(
                        canonicalRequest().copy(requestedQuality = item.quality),
                        LiteVipQualityIntent.EXACT_MANUAL,
                    ),
                )
            assertTrue("${item.quality}: $result", result is LiteVipSourceResult.Success)
            assertEquals(item.quality.toString(), 3, privilegeCalls)
            assertEquals(item.quality.toString(), 2, identityCalls)
            assertEquals(item.quality.toString(), 1, chargedCalls)
            val success = result as LiteVipSourceResult.Success
            assertEquals(item.hash, success.source.effectiveRenditionHash)
            assertEquals(item.quality, success.source.resolvedQuality)
        }
    }
    @Test fun canonicalHqRebindRejectsWhenFreshPrivilegeDoesNotBindCanonicalBase() = runBlocking {
        var chargedCalls = 0
        fun stalePrivilege() =
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"320","level":4,"hash":"$HQ","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}]}"""
        val session = SessionFixture { wire ->
            when (wire.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, stalePrivilege())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$OTHER","hash_320":"$HQ"}}]}""")
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    chargedCalls++
                    error("Conflicting fresh canonical base must fail before charged source")
                }
                else -> error("Unexpected operation")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(canonicalRequest().copy(requestedQuality = AudioQuality.HighQuality)))
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed), result)
        assertEquals(0, chargedCalls)
    }
    @Test fun standardHashConflictStillRejectsAfterEmittingClosedAaiAndHashRelations() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null))
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$OTHER","hash_high":"$HI"}}]}""",
                )
                else -> error("Charged source must not run after the unchanged Standard hash guard")
            }
        }
        val lines = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            val result = withContext(PlaybackDiagnosticAttempt(8202L)) {
                KugouLiteVipSourceResolver(session.runtime, { 1L })
                    .resolve(LiteVipSourceRequest(canonicalRequest()))
            }
            assertEquals(
                LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
                result,
            )
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
        }

        val relation = lines.single { it.startsWith("event=LITE_IDENTITY_HYDRATION_RELATION ") }
        assertTrue(relation.contains("attempt_id=8202"))
        assertTrue(relation.contains("playback_attempt_id=8202 requested_quality=HIRES"))
        assertTrue(relation.contains("identity_route=CANONICAL_KMR_HYDRATION"))
        assertTrue(relation.contains("base_hash_present=TRUE privilege_top_hash_vs_base=SAME"))
        assertTrue(relation.contains("selected_privilege_aai_present=TRUE privilege_top_aai_present=TRUE"))
        assertTrue(relation.contains("hydrated_kmr_aai_present=TRUE selected_privilege_aai_vs_kmr=SAME"))
        assertTrue(relation.contains("privilege_top_aai_vs_selected=SAME"))
        assertTrue(relation.contains("kmr_standard_hash_vs_base=DIFFERENT"))
        assertTrue(relation.contains("requested_album_vs_hydrated_album=SAME"))
        assertTrue(relation.contains("selected_rendition_hash_present=TRUE"))
        assertTrue(relation.contains("kmr_requested_quality_hash_present=TRUE"))
        assertTrue(relation.contains("kmr_requested_quality_hash_vs_selected_privilege_hash=SAME"))
        assertTrue(relation.contains("hydration_final_reason=STANDARD_HASH_CONFLICT"))
        assertFalse(relation.contains(STD, ignoreCase = true))
        assertFalse(relation.contains(OTHER, ignoreCase = true))
        assertFalse(relation.contains("album_audio_id=", ignoreCase = true))
    }

    @Test fun canonicalLocatorBaseHashAndAlbumConflictsStayTerminalWithLowerTiersAvailable() = runBlocking {
        val conflicts = listOf(
            """{"status":1,"data":[{"entity_id":999,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$HI","hash_flac":"$SQ","hash_320":"$HQ"}}]}""",
            """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$OTHER","hash_high":"$HI","hash_flac":"$SQ","hash_320":"$HQ"}}]}""",
            """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":999},"audio_info":{"hash":"$STD","hash_high":"$HI","hash_flac":"$SQ","hash_320":"$HQ"}}]}""",
        )
        for (identityBody in conflicts) {
            var chargedCalls = 0
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(200, identityBody)
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        chargedCalls++
                        error("Canonical identity conflict must terminate before any quality candidate")
                    }
                    else -> error("Unexpected")
                }
            }
            assertEquals(
                LiteVipSourceResult.Failure(LiteVipSourceFailure.IdentityHydrationFailed),
                KugouLiteVipSourceResolver(session.runtime, { 1L })
                    .resolve(LiteVipSourceRequest(canonicalRequest())),
            )
            assertEquals(0, chargedCalls)
        }
    }

    @Test fun emptyHighTierInventoryStillChecksExplicitPrivilegeBaseConflictBeforeFallback() = runBlocking {
        var laterCalls = 0
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$OTHER","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[]}]}""",
                )
                else -> {
                    laterCalls++
                    error("Canonical base conflict must terminate before hydration or charged source")
                }
            }
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InvalidIdentity),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
        assertEquals(0, laterCalls)
    }

    @Test fun emptyHighTierInventoryWithoutExplicitBaseConflictStillAllowsFallbackEligibleExhaustion() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[]}]}""",
                )
                else -> error("No high-tier candidate should dispatch later provider calls")
            }
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.InsufficientEntitlement),
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes))),
        )
    }

    @Test fun staleAuthorityDuringOperationCannotPublishSource() = runBlocking {
        lateinit var session: SessionFixture
        session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> {
                    session.current = false
                    AuthenticatedResponse(200, privilege(HI, true, "auth"))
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

    @Test fun earlyDiagnosticFailuresAreDistinctAndAlwaysTerminateSafely() = runBlocking {
        val request = LiteVipSourceRequest(providerNativeRequest(AudioQuality.Standard))

        suspend fun capture(
            attemptId: Long,
            resolver: KugouLiteVipSourceResolver,
        ): Pair<LiteVipSourceResult, List<String>> {
            val lines = mutableListOf<String>()
            PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
            return try {
                val result = withContext(PlaybackDiagnosticAttempt(attemptId)) {
                    resolver.resolve(request)
                }
                result to lines.toList()
            } finally {
                PlaybackVipRankDiagnostics.setObserverForTesting(null)
            }
        }

        fun unavailable(availability: ProductionMediaAuthAvailability) = object : LiteVipAuthRuntime {
            override fun availability() = availability
            override fun isCurrent(context: AuthenticatedRequestContext) = false
        }

        val restoring = capture(
            8101L,
            KugouLiteVipSourceResolver(
                unavailable(ProductionMediaAuthAvailability.Restoring),
                { 1L },
            ),
        )
        val loggedOut = capture(
            8102L,
            KugouLiteVipSourceResolver(
                unavailable(ProductionMediaAuthAvailability.LoggedOut),
                { 1L },
            ),
        )
        val wrongNamespace = capture(
            8103L,
            KugouLiteVipSourceResolver(
                SessionFixture(KugouSessionNamespace.STANDARD) { error("No dispatch") }.runtime,
                { 1L },
            ),
        )
        val notCurrentSession = SessionFixture { error("No dispatch") }.also { it.current = false }
        val notCurrent = capture(
            8104L,
            KugouLiteVipSourceResolver(notCurrentSession.runtime, { 1L }),
        )
        val http503 = capture(
            8105L,
            KugouLiteVipSourceResolver(
                SessionFixture {
                    AuthenticatedResponse(503, "provider secret must never be logged", failureCategory = AuthFailureDiagnosticCategory.PROVIDER)
                }.runtime,
                { 1L },
            ),
        )
        val timeout599 = capture(
            8107L,
            KugouLiteVipSourceResolver(
                SessionFixture { AuthenticatedResponse(599, "Timeout with secret-token-sentinel") }.runtime,
                { 1L },
            ),
        )
        val network599 = capture(
            8108L,
            KugouLiteVipSourceResolver(
                SessionFixture { AuthenticatedResponse(599, "Network with secret-token-sentinel") }.runtime,
                { 1L },
            ),
        )
        val malformed = capture(
            8106L,
            KugouLiteVipSourceResolver(
                SessionFixture {
                    AuthenticatedResponse(200, """{"malformed":"secret-token-sentinel"}""")
                }.runtime,
                { 1L },
            ),
        )

        assertTrue(restoring.second.any { it.contains("stage=VIP_AUTH_AVAILABILITY category=RESTORING") })
        assertTrue(loggedOut.second.any { it.contains("stage=VIP_AUTH_AVAILABILITY category=LOGGED_OUT") })
        assertNotEquals(restoring.second, loggedOut.second)

        assertTrue(wrongNamespace.second.any {
            it.contains("stage=VIP_NAMESPACE_CURRENTNESS category=NAMESPACE_MISMATCH")
        })
        assertTrue(notCurrent.second.any {
            it.contains("stage=VIP_NAMESPACE_CURRENTNESS category=NOT_CURRENT")
        })
        assertNotEquals(wrongNamespace.second, notCurrent.second)

        assertTrue(http503.second.any {
            it.contains("stage=VIP_PRIVILEGE_RESULT category=HTTP_ERROR http_status=503")
        })
        assertTrue(timeout599.second.any {
            it.contains("stage=VIP_PRIVILEGE_RESULT category=TIMEOUT http_status=599")
        })
        assertTrue(network599.second.any {
            it.contains("stage=VIP_PRIVILEGE_RESULT category=NETWORK http_status=599")
        })
        assertNotEquals(timeout599.second, network599.second)
        assertTrue(malformed.second.any {
            it.contains("stage=VIP_PRIVILEGE_RESULT category=PARSE_ERROR http_status=200")
        })
        assertNotEquals(http503.second, malformed.second)

        listOf(restoring, loggedOut, wrongNamespace, notCurrent, http503, timeout599, network599, malformed)
            .forEach { (_, lines) ->
            assertTrue(lines.any { it.contains("stage=VIP_SOURCE_RESULT category=FAILURE") })
            assertFalse(lines.any {
                it.contains("provider secret", ignoreCase = true) ||
                    it.contains("secret-token-sentinel", ignoreCase = true)
            })
        }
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
        val conflictingLabel = failureSession(source(HI, "mp3"))
        val playable = KugouLiteVipSourceResolver(conflictingLabel.runtime, { 1L })
            .resolve(LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)))
        assertTrue("$playable", playable is LiteVipSourceResult.Success)
        assertEquals(AudioQuality.HiRes, (playable as LiteVipSourceResult.Success).source.resolvedQuality)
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
            listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            calls,
        )
    }

    @Test fun privilegeAlbumAudioMetadataCannotOverrideTrustedIdentity() = runBlocking {
        suspend fun resolve(
            request: RemotePlaybackSourceRequest,
            hydrate: Boolean,
        ): Pair<LiteVipSourceResult, List<AuthenticatedRequestPurpose>> {
            val calls = mutableListOf<AuthenticatedRequestPurpose>()
            val session = SessionFixture { wire ->
                calls += wire.purpose
                when (wire.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":999,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":999}]}]}""",
                    )
                    LITE_VIP_IDENTITY_PURPOSE -> {
                        check(hydrate)
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$HI"}}]}""",
                        )
                    }
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        assertEquals("222", wire.query["album_audio_id"])
                        AuthenticatedResponse(200, source(HI, "flac"))
                    }
                    else -> error("Unexpected")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(request))
            return result to calls
        }

        val (providerNative, nativeCalls) = resolve(providerNativeRequest(AudioQuality.HiRes), false)
        assertTrue(providerNative is LiteVipSourceResult.Success)
        assertEquals(
            listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            nativeCalls,
        )

        val (canonical, canonicalCalls) = resolve(canonicalRequest(), true)
        assertTrue(canonical is LiteVipSourceResult.Success)
        assertEquals(
            listOf(LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_IDENTITY_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            canonicalCalls,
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
        assertEquals(listOf(LITE_VIP_PRIVILEGE_PURPOSE), calls)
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
        assertEquals(listOf(LITE_VIP_PRIVILEGE_PURPOSE), calls)
    }

    @Test fun impossibleCalendarMembershipMetadataDoesNotPreblockChargedSource() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":"2020-01-01 00:00:00","vip_end_time":"2030-02-30 00:00:00"}]}}""",
                )
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilege(HI, true, null))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(200, source(HI, "flac"))
                else -> error("Unexpected provider-first dispatch")
            }
        }
        assertTrue(
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(
                    LiteVipSourceRequest(
                        providerNativeRequest(AudioQuality.HiRes),
                        qualityIntent = LiteVipQualityIntent.EXACT_MANUAL,
                    ),
                ) is LiteVipSourceResult.Success,
        )
        assertEquals(
            listOf(
                LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            calls,
        )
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
            listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_IDENTITY_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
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
            LiteVipSourceResult.Failure(LiteVipSourceFailure.SourceUnavailable),
            KugouLiteVipSourceResolver(conflictSession.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalRequest())),
        )
        assertEquals(
            listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_IDENTITY_PURPOSE),
            conflictCalls,
        )
    }

    @Test fun canonicalHiResSuccessIgnoresLowerTierHydrationMismatches() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$HI","hash_flac":"$OTHER","hash_320":"$OTHER"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += requireNotNull(request.query["hash"])
                    assertEquals(HI, request.query["hash"])
                    AuthenticatedResponse(200, source(HI, "flac"))
                }
                else -> error("Unexpected")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(canonicalRequest())) as LiteVipSourceResult.Success

        assertEquals(AudioQuality.HiRes, result.source.effectiveQuality)
        assertEquals(listOf(HI), charged)
        assertEquals(HI, result.source.playable.favoriteWriteMetadata?.providerHash)
    }

    @Test fun canonicalHiResRenditionMismatchFallsToSqAndPublishesEffectiveFavorite() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$OTHER","hash_flac":"$SQ","hash_320":"$HQ"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += requireNotNull(request.query["hash"])
                    assertEquals(SQ, request.query["hash"])
                    AuthenticatedResponse(200, source(SQ, "flac"))
                }
                else -> error("Unexpected")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(canonicalRequest())) as LiteVipSourceResult.Success

        assertEquals(AudioQuality.SuperQuality, result.source.effectiveQuality)
        assertEquals(AudioQuality.SuperQuality, result.source.resolvedQuality)
        assertEquals(SQ, result.source.effectiveRenditionHash)
        assertEquals(SQ, result.source.playable.favoriteWriteMetadata?.providerHash)
        assertEquals(listOf(SQ), charged)
    }

    @Test fun canonicalHiResAndSqMismatchesFallToHqAndPublishesEffectiveFavorite() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$OTHER","hash_flac":"$OTHER","hash_320":"$HQ"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += requireNotNull(request.query["hash"])
                    assertEquals(HQ, request.query["hash"])
                    AuthenticatedResponse(200, source(HQ, "mp3"))
                }
                else -> error("Unexpected")
            }
        }

        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(canonicalRequest())) as LiteVipSourceResult.Success

        assertEquals(AudioQuality.HighQuality, result.source.effectiveQuality)
        assertEquals(HQ, result.source.effectiveRenditionHash)
        assertEquals(HQ, result.source.playable.favoriteWriteMetadata?.providerHash)
        assertEquals(listOf(HQ), charged)
    }

    @Test fun exactManualCanonicalHiResMismatchDoesNotRunSq() = runBlocking {
        var chargedCalls = 0
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$OTHER","hash_flac":"$SQ","hash_320":"$HQ"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    chargedCalls++
                    error("Exact HiRes rendition mismatch must fail before any charged source")
                }
                else -> error("Unexpected")
            }
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.RenditionIdentityMismatch(AudioQuality.HiRes)),
            KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(canonicalRequest(), LiteVipQualityIntent.EXACT_MANUAL),
            ),
        )
        assertEquals(0, chargedCalls)
    }


    @Test fun canonicalHqSurvivesUnusedMalformedHiResField() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"invalid"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += requireNotNull(request.query["hash"])
                    assertEquals(HQ, request.query["hash"])
                    AuthenticatedResponse(200, source(HQ, "mp3"))
                }
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(canonicalRequest().copy(requestedQuality = AudioQuality.HighQuality)))
            as LiteVipSourceResult.Success
        assertEquals(AudioQuality.HighQuality, result.source.effectiveQuality)
        assertEquals(listOf(HQ), charged)
    }

    @Test fun canonicalHiResMalformedFallsToSqButExactManualRejects() = runBlocking {
        suspend fun check(intent: LiteVipQualityIntent, expectFallback: Boolean) {
            val charged = mutableListOf<String>()
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(200,
                        """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"invalid"}}]}""",
                    )
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                        charged += requireNotNull(request.query["hash"])
                        assertEquals(SQ, request.query["hash"])
                        AuthenticatedResponse(200, source(SQ, "flac"))
                    }
                    else -> error("Unexpected")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalRequest(), intent))
            if (expectFallback) {
                assertEquals(AudioQuality.SuperQuality, (result as LiteVipSourceResult.Success).source.effectiveQuality)
                assertEquals(listOf(SQ), charged)
            } else {
                assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.RenditionIdentityMismatch(AudioQuality.HiRes)), result)
                assertTrue(charged.isEmpty())
            }
        }
        check(LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK, true)
        check(LiteVipQualityIntent.EXACT_MANUAL, false)
    }

    @Test fun malformedHiResCandidateFallsToLowerProviderAuthorizedCandidateWithoutPurchasedPreblock() = runBlocking {
        var lookups = 0
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"invalid"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals(SQ, request.query["hash"])
                    AuthenticatedResponse(200, source(SQ, "flac"))
                }
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(
            session.runtime,
            { 1L },
            purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                PurchasedPlaybackEvidenceResult.NotPurchased
            },
        ).resolve(LiteVipSourceRequest(canonicalRequest(), LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK))

        assertEquals(AudioQuality.SuperQuality, (result as LiteVipSourceResult.Success).source.resolvedQuality)
        assertEquals(0, lookups)
    }

    @Test fun purchasedAdapterMalformedHiResCanAuthorizeExactSqCandidate() = runBlocking {
        val lookedUp = mutableListOf<AudioQuality>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"invalid"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals("0", request.query["vip_type"])
                    assertEquals(SQ, request.query["hash"])
                    assertEquals("flac", request.query["quality"])
                    AuthenticatedResponse(200, source(SQ, "flac"))
                }
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(
            session.runtime,
            { 1L },
            purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { context, probe ->
                lookedUp += probe.renditionQuality
                if (probe.renditionQuality == AudioQuality.SuperQuality) {
                    PurchasedPlaybackEvidenceResult.Current(
                        PurchasedContentEvidence(
                            context.accountIdentity,
                            context.sessionGeneration,
                            context.sessionNamespace,
                            probe.trackIdentity(),
                            PurchasedPurchaseScope.Single,
                        ),
                    )
                } else {
                    PurchasedPlaybackEvidenceResult.NotPurchased
                }
            },
        ).resolve(LiteVipSourceRequest(canonicalRequest(), LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK))

        val success = result as LiteVipSourceResult.Success
        assertEquals(AudioQuality.SuperQuality, success.source.resolvedQuality)
        assertTrue(lookedUp.isEmpty())
    }

    @Test fun purchasedAdapterExactMalformedHiResStillFailsWithoutLookupOrDowngrade() = runBlocking {
        var lookups = 0
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"invalid"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> error("Malformed exact HiRes must fail before charged source")
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(
            session.runtime,
            { 1L },
            purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                PurchasedPlaybackEvidenceResult.NotPurchased
            },
        ).resolve(LiteVipSourceRequest(canonicalRequest(), LiteVipQualityIntent.EXACT_MANUAL))

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.RenditionIdentityMismatch(AudioQuality.HiRes)),
            result,
        )
        assertEquals(0, lookups)
    }

    @Test fun malformedSelectedHqRejectsWhileOtherTierValid() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"invalid","hash_flac":"$SQ","hash_high":"$HI"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += requireNotNull(request.query["hash"])
                    error("Selected malformed HQ must never reach charged source")
                }
                else -> error("Unexpected")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L })
            .resolve(LiteVipSourceRequest(canonicalRequest().copy(requestedQuality = AudioQuality.HighQuality), LiteVipQualityIntent.EXACT_MANUAL))
        assertEquals(LiteVipSourceResult.Failure(LiteVipSourceFailure.RenditionIdentityMismatch(AudioQuality.HighQuality)), result)
        assertTrue(charged.isEmpty())
    }

    @Test fun networkFailureAtHighTierDoesNotRunLowerCandidate() = runBlocking {
        val charged = mutableListOf<String>()
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    charged += requireNotNull(request.query["hash"])
                    AuthenticatedResponse(599, "Network")
                }
                else -> error("Unexpected")
            }
        }

        assertEquals(
            LiteVipSourceResult.Failure(LiteVipSourceFailure.Network),
            KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
            ),
        )
        assertEquals(listOf(HI), charged)
    }

    @Test fun canonicalStandardSiblingCannotShadowRequestedBaseHash() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(false))
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"128","level":2,"hash":"$OTHER","status":1,"privilege":0,"fail_process":0,"pay_type":0},{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0}]}]}""",
                )
                LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"entity_id":9001,"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_high":"$HI"}}]}""",
                )
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    assertEquals(HI, request.query["hash"])
                    AuthenticatedResponse(200, source(HI, "flac"))
                }
                else -> error("Unexpected")
            }
        }
        assertTrue(
            KugouLiteVipSourceResolver(session.runtime, { 1L })
                .resolve(LiteVipSourceRequest(canonicalRequest())) is LiteVipSourceResult.Success,
        )
        assertEquals(
            listOf(LITE_VIP_PRIVILEGE_PURPOSE,
                LITE_VIP_IDENTITY_PURPOSE,
                LITE_VIP_CHARGED_SOURCE_PURPOSE,
            ),
            calls,
        )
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

    @Test fun losslessUriCanQualifyUnknownOrMissingHighTierContainerMetadata() = runBlocking {
        data class Case(val quality: AudioQuality, val hash: String, val extNameField: String)
        val cases = listOf(
            Case(AudioQuality.HiRes, HI, """"extName":"high","""),
            Case(AudioQuality.SuperQuality, SQ, """"extName":"lossless","""),
            Case(AudioQuality.HiRes, HI, ""),
        )
        for (item in cases) {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                        200,
                        """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/verified.flac"],"hash":"${item.hash}","std_hash":"$STD",${item.extNameField}"timeLength":210,"bitRate":1000000,"fileSize":123456}""",
                    )
                    else -> error("Unexpected dispatch")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(item.quality), LiteVipQualityIntent.EXACT_MANUAL),
            )
            assertTrue("${item.quality}: $result", result is LiteVipSourceResult.Success)
            assertEquals(item.quality, (result as LiteVipSourceResult.Success).source.resolvedQuality)
        }
    }

    @Test fun metadataMismatchDoesNotOverrideAuthorizedExactHiResRendition() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/not-hires.mp3"],"hash":"$HI","std_hash":"$STD","extName":"mp3","timeLength":210,"bitRate":320000,"fileSize":123456}""",
                )
                else -> error("Unexpected dispatch")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes), LiteVipQualityIntent.EXACT_MANUAL),
        )
        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertEquals(AudioQuality.HiRes, (result as LiteVipSourceResult.Success).source.resolvedQuality)
    }

    @Test fun explicitContainerLabelsAreAdvisoryWhenRenditionIdentityIsVerified() = runBlocking {
        for (extName in listOf("aac", "wav", "m4a", "ape", "wma", "mystery")) {
            val session = SessionFixture { request ->
                when (request.purpose) {
                    LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                    LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                    LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                        200,
                        """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/not-hires.flac"],"hash":"$HI","std_hash":"$STD","extName":"$extName","timeLength":210,"bitRate":1000000,"fileSize":123456}""",
                    )
                    else -> error("Unexpected dispatch")
                }
            }
            val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
                LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes), LiteVipQualityIntent.EXACT_MANUAL),
            )
            assertTrue("$extName: $result", result is LiteVipSourceResult.Success)
            assertEquals(AudioQuality.HiRes, (result as LiteVipSourceResult.Success).source.resolvedQuality)
        }
    }

    @Test fun alternateBackupSuffixDoesNotRejectAuthorizedPrimarySource() = runBlocking {
        val session = SessionFixture { request ->
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, privilegeWithAllHighTiers())
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> AuthenticatedResponse(
                    200,
                    """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.flac"],"backup_url":["https://fsandroid.kugou.com/b.mp3"],"hash":"$HI","std_hash":"$STD","extName":"high","timeLength":210,"bitRate":1000000,"fileSize":123456}""",
                )
                else -> error("Unexpected dispatch")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes), LiteVipQualityIntent.EXACT_MANUAL),
        )
        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertEquals(AudioQuality.HiRes, (result as LiteVipSourceResult.Success).source.resolvedQuality)
    }

    @Test fun freeHiResDeniedThenVipSqQueriesEntitlementWhenReached() = runBlocking {
        val calls = mutableListOf<AuthenticatedRequestPurpose>()
        val charged = mutableListOf<String>()
        val mixedPrivilege = """{"status":1,"error_code":0,"data":[{"quality":"128","hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"high","hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222},{"quality":"flac","hash":"$SQ","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222,"tracker_info":{"auth":"sq-auth","module_id":5,"open_time":"170"}}]}]}"""
        val session = SessionFixture { request ->
            calls += request.purpose
            when (request.purpose) {
                LITE_VIP_PRIVILEGE_PURPOSE -> AuthenticatedResponse(200, mixedPrivilege)
                LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(true))
                LITE_VIP_CHARGED_SOURCE_PURPOSE -> {
                    val hash = requireNotNull(request.query["hash"])
                    charged += hash
                    if (hash == HI) AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                    else AuthenticatedResponse(200, source(SQ, "flac"))
                }
                else -> error("Unexpected dispatch")
            }
        }
        val result = KugouLiteVipSourceResolver(session.runtime, { 1L }).resolve(
            LiteVipSourceRequest(providerNativeRequest(AudioQuality.HiRes)),
        )
        assertTrue("$result", result is LiteVipSourceResult.Success)
        assertEquals(AudioQuality.SuperQuality, (result as LiteVipSourceResult.Success).source.effectiveQuality)
        assertEquals(listOf(HI, SQ), charged)
        assertEquals(
            listOf(LITE_VIP_PRIVILEGE_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE, LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIP_CHARGED_SOURCE_PURPOSE),
            calls,
        )
    }

    private fun entitlement(active: Boolean, productType: String = "svip"): String {
        val flag = if (active) "1" else "0"
        val vipType = if (active) 7 else 0
        return """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":$vipType,"busi_vip":[{"busi_type":"concept","product_type":"$productType","is_vip":$flag,"is_paid_vip":$flag,"purchased_type":1,"userid":42,"vip_begin_time":"2026-01-01","vip_end_time":"2030-01-01","y_type":7}]}}"""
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

    private fun privilegeWithAllHighTiers() =
        """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222,"tracker_info":{"auth":"hi-auth","module_id":6,"open_time":"170"}},{"quality":"flac","level":5,"hash":"$SQ","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222,"tracker_info":{"auth":"sq-auth","module_id":5,"open_time":"170"}},{"quality":"320","level":4,"hash":"$HQ","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222,"tracker_info":{"auth":"hq-auth","module_id":4,"open_time":"170"}}]}]}"""

    private fun source(hash: String, ext: String) =
        """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.$ext"],"hash":"$hash","std_hash":"$STD","extName":"$ext","timeLength":210,"bitRate":1000000,"fileSize":123456}"""

    private companion object {
        const val OTHER = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val SQ = "cccccccccccccccccccccccccccccccc"
        const val HI = "dddddddddddddddddddddddddddddddd"
        const val HQ = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
    }
}
