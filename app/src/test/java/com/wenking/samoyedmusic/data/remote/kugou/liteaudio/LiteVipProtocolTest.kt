package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.feature.account.auth.*
import org.junit.Assert.*
import org.junit.Test

class LiteVipProtocolTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "42")
    private val generation = SessionGeneration(7, KugouSessionNamespace.LITE)

    @Test fun privilegeDiagnosticIdentifiesKnownFailuresWithoutChangingFailClosedOutcome() {
        val parser = LiteVipPrivilegeParser()
        val cases = mapOf(
            "[]" to PrivilegeParseFailureReason.ROOT_STRUCTURE,
            """{"status":1,"data":[]}""" to PrivilegeParseFailureReason.TOP_STATUS,
            """{"status":1,"error_code":0,"data":{}}""" to PrivilegeParseFailureReason.DATA_STRUCTURE,
            """{"status":1,"error_code":0,"data":[]}""" to PrivilegeParseFailureReason.DATA_CARDINALITY,
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"relate_goods":{}}]}""" to PrivilegeParseFailureReason.RELATE_GOODS_STRUCTURE,
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"relate_goods":[{"quality":"high","level":6,"hash":"illegal"}]}]}""" to PrivilegeParseFailureReason.RESOURCE_FIELDS,
            """{"status":1,"error_code":0,"data":[{"hash":"invalid","quality":"super","level":7}]}""" to PrivilegeParseFailureReason.RESOURCE_FIELDS,
            """{"status":1,"error_code":0,"data":[{"album_audio_id":0,"quality":"super","level":7}]}""" to PrivilegeParseFailureReason.RESOURCE_FIELDS,
            """{"status":1,"error_code":0,"data":[{"quality":"super","level":7}]}""" to PrivilegeParseFailureReason.TOP_ROW_UNKNOWN_QUALITY,
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":7}]}""" to PrivilegeParseFailureReason.TOP_ROW_UNSUPPORTED_LEVEL,
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":4}]}""" to PrivilegeParseFailureReason.TOP_ROW_QUALITY_LEVEL_CONFLICT,
            """{"status":1,"error_code":0,"data":[{"quality":128,"level":2}]}""" to PrivilegeParseFailureReason.TOP_ROW_INVALID_QUALITY_TYPE,
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"relate_goods":[{"hash":"invalid","quality":"super","level":7}]}]}""" to PrivilegeParseFailureReason.RESOURCE_FIELDS,
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"relate_goods":[{"album_audio_id":0,"quality":"super","level":7}]}]}""" to PrivilegeParseFailureReason.RESOURCE_FIELDS,
        )
        cases.forEach { (body, expectedReason) ->
            assertEquals(expectedReason, parser.failureReason(body))
            assertEquals(LiteVipPrivilegeParseResult.InvalidResponse, parser.parse(body))
        }
        val unknownExtension = """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"relate_goods":[{"quality":"viper_atmos","level":0}]}]}"""
        assertEquals(PrivilegeParseFailureReason.CHILD_ROW_UNKNOWN_QUALITY, parser.failureReason(unknownExtension))
        assertTrue(parser.parse(unknownExtension) is LiteVipPrivilegeParseResult.Success)
        val valid = """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0}]}"""
        assertTrue(parser.parse(valid) is LiteVipPrivilegeParseResult.Success)
    }

    @Test fun providerCurrentVipIsAuthoritativeWhileTemporalWindowRemainsDiagnostic() {
        val parser = LiteVipEntitlementParser { NOW }
        fun body(product: String, begin: String, end: String, isVip: String = "1") =
            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"$product","is_vip":$isVip,"is_paid_vip":1,"userid":42,"vip_begin_time":"$begin","vip_end_time":"$end"}]}}"""

        val unknown = parser.parse(body("unknown-product", "2020-01-01", "2035-01-01"), account, generation)
            as LiteVipEntitlementParseResult.Success
        assertFalse(unknown.entitlement.hasActiveConceptVip)

        val expired = parser.parse(body("dvip", "1999-01-01", "2000-01-01"), account, generation)
            as LiteVipEntitlementParseResult.Success
        assertFalse(expired.entitlement.hasActiveConceptVip)
        assertTrue(expired.entitlement.hasProviderReportedConceptVip)
        assertTrue(expired.entitlement.permitsVipRequired(AudioQuality.Standard))

        val malformed = parser.parse(body("dvip", "2020-01-01", "not-a-provider-time"), account, generation)
            as LiteVipEntitlementParseResult.Success
        assertFalse(malformed.entitlement.hasActiveConceptVip)
        assertTrue(malformed.entitlement.hasProviderReportedConceptVip)
        assertFalse(malformed.entitlement.permitsVipRequired(AudioQuality.HighQuality))

        val missingExpiry = parser.parse(body("svip", "2020-01-01", ""), account, generation)
            as LiteVipEntitlementParseResult.Success
        assertFalse(missingExpiry.entitlement.hasActiveConceptVip)
        assertTrue(missingExpiry.entitlement.hasProviderReportedConceptVip)
        assertTrue(missingExpiry.entitlement.permitsVipRequired(AudioQuality.HiRes))

        val officialDateTime = parser.parse(
            body("svip", "2020-01-01 00:00:00", "2035-01-01 00:00:00"),
            account,
            generation,
        ) as LiteVipEntitlementParseResult.Success
        assertTrue(officialDateTime.entitlement.permitsVipRequired(AudioQuality.HiRes))

        val independentlyScopedTimes = parser.parse(
            body("svip", "2035-01-01", "2030-01-01"),
            account,
            generation,
        ) as LiteVipEntitlementParseResult.Success
        assertTrue(independentlyScopedTimes.entitlement.hasProviderReportedConceptVip)
        assertTrue(independentlyScopedTimes.entitlement.permitsVipRequired(AudioQuality.HiRes))

        assertEquals(
            LiteVipEntitlementParseResult.InvalidResponse,
            parser.parse(body("dvip", "2020-01-01", "2035-01-01", "1.5"), account, generation),
        )
        assertEquals(
            LiteVipEntitlementParseResult.InvalidResponse,
            parser.parse(body("dvip", "2020-01-01", "2035-01-01", "4294967297"), account, generation),
        )
    }

    @Test fun entitlementRejectsImpossibleCalendarAndPresentWrongTypeTimeEvidence() {
        val parser = LiteVipEntitlementParser { NOW }
        val impossibleEnd = parser.parse(
            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":"2020-01-01 00:00:00","vip_end_time":"2030-02-30 00:00:00"}]}}""",
            account,
            generation,
        ) as LiteVipEntitlementParseResult.Success
        assertFalse(impossibleEnd.entitlement.hasActiveConceptVip)
        assertFalse(impossibleEnd.entitlement.permitsVipRequired(AudioQuality.HiRes))

        val impossibleBegin = parser.parse(
            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":"2020-02-30 00:00:00","vip_end_time":"2035-01-01 00:00:00"}]}}""",
            account,
            generation,
        ) as LiteVipEntitlementParseResult.Success
        assertFalse(impossibleBegin.entitlement.hasActiveConceptVip)
        assertFalse(impossibleBegin.entitlement.permitsVipRequired(AudioQuality.HiRes))

        val wrongTypeBodies = listOf(
            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":9999999999,"vip_end_time":"2035-01-01"}]}}""",
            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":"2020-01-01","vip_end_time":"2035-01-01","paid_vip_expire_time":1}]}}""",
            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":["2020-01-01"],"vip_end_time":"2035-01-01"}]}}""",
        )
        wrongTypeBodies.forEach { body ->
            val parsed = parser.parse(body, account, generation) as LiteVipEntitlementParseResult.Success
            assertFalse(parsed.entitlement.hasStructurallyValidVipTimeEvidence)
            assertFalse(parsed.entitlement.permitsVipRequired(AudioQuality.HiRes))
        }
    }

    @Test fun presentBlankTemporalEvidenceCannotBeRescuedByAnotherValidExpiry() {
        val parser = LiteVipEntitlementParser { NOW }
        val baseline = """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,%s}]}}"""
        val invalidCases = listOf(
            """"vip_begin_time":"","vip_end_time":"2035-01-01" """,
            """"vip_end_time":"","paid_vip_expire_time":"2035-01-01" """,
            """"paid_vip_expire_time":"   ","vip_end_time":"2035-01-01" """,
        )
        invalidCases.forEach { fields ->
            val parsed = parser.parse(baseline.format(fields), account, generation)
                as LiteVipEntitlementParseResult.Success
            assertFalse(parsed.entitlement.hasActiveConceptVip)
            assertTrue(parsed.entitlement.permitsVipRequired(AudioQuality.HiRes))
        }
        val optionalAbsent = parser.parse(
            baseline.format(""""vip_end_time":"2035-01-01" """), account, generation,
        ) as LiteVipEntitlementParseResult.Success
        assertTrue(optionalAbsent.entitlement.permitsVipRequired(AudioQuality.HiRes))
    }

    @Test fun entitlementPreservesProductsAndRejectsDifferentAccount() {
        val parsed = LiteVipEntitlementParser().parse(entitlementBody(), account, generation)
            as LiteVipEntitlementParseResult.Success
        val snapshot = parsed.entitlement
        assertEquals(7, snapshot.providerVipType)
        assertEquals(account, snapshot.accountIdentity)
        assertEquals(generation, snapshot.sessionGeneration)
        assertTrue(snapshot.hasActiveConceptVip)
        assertEquals(listOf("dvip", "qvip"), snapshot.products.map { it.productType })
        assertEquals(listOf(1, 0), snapshot.products.map { it.isVip })
        assertTrue(snapshot.permitsVipRequired(AudioQuality.HiRes))
        val svip = snapshot.copy(
            products = listOf(snapshot.products.first().copy(productType = "svip")),
        )
        assertTrue(svip.permitsVipRequired(AudioQuality.Standard))
        assertTrue(svip.permitsVipRequired(AudioQuality.HiRes))
        assertEquals(listOf(1, 0), snapshot.products.map { it.isPaidVip })
        assertEquals("2026-01-01", snapshot.products.first().vipBeginTime)
        assertEquals("2027-01-01", snapshot.products.first().vipEndTime)
        assertFalse(
            snapshot.copy(
                products = snapshot.products.map { it.copy(busiType = "other") },
            ).hasActiveConceptVip,
        )
        assertEquals(
            LiteVipEntitlementParseResult.InvalidResponse,
            LiteVipEntitlementParser().parse(
                entitlementBody(), AccountIdentity(AccountProvider.KUGOU, "43"), generation,
            ),
        )
    }

    @Test fun privilegePreservesProviderOrderRawAccessAndGrant() {
        val parsed = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3,"album_audio_id":222,"tracker_info":{"auth":"a","module_id":9,"open_time":"170"}},{"quality":"flac","level":5,"hash":"$SQ","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        val evidence = parsed.evidence
        assertEquals(listOf(AudioQuality.HiRes, AudioQuality.SuperQuality), evidence.orderedRelateGoods.map { it.quality })
        assertEquals(listOf(HI, SQ), evidence.orderedRelateGoods.map { it.hash })
        assertEquals(PlaybackAccess.VipRequired, evidence.orderedRelateGoods[0].playbackAccess)
        assertEquals(PlaybackAccess.Free, evidence.orderedRelateGoods[1].playbackAccess)
        assertTrue(evidence.orderedRelateGoods[0].grant is LiteVipContentGrantEvidence.Auth)
        assertEquals("222", evidence.orderedRelateGoods[0].albumAudioId)
    }

    @Test fun privilegePreservesConceptOggRenditionHashes() {
        val ogg128 = "11111111111111111111111111111111"
        val ogg320 = "22222222222222222222222222222222"
        val parsed = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"trans_param":{"ogg_128_hash":"$ogg128","ogg_320_hash":"$ogg320"},"relate_goods":[{"quality":"320","level":4,"hash":"$SQ","status":0,"privilege":10,"fail_process":12,"pay_type":3}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        assertEquals(ogg128, parsed.evidence.ogg128Hash)
        assertEquals(ogg320, parsed.evidence.ogg320Hash)
        assertEquals(
            LiteVipPrivilegeParseResult.InvalidResponse,
            LiteVipPrivilegeParser().parse(
                """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","trans_param":{"ogg_320_hash":"bad"}}]}""",
            ),
        )
    }

    @Test fun conceptOggLevelOneStandardRowIsKnownEvidence() {
        val ogg128 = "11111111111111111111111111111111"
        val parsed = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"128","level":1,"hash":"$ogg128","status":1,"privilege":0,"fail_process":0,"pay_type":0}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        assertEquals(AudioQuality.Standard, parsed.evidence.orderedRelateGoods.single().quality)
        assertEquals(ogg128, parsed.evidence.orderedRelateGoods.single().hash)
    }


    @Test fun unknownExtensionDoesNotPoisonKnownRenditionsOrGrantAuthority() {
        val parsed = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"future_lossless","level":99,"hash":"$HI","status":1,"privilege":8,"fail_process":0,"pay_type":0},{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        assertEquals(1, parsed.evidence.orderedRelateGoods.size)
        assertEquals(AudioQuality.HiRes, parsed.evidence.orderedRelateGoods.single().quality)
        assertEquals(PlaybackAccess.VipRequired, parsed.evidence.orderedRelateGoods.single().playbackAccess)
        assertEquals(LiteVipPrivilegeParseResult.InvalidResponse, LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","relate_goods":[{"quality":"future_lossless","level":6,"hash":"$HI"}]}]}""",
        ))
    }

    @Test fun unknownPrivilegeAndIncompleteGrantFailClosed() {
        val parsed = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":8,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":8,"fail_process":0,"pay_type":0,"tracker_info":{"auth":"half-only"}}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        assertEquals(PlaybackAccess.Unresolved, parsed.evidence.top.playbackAccess)
        assertEquals(PlaybackAccess.Unresolved, parsed.evidence.orderedRelateGoods.single().playbackAccess)
        assertEquals(LiteVipContentGrantEvidence.Incomplete, parsed.evidence.orderedRelateGoods.single().grant)
    }

    @Test fun malformedOrderedChildAndAmbiguousGrantFailClosed() {
        assertEquals(
            LiteVipPrivilegeParseResult.InvalidResponse,
            LiteVipPrivilegeParser().parse(
                """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"not-a-hash","status":0,"privilege":10,"fail_process":12,"pay_type":3}]}]}""",
            ),
        )
        val ambiguous = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3,"tracker_info":{"auth":"a","module_id":9,"ticket":"t","open_time":"170"}}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        assertEquals(
            LiteVipContentGrantEvidence.Incomplete,
            ambiguous.evidence.orderedRelateGoods.single().grant,
        )
    }

    @Test fun contradictoryQualityLevelAndMalformedTrackerEvidenceFailClosed() {
        for (level in listOf(2, 101)) {
            assertEquals(
                LiteVipPrivilegeParseResult.InvalidResponse,
                LiteVipPrivilegeParser().parse(
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":$level,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0}]}]}""",
                ),
            )
        }
        val malformedTrackers = listOf(
            "[]",
            "\"bad\"",
            """{"auth":123}""",
            """{"auth":null}""",
        )
        malformedTrackers.forEach { tracker ->
            val parsed = LiteVipPrivilegeParser().parse(
                """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":1,"privilege":0,"fail_process":0,"pay_type":0,"tracker_info":$tracker}]}]}""",
            ) as LiteVipPrivilegeParseResult.Success
            assertEquals(LiteVipContentGrantEvidence.Incomplete, parsed.evidence.orderedRelateGoods.single().grant)
        }
        val numericOpenTime = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3,"tracker_info":{"auth":"a","module_id":9,"open_time":170}}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        assertEquals(
            LiteVipContentGrantEvidence.Auth("a", 9, "170"),
            numericOpenTime.evidence.orderedRelateGoods.single().grant,
        )
        val numericTicketTime = LiteVipPrivilegeParser().parse(
            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":1,"privilege":0,"fail_process":0,"pay_type":0,"relate_goods":[{"quality":"high","level":6,"hash":"$HI","status":0,"privilege":10,"fail_process":12,"pay_type":3,"tracker_info":{"ticket":"t","open_time":171}}]}]}""",
        ) as LiteVipPrivilegeParseResult.Success
        assertEquals(
            LiteVipContentGrantEvidence.Ticket("t", "171"),
            numericTicketTime.evidence.orderedRelateGoods.single().grant,
        )
    }

    @Test fun chargedParserPreservesHashStdHashHashOffsetAndProcess() {
        val parsed = LiteChargedSourceParser().parse(
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.flac"],"backup_url":["https://backup.kugou.com/b.flac"],"hash":"$HI","std_hash":"$STD","extName":"flac","timeLength":210,"bitRate":1000000,"fileSize":123456,"hash_offset":{"offset":1}}""",
        ) as LiteChargedSourceParseResult.Success
        assertEquals(HI, parsed.evidence.returnedHash)
        assertEquals(STD, parsed.evidence.standardHash)
        assertEquals(listOf("https://backup.kugou.com/b.flac"), parsed.evidence.backupUrls)
        assertTrue(parsed.evidence.hasHashOffset)
        val process = LiteChargedSourceParser().parse(
            """{"status":2,"errcode":0,"error_code":0,"fail_process":["pkg","buy"],"url":[]}""",
        ) as LiteChargedSourceParseResult.Success
        assertEquals(listOf("pkg", "buy"), process.evidence.failProcess)
    }

    @Test fun chargedParserPreservesStringBusinessErrorsAndRejectsOverflow() {
        val stringCode = LiteChargedSourceParser().parse(
            """{"status":1,"error_code":"39901","url":["https://fsandroid.kugou.com/a.flac"],"hash":"$HI","extName":"flac"}""",
        ) as LiteChargedSourceParseResult.Success
        assertEquals(39901, stringCode.evidence.errorCode)
        assertEquals(
            LiteChargedSourceParseResult.InvalidResponse,
            LiteChargedSourceParser().parse(
                """{"status":1,"error_code":4294967296,"url":["https://fsandroid.kugou.com/a.flac"],"hash":"$HI","extName":"flac"}""",
            ),
        )
    }

    @Test fun chargedMediaUriPoliciesSeparateLegacyV2FromShortPathHttp() {
        assertEquals(
            LiteVipChargedMediaUriAdmission.SAFE,
            "https://fsandroid.kugou.com/a.mp3".liteVipChargedMediaUriAdmission(),
        )
        assertTrue("https://fsandroid.kugou.com/a.flac?token=opaque".isSafeLiteVipChargedMediaUri())
        assertEquals(
            LiteVipChargedMediaUriAdmission.SAFE,
            "http://fsandroid.kugou.com/a.flac".liteVipChargedMediaUriAdmission(),
        )
        assertTrue("http://fsandroid.kugou.com/a.flac".isSafeLiteVipChargedMediaUri())
        assertTrue("http://fs.youthandroid2.kugou.com/a.mp3?token=opaque".isSafeLiteVipChargedMediaUri())
        assertEquals(LiteVipChargedMediaUriAdmission.HOST, "http://login-user.kugou.com/a.flac".liteVipChargedMediaUriAdmission())
        assertEquals(LiteVipChargedMediaUriAdmission.SCHEME, "ftp://fsandroid.kugou.com/a.flac".liteVipChargedMediaUriAdmission())
        assertEquals(
            LiteVipChargedMediaUriAdmission.SAFE,
            "http://fsandroid.kugou.com/a.mp3".liteVipShortPathMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.SAFE,
            "http://fs.youthandroid2.kugou.com/a.mp3".liteVipShortPathMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.SAFE,
            "http://fs.youthandroid.kugou.com/a.mp3".liteVipShortPathMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.SAFE,
            "https://fsandroid.kugou.com/a.ogg".liteVipChargedMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.HOST,
            "http://login-user.kugou.com/a.mp3".liteVipShortPathMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.SAFE,
            "http://fsandroid.kugou.com:80/a.flac".liteVipChargedMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.HOST,
            "http://evil.example/a.flac".liteVipChargedMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.PORT,
            "http://fsandroid.kugou.com:8080/a.flac".liteVipChargedMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.FORMAT,
            "https://user@fsandroid.kugou.com/a.flac".liteVipChargedMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.EXTENSION,
            "https://fsandroid.kugou.com/a.exe".liteVipChargedMediaUriAdmission(),
        )
    }

    @Test fun playbackAndDownloadUriAllowOpaqueAudioPathsWhileBlockingUnsafeTargets() {
        for (path in listOf("song.m4a", "song.aac", "song.wav", "stream", "song.flac")) {
            assertEquals(
                "$path must pass trusted-host playback policy",
                LiteVipChargedMediaUriAdmission.SAFE,
                ("https://fsandroid.kugou.com/" + path).liteVipPlaybackMediaUriAdmission(),
            )
            assertEquals(
                "$path must pass trusted-host download policy",
                LiteVipChargedMediaUriAdmission.SAFE,
                ("https://fsandroid.kugou.com/" + path).liteVipChargedMediaUriAdmission(),
            )
        }
        assertEquals(
            LiteVipChargedMediaUriAdmission.PATH,
            "https://fsandroid.kugou.com/%2e%2e/stream".liteVipChargedMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.HOST,
            "https://evil.example/stream".liteVipPlaybackMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.SCHEME,
            "file://fsandroid.kugou.com/stream".liteVipPlaybackMediaUriAdmission(),
        )
        assertEquals(
            LiteVipChargedMediaUriAdmission.FORMAT,
            "https://user@fsandroid.kugou.com/stream".liteVipPlaybackMediaUriAdmission(),
        )
    }

    @Test fun chargedParserRejectsMalformedProtectedSourceFields() {
        assertEquals(
            LiteChargedSourceParseResult.InvalidResponse,
            LiteChargedSourceParser().parse(
                """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":{}}""",
            ),
        )
        assertEquals(
            LiteChargedSourceParseResult.InvalidResponse,
            LiteChargedSourceParser().parse(
                """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash_offset":"preview"}""",
            ),
        )
        assertEquals(
            LiteChargedSourceParseResult.InvalidResponse,
            LiteChargedSourceParser().parse(
                """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$STD","hash":"$HI"}""",
            ),
        )
    }

    private fun entitlementBody() =
        """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"dvip","is_vip":1,"is_paid_vip":1,"purchased_type":2,"userid":42,"vip_begin_time":"2026-01-01","vip_end_time":"2027-01-01","paid_vip_expire_time":"2027-01-01","y_type":7},{"busi_type":"concept","product_type":"qvip","is_vip":0,"is_paid_vip":0,"purchased_type":0,"userid":42,"vip_begin_time":"","vip_end_time":"","y_type":0}]}}"""

    private companion object {
        const val NOW = 1_780_000_000L
        const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val SQ = "cccccccccccccccccccccccccccccccc"
        const val HI = "dddddddddddddddddddddddddddddddd"
    }
}
