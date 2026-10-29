package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteDownloadAuthenticatedPolicyTest {
    private val device = InstallDeviceIdentity(
        "lite-download-install",
        "provider-seed-not-used",
        "281949768489412648962353822266799178366",
        "lite-download-uuid",
        "standard-code-not-used",
        "lite-download-dfid",
    )
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 9,
    )
    private val factory = KugouLiteVipWireFactory { 1_700_000_000L }

    @Test
    fun downloadPrivilegeWireIsSelectedQualityRelateZeroWithoutPlaybackProbeFields() {
        val prepared = factory.prepare(
            liteDownloadPrivilegeRequest(HQ, "444", AudioQuality.HighQuality),
            credential,
            device,
        )
        val body = JsonParser.parseString(prepared.bodyText()).asJsonObject

        assertEquals("download", body["behavior"].asString)
        assertEquals(0, body["relate"].asInt)
        assertEquals(listOf("320"), body.getAsJsonArray("qualities").map { it.asString })
        assertEquals(1, body.getAsJsonArray("resource").size())
        val resource = body.getAsJsonArray("resource")[0].asJsonObject
        assertEquals(HQ, resource["hash"].asString)
        assertEquals(444L, resource["album_id"].asLong)
        assertFalse(body.has("need_hash_offset"))
        assertFalse(body.has("support_verify"))
        assertFalse(body.has("need_ogg"))
    }

    @Test
    fun minimalNativeMissingOptionalAlbumIdMustNotBecomeZeroSentinel() {
        val prepared = factory.prepare(
            liteDownloadPrivilegeRequest(HQ, null, AudioQuality.HighQuality),
            credential,
            device,
        )
        val resource = JsonParser.parseString(prepared.bodyText())
            .asJsonObject
            .getAsJsonArray("resource")[0]
            .asJsonObject

        assertFalse(
            "R6 section 36 requires absent optional AlbumID to remain absent; actual resource=$resource",
            resource.has("album_id"),
        )
    }

    @Test
    fun downloadSourceWireBindsExactHashQualityAndAlbumAudioWithoutPlaybackOnlyDefaults() {
        val prepared = factory.prepare(
            liteDownloadSourceRequest(
                LiteDownloadSourceLogical(
                    albumAudioId = "222",
                    albumId = "444",
                    fileHash = HI,
                    quality = AudioQuality.HiRes,
                    vipType = 7,
                ),
            ),
            credential,
            device,
        )
        val query = prepared.url.queryParameterNames.associateWith { name ->
            requireNotNull(prepared.url.queryParameter(name))
        }

        assertEquals("download", query["behavior"])
        assertEquals(HI, query["hash"])
        assertEquals("high", query["quality"])
        assertEquals("222", query["album_audio_id"])
        assertEquals("444", query["album_id"])
        assertEquals("7", query["vipType"])
        assertEquals("1", query["vipdl"])
        assertFalse(query.containsKey("IsFreePart"))
        assertFalse(query.containsKey("need_ogg"))
        assertFalse(query.containsKey("ptype"))
        assertFalse(query.containsKey("auth"))
        assertFalse(query.containsKey("ticket"))
        assertFalse(query.containsKey("module_id"))
        assertTrue(query.containsKey("signature"))
    }

    @Test
    fun minimalNativeSourceWireMustNotReinsertZeroAlbumId() {
        val logical = liteDownloadSourceRequest(
            LiteDownloadSourceLogical(
                albumAudioId = "222",
                albumId = null,
                fileHash = HI,
                quality = AudioQuality.HiRes,
                vipType = 7,
            ),
        )
        assertFalse(logical.query.containsKey("album_id"))

        val prepared = factory.prepare(logical, credential, device)
        val query = prepared.url.queryParameterNames.associateWith { name ->
            requireNotNull(prepared.url.queryParameter(name))
        }
        assertFalse(
            "R6 section 36 requires absent optional AlbumID to remain absent from source wire",
            query.containsKey("album_id"),
        )

        val signedParameters = query.filterKeys { it != "signature" }
        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(signedParameters), query["signature"])
        assertNotEquals(
            "Signature must use the actual parameter set without an album_id=0 sentinel",
            KugouSigningProfile.LITE_ANDROID.sign(signedParameters + ("album_id" to "0")),
            query["signature"],
        )
    }

    @Test
    fun zeroNegativeAndMalformedAlbumIdsRemainRejected() {
        listOf("0", "-1", "bad").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                liteDownloadPrivilegeRequest(HQ, invalid, AudioQuality.HighQuality)
            }
            assertThrows(IllegalArgumentException::class.java) {
                LiteDownloadSourceLogical(
                    albumAudioId = "222",
                    albumId = invalid,
                    fileHash = HI,
                    quality = AudioQuality.HiRes,
                    vipType = 7,
                )
            }
        }
    }

    private fun okhttp3.Request.bodyText(): String {
        val buffer = Buffer()
        requireNotNull(body).writeTo(buffer)
        return buffer.readUtf8()
    }

    private companion object {
        const val HQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val HI = "dddddddddddddddddddddddddddddddd"
    }
}
