package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoRealResponseParserTest {
    private val mvId = LiteSearchMvId.fromNumber(
        117613,
        LiteVideoBackend.LITE,
        LiteVideoLeafPolicy.SEARCH_ID_PROOF,
    )
    private val searchHash = LiteSearchMvHash(
        LiteVideoBackend.LITE,
        "3B1F32C55F9774501794213C09168A18",
    )
    private val detailParser = LiteVideoRealDetailResponseParser()
    private val privilegeParser = LiteVideoRealPrivilegeResponseParser()
    private val sourceParser = LiteVideoRealSourceResponseParser()

    @Test
    fun realDetailFixtureParsesAndKeepsSearchHashInMkvSdRole() {
        val result = detailParser.parse(fixture("detail_real_sanitized.json"), mvId, searchHash)
            as RemoteDataResult.Success
        val detail = result.value
        assertEquals("117613", detail.mvId)
        assertEquals("晴天", detail.name)
        assertEquals("周杰伦", detail.artist)
        assertEquals(317400L, detail.durationMs)
        assertEquals("1", detail.haveMp4)

        val mp4Sd = requireNotNull(detail.rendition(LiteVideoRenditionRole.Mp4Sd))
        assertEquals("9DC24F0A2633F6E451389549B9C5EE87", mp4Sd.hash.value)
        assertEquals(768, mp4Sd.width)
        assertEquals(432, mp4Sd.height)
        assertEquals(638310L, mp4Sd.bitrate)
        assertEquals(25324955L, mp4Sd.fileSizeBytes)

        val mkvSd = requireNotNull(detail.rendition(LiteVideoRenditionRole.MkvSd))
        assertEquals(searchHash.value, mkvSd.hash.value)
        assertFalse(mkvSd.hash.value == mp4Sd.hash.value)
        assertNotNull(detail.rendition(LiteVideoRenditionRole.H265Sd))
        assertNotNull(detail.rendition(LiteVideoRenditionRole.H265Fhd))
    }

    @Test
    fun detailRejectsWrongMvIdAndWrongSearchHashCorrelation() {
        val wrongId = LiteSearchMvId.fromNumber(
            117614,
            LiteVideoBackend.LITE,
            LiteVideoLeafPolicy.SEARCH_ID_PROOF,
        )
        assertInvalid(detailParser.parse(fixture("detail_real_sanitized.json"), wrongId, searchHash))
        assertInvalid(
            detailParser.parse(
                fixture("detail_real_sanitized.json"),
                mvId,
                LiteSearchMvHash(LiteVideoBackend.LITE, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
            ),
        )
    }

    @Test
    fun realPrivilegeFixturePreservesRawProviderSemanticsAndRestrictionSignal() {
        val mp4Sd = realMp4SdHash()
        val result = parsePrivilege() as RemoteDataResult.Success
        val value = result.value
        assertEquals(mp4Sd, value.renditionHash)
        assertEquals("117613", value.mvId)
        assertEquals(1, value.resourceStatus)
        assertEquals(0, value.privilege)
        assertEquals(2, value.level)
        assertEquals(0, value.payType)
        assertEquals(0, value.saleMode)
        assertEquals(0, value.failProcess)
        assertEquals(135001L, value.cid)
        assertEquals(0L, value.pricesRgl)
        assertEquals("[]", value.relateGoodsRawJson)
        assertEquals(1, value.prohibitPlayStopscreen)
        assertEquals(25324955L, value.infoFileSizeBytes)
        assertEquals(638310L, value.infoBitrate)
        assertEquals(LiteVideoProviderPrivilegeMeaning.Unresolved, value.meaning)
    }

    @Test
    fun privilegeRejectsHashAndIdentityMismatch() {
        val wrongDetail = detailWithMp4SdHash("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
        assertInvalid(parsePrivilege(detailBody = wrongDetail))
        val wrongId = LiteSearchMvId.fromNumber(
            117614,
            LiteVideoBackend.LITE,
            LiteVideoLeafPolicy.SEARCH_ID_PROOF,
        )
        assertInvalid(parsePrivilege(expectedMvId = wrongId))
    }

    @Test
    fun realSourceFixtureAdmitsLowercaseKeyForExpectedUppercaseHashAndPreservesCandidates() {
        val result = parseSource() as RemoteDataResult.Success
        val value = result.value
        assertEquals(25324955L, value.fileSizeBytes)
        assertEquals("http", requireNotNull(value.primary).scheme)
        assertEquals("fsmvpc.tx.kugou.com", requireNotNull(value.primary).host)
        assertEquals(1, value.backups.size)
        assertEquals("fsmvpc.kugou.com", value.backups.single().host)
        assertEquals(0, value.rawProviderPrivilege)
        assertEquals(LiteVideoProviderPrivilegeMeaning.Unresolved, value.privilegeMeaning)
        assertEquals(LiteVideoSourceCandidateKind.ProviderSourceCandidate, value.kind)
        assertFalse(value.toString().contains("/sanitized/"))
    }

    @Test
    fun original529AnonymousSourceShapeRequiresTypedProfileAndAcceptedPrivilege() {
        val original = fixture("source_original_529_anonymous_sanitized.json")
        val acceptedPrivilege = (parsePrivilege() as RemoteDataResult.Success).value
        val result = sourceParser.parse(
            original,
            fixture("detail_real_sanitized.json"),
            mvId,
            searchHash,
            LiteVideoRenditionRole.Mp4Sd,
            LiteVideoSourceResponseProfile.ORIGINAL_LITE_529_ANONYMOUS_FOREGROUND,
            acceptedPrivilege,
        ) as RemoteDataResult.Success
        assertEquals(25324955L, result.value.fileSizeBytes)
        assertEquals(null, result.value.rawProviderPrivilege)
        assertEquals(
            LiteVideoSourceCandidateKind.OriginalLite529AnonymousForeground,
            result.value.kind,
        )
        assertEquals("fsmvpc.tx.kugou.com", requireNotNull(result.value.primary).host)
        assertEquals("fsmvpc.kugou.com", result.value.backups.single().host)

        assertInvalid(
            sourceParser.parse(
                original,
                fixture("detail_real_sanitized.json"),
                mvId,
                searchHash,
                LiteVideoRenditionRole.Mp4Sd,
            ),
        )
        assertInvalid(
            sourceParser.parse(
                original,
                fixture("detail_real_sanitized.json"),
                mvId,
                searchHash,
                LiteVideoRenditionRole.Mp4Sd,
                LiteVideoSourceResponseProfile.ORIGINAL_LITE_529_ANONYMOUS_FOREGROUND,
                null,
            ),
        )
    }

    @Test
    fun sourceRejectsWrongHashStatusMissingDataAndEmptyCandidatesButKeepsValidBackup() {
        val real = fixture("source_real_sanitized.json")
        val wrongDetail = detailWithMp4SdHash("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
        assertInvalid(parseSource(sourceBody = real, detailBody = wrongDetail))
        assertInvalid(parseSource(sourceBody = real.replace("\"status\": 1", "\"status\": 0")))
        assertInvalid(
            parseSource(
                sourceBody = real.replace(
                    Regex(",\\s*\\\"data\\\"\\s*:\\s*\\{.*\\}\\s*\\}$", RegexOption.DOT_MATCHES_ALL),
                    "}",
                ),
            ),
        )
        val empty = real
            .replace("http://fsmvpc.tx.kugou.com/sanitized/primary.mp4", "")
            .replace("\"http://fsmvpc.kugou.com/sanitized/backup.mp4\"", "")
        assertInvalid(parseSource(sourceBody = empty))
        val malformed = real.replace(
            "http://fsmvpc.tx.kugou.com/sanitized/primary.mp4",
            "file:///tmp/not-provider.mp4",
        )
        assertTrue(parseSource(sourceBody = malformed) is RemoteDataResult.Success)
    }

    @Test
    fun sourceAcceptsNumericOrStringPositiveFilesizeAndNeverDecodesPrivilegeZeroAsFree() {
        val real = fixture("source_real_sanitized.json")
        assertTrue(parseSource(sourceBody = real.replace("\"25324955\"", "25324955")) is RemoteDataResult.Success)
        assertInvalid(parseSource(sourceBody = real.replace("\"25324955\"", "\"0\"")))
        val admitted = (parseSource(sourceBody = real) as RemoteDataResult.Success).value
        assertEquals(0, admitted.rawProviderPrivilege)
        assertEquals(LiteVideoProviderPrivilegeMeaning.Unresolved, admitted.privilegeMeaning)
    }

    @Test
    fun detailMalformedProviderInputAlwaysReturnsTypedInvalidResponse() {
        val real = fixture("detail_real_sanitized.json")

        for (replacement in listOf("{}", "[]", "\"0\"", "true", "0.5", "2147483648", "null")) {
            assertInvalid(
                detailParser.parse(
                    real.replace("\"errcode\": 0", "\"errcode\": $replacement"),
                    mvId,
                    searchHash,
                ),
            )
        }
        for (replacement in listOf("\"1\"", "{}", "[]", "true", "0.5", "null")) {
            assertInvalid(
                detailParser.parse(
                    real.replace("\"status\": 1", "\"status\": $replacement"),
                    mvId,
                    searchHash,
                ),
            )
            assertInvalid(
                detailParser.parse(
                    real.replace("\"error_code\": 0", "\"error_code\": $replacement"),
                    mvId,
                    searchHash,
                ),
            )
        }
        for (key in listOf("sd_hash", "sd_width")) {
            val root = JsonParser.parseString(real).asJsonObject
            root.getAsJsonArray("data")[0].asJsonObject.add(key, JsonParser.parseString("{}"))
            assertTrue(detailParser.parse(root.toString(), mvId, searchHash) is RemoteDataResult.Success)
        }
    }

    @Test
    fun consumerAdmissionDerivesRenditionFromValidatedDetailInsteadOfCallerToken() {
        val detail = (detailParser.parse(fixture("detail_real_sanitized.json"), mvId, searchHash)
            as RemoteDataResult.Success).value
        val mp4Sd = requireNotNull(detail.rendition(LiteVideoRenditionRole.Mp4Sd)).hash

        assertEquals(LiteVideoRenditionRole.Mp4Sd, mp4Sd.role)
        assertEquals("117613", mp4Sd.qualifiedMvId)
        assertTrue(LiteVideoProviderRenditionHash::class.java.declaredClasses.none {
            it.simpleName == "DetailQualified"
        })
        assertTrue(LiteVideoRealPrivilegeResponseParser::class.java.declaredMethods
            .filter { it.name == "parse" }
            .none { method -> method.parameterTypes.contains(LiteVideoProviderRenditionHash::class.java) })
        assertTrue(LiteVideoRealSourceResponseParser::class.java.declaredMethods
            .filter { it.name == "parse" }
            .none { method -> method.parameterTypes.contains(LiteVideoProviderRenditionHash::class.java) })

        assertInvalid(parsePrivilege(expectedRole = LiteVideoRenditionRole.MkvSd))
        assertInvalid(parseSource(expectedRole = LiteVideoRenditionRole.MkvSd))
        assertInvalid(parsePrivilege(expectedSearchMvHash = LiteSearchMvHash(
            LiteVideoBackend.LITE,
            "9DC24F0A2633F6E451389549B9C5EE87",
        )))
        assertInvalid(parseSource(expectedSearchMvHash = LiteSearchMvHash(
            LiteVideoBackend.LITE,
            "9DC24F0A2633F6E451389549B9C5EE87",
        )))
    }

    @Test
    fun sourceFiltersUriUserinfoWithoutLosingSafeSiblingOrLeakingCredentials() {
        val real = fixture("source_real_sanitized.json")
        for (url in listOf(
            "http://user@fsmvpc.tx.kugou.com/sanitized/primary.mp4",
            "http://user:password@fsmvpc.tx.kugou.com/sanitized/primary.mp4",
            "http://@fsmvpc.tx.kugou.com/sanitized/primary.mp4",
        )) {
            assertTrue(parseSource(sourceBody = withPrimaryUrl(real, url)) is RemoteDataResult.Success)
        }
        assertInvalid(
            parseSource(
                sourceBody = real
                    .replace("http://fsmvpc.tx.kugou.com/sanitized/primary.mp4", "")
                    .replace(
                        "http://fsmvpc.kugou.com/sanitized/backup.mp4",
                        "http://user:password@fsmvpc.kugou.com/sanitized/backup.mp4",
                    ),
            ),
        )
        assertTrue(
            parseSource(
                sourceBody = real.replace(
                    "http://fsmvpc.kugou.com/sanitized/backup.mp4",
                    "http://backup-user:backup-password@fsmvpc.kugou.com/sanitized/backup.mp4",
                ),
            ) is RemoteDataResult.Success,
        )

        val admitted = (parseSource(sourceBody = real) as RemoteDataResult.Success).value
        val diagnostic = requireNotNull(admitted.primary).toString()
        assertTrue(diagnostic.contains("scheme=http"))
        assertTrue(diagnostic.contains("host=fsmvpc.tx.kugou.com"))
        assertFalse(diagnostic.contains("/sanitized/"))
        assertFalse(diagnostic.contains("@"))
        assertFalse(diagnostic.contains("password"))
    }

    @Test
    fun sourceValidatesExplicitHttpPortsAndPreservesNoPortUrls() {
        val real = fixture("source_real_sanitized.json")

        val noPort = (parseSource(sourceBody = real) as RemoteDataResult.Success).value
        assertEquals(-1, requireNotNull(noPort.primary).port)

        for (port in listOf(1, 80, 443, 65535)) {
            val scheme = if (port == 443) "https" else "http"
            val url = "$scheme://fsmvpc.tx.kugou.com:$port/sanitized/primary.mp4"
            val result = parseSource(sourceBody = withPrimaryUrl(real, url))
            assertTrue("expected port $port to be admitted", result is RemoteDataResult.Success)
            val candidate = (result as RemoteDataResult.Success).value
            assertEquals(port, requireNotNull(candidate.primary).port)
        }

        for (portText in listOf("0", "65536", "-1", "999999999999999999999", "abc", "")) {
            val url = "http://fsmvpc.tx.kugou.com:$portText/sanitized/primary.mp4"
            assertTrue(parseSource(sourceBody = withPrimaryUrl(real, url)) is RemoteDataResult.Success)
        }
        assertTrue(
            parseSource(
                sourceBody = real.replace(
                    "http://fsmvpc.kugou.com/sanitized/backup.mp4",
                    "http://fsmvpc.kugou.com:65536/sanitized/backup.mp4",
                ),
            ) is RemoteDataResult.Success,
        )
    }

    @Test
    fun f02RejectsWrongMvIdWrongSearchHashAndStaleDetailAtBothConsumers() {
        val wrongId = LiteSearchMvId.fromNumber(
            117614,
            LiteVideoBackend.LITE,
            LiteVideoLeafPolicy.SEARCH_ID_PROOF,
        )
        val wrongSearch = LiteSearchMvHash(
            LiteVideoBackend.LITE,
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        )
        assertInvalid(parsePrivilege(expectedMvId = wrongId))
        assertInvalid(parseSource(expectedMvId = wrongId))
        assertInvalid(parsePrivilege(expectedSearchMvHash = wrongSearch))
        assertInvalid(parseSource(expectedSearchMvHash = wrongSearch))

        // Detail from another MvID cannot be rebound to this Search identity.
        val differentMvIdDetail = detailWithField("video_id", "117614")
        assertInvalid(parsePrivilege(detailBody = differentMvIdDetail))
        assertInvalid(parseSource(detailBody = differentMvIdDetail))

        // A stale Detail carrying a different MP4 rendition cannot authorize this
        // real Privilege/Source fixture, even if Search's MKV identifier is unchanged.
        val staleDetail = detailWithField("sd_hash", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
        assertInvalid(parsePrivilege(detailBody = staleDetail))
        assertInvalid(parseSource(detailBody = staleDetail))
    }

    @Test
    fun f02RejectsMkvAsMp4AndMp4SdAsFhdRelabelling() {
        val mkvUsedAsMp4 = detailWithField("sd_hash", searchHash.value)
        assertInvalid(parsePrivilege(detailBody = mkvUsedAsMp4))
        assertInvalid(parseSource(detailBody = mkvUsedAsMp4))

        // Even an explicitly selected different role must use that role's hash
        // from genuine Detail, not the MP4 SD hash found in these responses.
        assertInvalid(parsePrivilege(expectedRole = LiteVideoRenditionRole.Mp4Fhd))
        assertInvalid(parseSource(expectedRole = LiteVideoRenditionRole.Mp4Fhd))
        assertInvalid(parsePrivilege(expectedRole = LiteVideoRenditionRole.MkvSd))
        assertInvalid(parseSource(expectedRole = LiteVideoRenditionRole.MkvSd))

        val alteredSearchMkv = detailWithField(
            "mkv_sd_hash",
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        )
        assertInvalid(parsePrivilege(detailBody = alteredSearchMkv))
        assertInvalid(parseSource(detailBody = alteredSearchMkv))
    }

    @Test
    fun f02RoleFieldAuthorityHasNoReplaceableRegistry() {
        val parserFile = Class.forName(
            "com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealResponseParserKt",
        )
        assertFalse(parserFile.declaredFields.any { it.name == "DETAIL_RENDITIONS" })
        assertTrue(parsePrivilege() is RemoteDataResult.Success)
        assertTrue(parseSource() is RemoteDataResult.Success)
        assertInvalid(parsePrivilege(expectedRole = LiteVideoRenditionRole.Mp4Fhd))
        assertInvalid(parseSource(expectedRole = LiteVideoRenditionRole.Mp4Fhd))
    }

    @Test
    fun f02GenuineFhdEvidenceRemainsFhdAndCannotBeConfusedWithSd() {
        val detail = (detailParser.parse(fixture("detail_real_sanitized.json"), mvId, searchHash)
            as RemoteDataResult.Success).value
        val fhd = requireNotNull(detail.rendition(LiteVideoRenditionRole.Mp4Fhd)).hash
        val sd = requireNotNull(detail.rendition(LiteVideoRenditionRole.Mp4Sd)).hash
        assertEquals("44D0039D26D24F34C9898185C62EE575", fhd.value)
        assertEquals(LiteVideoRenditionRole.Mp4Fhd, fhd.role)
        assertFalse(fhd.sameResource(sd.value))

        // Build independent, internally consistent FHD fixtures without altering Detail.
        val privilege = fixture("privilege_real_sanitized.json").replace(sd.value, fhd.value)
        val source = fixture("source_real_sanitized.json")
            .replace(sd.value.lowercase(), fhd.value.lowercase())
        val fhdPrivilege = parsePrivilege(privilegeBody = privilege, expectedRole = LiteVideoRenditionRole.Mp4Fhd)
        val fhdSource = parseSource(sourceBody = source, expectedRole = LiteVideoRenditionRole.Mp4Fhd)
        assertTrue(fhdPrivilege is RemoteDataResult.Success)
        assertTrue(fhdSource is RemoteDataResult.Success)
        assertEquals(fhd.value, (fhdPrivilege as RemoteDataResult.Success).value.renditionHash.value)
        assertEquals(fhd.value, (fhdSource as RemoteDataResult.Success).value.renditionHash.value)
        assertInvalid(parsePrivilege(privilegeBody = privilege, expectedRole = LiteVideoRenditionRole.Mp4Sd))
        assertInvalid(parseSource(sourceBody = source, expectedRole = LiteVideoRenditionRole.Mp4Sd))
    }

    @Test
    fun f02RejectsArbitraryHashesWrongSourceKeysAndMalformedDetail() {
        val arbitrary = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val forged = LiteVideoProviderRenditionHash(LiteVideoRenditionRole.Mp4Fhd, arbitrary, "117613")
        assertEquals(arbitrary, forged.value)
        // A forgeable data object is no longer an admission token: neither
        // consumer has a bytecode-visible parse overload that accepts it.
        for (klass in listOf(
            LiteVideoRealPrivilegeResponseParser::class.java,
            LiteVideoRealSourceResponseParser::class.java,
        )) {
            assertFalse(klass.methods.filter { it.name == "parse" }.any {
                method -> method.parameterTypes.any { it == LiteVideoProviderRenditionHash::class.java }
            })
        }

        val sourceRoot = JsonParser.parseString(fixture("source_real_sanitized.json")).asJsonObject
        val realHash = realMp4SdHash().value.lowercase()
        val sourceData = sourceRoot.getAsJsonObject("data")
        val entry = requireNotNull(sourceData.remove(realHash))
        sourceData.add(arbitrary.lowercase(), entry)
        val sourcePrivileges = sourceRoot.getAsJsonObject("privileges")
        val privilege = requireNotNull(sourcePrivileges.remove(realHash))
        sourcePrivileges.add(arbitrary.lowercase(), privilege)
        assertInvalid(parseSource(sourceBody = sourceRoot.toString()))

        for (badDetail in listOf(
            "{}",
            "not-json",
            "[]",
            """{"error_code":0,"status":1,"data":[]}""",
            detailWithField("sd_hash", "not-a-32-hex-hash"),
        )) {
            assertInvalid(parsePrivilege(detailBody = badDetail))
            assertInvalid(parseSource(detailBody = badDetail))
        }
        assertInvalid(parsePrivilege(detailBody = detailWithField("sd_hash", arbitrary)))
        assertInvalid(parseSource(detailBody = detailWithField("sd_hash", arbitrary)))
    }

    @Test
    fun mixedCandidateResponsesKeepEachValidUriAndDeduplicateForBothProfiles() {
        val acceptedPrivilege = (parsePrivilege() as RemoteDataResult.Success).value
        for (original in listOf(false, true)) {
            val template = fixture(if (original) "source_original_529_anonymous_sanitized.json" else "source_real_sanitized.json")
            val urlKey = if (original) "url" else "downurl"
            fun parse(primary: String?, backups: String): RemoteDataResult<LiteVideoProviderSourceCandidate> {
                val root = JsonParser.parseString(template).asJsonObject
                val row = if (original) root else root.getAsJsonObject("data").entrySet().single().value.asJsonObject
                if (primary == null) row.remove(urlKey) else row.addProperty(urlKey, primary)
                row.add("backupdownurl", JsonParser.parseString(backups))
                return sourceParser.parse(root.toString(), fixture("detail_real_sanitized.json"), mvId, searchHash,
                    LiteVideoRenditionRole.Mp4Sd,
                    if (original) LiteVideoSourceResponseProfile.ORIGINAL_LITE_529_ANONYMOUS_FOREGROUND else LiteVideoSourceResponseProfile.R6_REGISTERED_SOURCE,
                    acceptedPrivilege)
            }
            val primary = "https://fsmvpc.tx.kugou.com/media%2Fstream?signature=a%2Bb&expires=123"
            val backup = "https://fsmvpc.kugou.com/stream"
            val mixed = parse(primary, "[null,{},42,\"\",\"file:///bad\",\"$backup\",\"$backup\",\"$primary\"]") as RemoteDataResult.Success
            assertEquals(primary, mixed.value.primary!!.uri.toASCIIString())
            assertEquals(listOf(backup), mixed.value.backups.map { it.uri.toASCIIString() })
            for (badPrimary in listOf(null, "file:///bad", "bad uri")) {
                val result = parse(badPrimary, "[\"$backup\",\"https://fsmvandroid.kugou.com/other\"]") as RemoteDataResult.Success
                assertEquals(2, result.value.backups.size)
            }
            assertInvalid(parse("file:///bad", "[null,{},\"\",\"bad uri\"]"))
        }
    }

    @Test
    fun malformedUnselectedRolesAndMissingMkvDoNotPoisonSelectedMp4() {
        for (key in listOf("sd_hash_265", "mkv_sd_hash", "mkv_qhd_filesize")) {
            val root = JsonParser.parseString(fixture("detail_real_sanitized.json")).asJsonObject
            root.getAsJsonArray("data")[0].asJsonObject.add(key, JsonParser.parseString("{}"))
            assertTrue(parsePrivilege(detailBody = root.toString()) is RemoteDataResult.Success)
            assertTrue(parseSource(detailBody = root.toString()) is RemoteDataResult.Success)
        }
        val root = JsonParser.parseString(fixture("detail_real_sanitized.json")).asJsonObject
        root.getAsJsonArray("data")[0].asJsonObject.remove("mkv_sd_hash")
        assertTrue(parsePrivilege(detailBody = root.toString()) is RemoteDataResult.Success)
        assertTrue(parseSource(detailBody = root.toString()) is RemoteDataResult.Success)
    }

    private fun detailWithField(key: String, value: String): String {
        val root = JsonParser.parseString(fixture("detail_real_sanitized.json")).asJsonObject
        root.getAsJsonArray("data")[0].asJsonObject.addProperty(key, value)
        return root.toString()
    }

    private fun realMp4SdHash(): LiteVideoProviderRenditionHash {
        val detail = (detailParser.parse(fixture("detail_real_sanitized.json"), mvId, searchHash)
            as RemoteDataResult.Success).value
        return requireNotNull(detail.rendition(LiteVideoRenditionRole.Mp4Sd)).hash
    }

    private fun detailWithMp4SdHash(value: String): String =
        fixture("detail_real_sanitized.json").replace(
            "9DC24F0A2633F6E451389549B9C5EE87",
            value,
        )

    private fun parsePrivilege(
        privilegeBody: String = fixture("privilege_real_sanitized.json"),
        detailBody: String = fixture("detail_real_sanitized.json"),
        expectedMvId: LiteSearchMvId = mvId,
        expectedSearchMvHash: LiteSearchMvHash = searchHash,
        expectedRole: LiteVideoRenditionRole = LiteVideoRenditionRole.Mp4Sd,
    ): RemoteDataResult<LiteVideoProviderPrivilegeEvidence> =
        privilegeParser.parse(
            privilegeBody,
            detailBody,
            expectedMvId,
            expectedSearchMvHash,
            expectedRole,
        )

    private fun parseSource(
        sourceBody: String = fixture("source_real_sanitized.json"),
        detailBody: String = fixture("detail_real_sanitized.json"),
        expectedMvId: LiteSearchMvId = mvId,
        expectedSearchMvHash: LiteSearchMvHash = searchHash,
        expectedRole: LiteVideoRenditionRole = LiteVideoRenditionRole.Mp4Sd,
    ): RemoteDataResult<LiteVideoProviderSourceCandidate> =
        sourceParser.parse(
            sourceBody,
            detailBody,
            expectedMvId,
            expectedSearchMvHash,
            expectedRole,
        )

    private fun withPrimaryUrl(body: String, url: String): String =
        body.replace(
            "http://fsmvpc.tx.kugou.com/sanitized/primary.mp4",
            url,
        )

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/kugou/lite-mv/$name")).readText()

    private fun assertInvalid(result: RemoteDataResult<*>) {
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), result)
    }
}
