package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteVipWireFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_CREDENTIAL_PROFILE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteDownloadSourceLogical
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteDownloadSourceRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankProtocol
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.providerNativeDownloadCandidate
import com.wenking.samoyedmusic.feature.listeningrank.providerListeningRankQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Restored R6-DL-01 compiled counterexamples only. All provider execution is local deterministic
 * fixture work; source-wire coverage constructs an OkHttp request but never sends it.
 */
class R6MinimalNativeD1Test {
    private val base = "a".repeat(32)
    private val high = "b".repeat(32)

    private fun fixture(): Pair<LiteAlbumDownloadCandidate, Pair<KugouLiteDownloadAuthority, MutableList<AuthenticatedRequest>>> {
        val calls = mutableListOf<AuthenticatedRequest>()
        val context = AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            SessionGeneration(7, KugouSessionNamespace.LITE),
            AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            AuthenticatedRequestExecutor { request ->
                calls += request
                when (request.purpose) {
                    LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> {
                        val body = JsonParser.parseString(request.body).asJsonObject
                        val resource = body.getAsJsonArray("resource")[0].asJsonObject
                        assertEquals(base, resource["hash"].asString)
                        assertFalse(resource.has("album_id"))
                        val tier = body.getAsJsonArray("qualities")[0].asString
                        val level = when (tier) {
                            "128" -> 2
                            "320" -> 4
                            "flac" -> 5
                            "high" -> 6
                            else -> error("Unknown tier")
                        }
                        val hash = if (tier == "128") base else high
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"error_code":0,"data":[{"quality":"$tier","level":$level,"hash":"$hash","status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}""",
                        )
                    }

                    LITE_DOWNLOAD_SOURCE_PURPOSE -> {
                        assertEquals("222", request.query["album_audio_id"])
                        assertFalse(request.query.containsKey("album_id"))
                        val tier = requireNotNull(request.query["quality"])
                        val hash = requireNotNull(request.query["hash"])
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/r6-fixture.mp3"],"hash":"$hash","std_hash":"$base","extName":"mp3","q":"$tier","timeLength":210,"bitRate":320000,"fileSize":123456}""",
                        )
                    }

                    else -> error("Sparse native flow must not fabricate canonical hydration: ${request.purpose}")
                }
            },
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val raw =
            """{"status":1,"error_code":0,"data":{"list_type":0,"listen_total":1,"lists":[{"album_audio_id":222,"hash_128":"$base","name":"Track","singername":"Artist"}]}}"""
        val parsed = KugouListeningRankProtocol().parse(raw, context, ListeningRankPeriod.RecentWeek)
        val row = (parsed as com.wenking.samoyedmusic.core.remote.RemoteDataResult.Success).value.entries.single()
        val entry = providerListeningRankQueue(listOf(row)).single()
        assertNull(entry.song)
        val candidate = requireNotNull(providerNativeDownloadCandidate(entry))
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entry.remoteBinding!!.provenance)
        assertNull(candidate.identity.audioId)
        assertNull(candidate.identity.albumId)
        val authority = KugouLiteDownloadAuthority(
            availability = { ProductionMediaAuthAvailability.Available(context) },
            isCurrent = { it == context },
        )
        return candidate to (authority to calls)
    }

    @Test
    fun minimalNativeMissingOptionalAlbumIdMustNotBecomeZeroSentinel() = runBlocking {
        val (candidate, pair) = fixture()
        assertNull(candidate.identity.albumId)

        pair.first.prepareNativeAlbum(candidate, AudioQuality.HighQuality)

        val privilege = pair.second.single { it.purpose == LITE_DOWNLOAD_PRIVILEGE_PURPOSE }
        val resource = JsonParser.parseString(privilege.body)
            .asJsonObject
            .getAsJsonArray("resource")[0]
            .asJsonObject
        assertFalse(
            "R6 section 36 requires absent optional AlbumID to remain absent; actual resource=$resource",
            resource.has("album_id"),
        )
    }

    @Test
    fun minimalNativeSourceWireMustNotReinsertZeroAlbumId() {
        val logical = liteDownloadSourceRequest(
            LiteDownloadSourceLogical(
                albumAudioId = "222",
                albumId = null,
                fileHash = high,
                quality = AudioQuality.HighQuality,
                vipType = 0,
            ),
        )
        assertFalse(logical.query.containsKey("album_id"))

        val credential = AccountCredentialEnvelope(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            token = "synthetic-lite-token",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 9,
        )
        val device = InstallDeviceIdentity(
            "r6-install",
            "unused-seed",
            "281949768489412648962353822266799178366",
            "r6-uuid",
            "unused-standard-code",
            "r6-dfid",
        )
        val prepared = KugouLiteVipWireFactory { 1_700_000_000L }.prepare(logical, credential, device)
        val query = prepared.url.queryParameterNames.associateWith { name ->
            requireNotNull(prepared.url.queryParameter(name))
        }

        assertFalse(query.containsKey("album_id"))
        val signedParameters = query.filterKeys { it != "signature" }
        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(signedParameters), query["signature"])
        assertNotEquals(
            KugouSigningProfile.LITE_ANDROID.sign(signedParameters + ("album_id" to "0")),
            query["signature"],
        )
    }
}
