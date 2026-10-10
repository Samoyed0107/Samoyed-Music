package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.AuthPlatformFlavor
import com.wenking.samoyedmusic.data.remote.kugou.auth.AuthPlatformProfile
import com.wenking.samoyedmusic.data.remote.kugou.auth.kugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouRequestProfileTest {
    @Test
    fun acceptedLiteSearchProfile_isEndpointScopedAndDoesNotMutateOtherLiteProfiles() {
        val search = KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520
        val recognition = KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440

        assertEquals(KugouBackend.LITE, search.id.backend)
        assertEquals(KugouEndpointFamily.SEARCH_SONGS, search.id.endpointFamily)
        assertEquals("accepted-lite-search-3116-11520-r1", search.id.contractRevision)
        assertEquals("3116", search.appId)
        assertEquals("11520", search.clientVersion)
        assertEquals(KugouSigningProfile.LITE_ANDROID, search.signingProfile)
        assertEquals("11440", recognition.clientVersion)
        assertNotEquals(search.id, recognition.id)
    }

    @Test
    fun catalog_modelsDistinctImmutableRecipes_withoutFlatteningEndpointFamilies() {
        val main = KugouRequestProfiles.STANDARD_MAIN_1005_20489
        val source = KugouRequestProfiles.STANDARD_SOURCE_1005_11430
        val membership = KugouRequestProfiles.STANDARD_ACCOUNT_MEMBERSHIP_1005_20829
        val accountWrite = KugouRequestProfiles.STANDARD_ACCOUNT_WRITE_1005_20809
        val legacyRecognition = KugouRequestProfiles.LEGACY_RECOGNITION_LITE_3116_11350
        val acceptedLiteRecognition = KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440
        val acceptedStandardRecognition = KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489

        assertEquals(setOf(KugouBackend.STANDARD, KugouBackend.LITE), KugouBackend.entries.toSet())
        assertEquals(KugouBackend.STANDARD, main.id.backend)
        assertEquals(KugouEndpointFamily.MAIN, main.id.endpointFamily)
        assertEquals("standard-main-1005-20489-r1", main.id.contractRevision)
        assertEquals("1005", main.appId)
        assertEquals("20489", main.clientVersion)
        assertEquals(KugouSigningProfile.STANDARD_ANDROID, main.signingProfile)

        assertEquals(KugouBackend.STANDARD, source.id.backend)
        assertEquals(KugouEndpointFamily.PLAYBACK_SOURCE, source.id.endpointFamily)
        assertEquals("1005", source.appId)
        assertEquals("11430", source.clientVersion)
        assertNotEquals(main.id, source.id)

        assertEquals(KugouEndpointFamily.ACCOUNT_MEMBERSHIP, membership.id.endpointFamily)
        assertEquals("1005", membership.appId)
        assertEquals("20829", membership.clientVersion)
        assertEquals(KugouEndpointFamily.ACCOUNT_WRITE, accountWrite.id.endpointFamily)
        assertEquals("1005", accountWrite.appId)
        assertEquals("20809", accountWrite.clientVersion)

        assertEquals(KugouBackend.LITE, legacyRecognition.id.backend)
        assertEquals(KugouEndpointFamily.RECOGNITION, legacyRecognition.id.endpointFamily)
        assertEquals("3116", legacyRecognition.appId)
        assertEquals("11350", legacyRecognition.clientVersion)
        assertEquals(KugouSigningProfile.LITE_ANDROID, legacyRecognition.signingProfile)

        assertEquals(KugouBackend.LITE, acceptedLiteRecognition.id.backend)
        assertEquals("3116", acceptedLiteRecognition.appId)
        assertEquals("11440", acceptedLiteRecognition.clientVersion)
        assertEquals(KugouSigningProfile.LITE_ANDROID, acceptedLiteRecognition.signingProfile)
        assertNotEquals(legacyRecognition.id, acceptedLiteRecognition.id)

        assertEquals(KugouBackend.STANDARD, acceptedStandardRecognition.id.backend)
        assertEquals("1005", acceptedStandardRecognition.appId)
        assertEquals("20489", acceptedStandardRecognition.clientVersion)
        assertEquals(KugouSigningProfile.STANDARD_ANDROID, acceptedStandardRecognition.signingProfile)
        assertNotEquals(main.id, acceptedStandardRecognition.id)
    }

    @Test
    fun legacyConstantsAndSigner_projectFromStandardProfiles_withoutChangingBytes() {
        val main = KugouRequestProfiles.STANDARD_MAIN_1005_20489
        val source = KugouRequestProfiles.STANDARD_SOURCE_1005_11430
        val parameters = linkedMapOf("z" to "last", "a" to "raw value +&/=?")
        val body = "{\"body\":\"x+y&z\"}"

        assertEquals(main.appId, KUGOU_APP_ID)
        assertEquals(main.clientVersion, KUGOU_CLIENT_VERSION)
        assertEquals(source.clientVersion, KUGOU_SOURCE_CLIENT_VERSION)
        assertEquals("2a0618bd1484556988f7a801f3a86232", main.sign(parameters, body))
        assertEquals(main.sign(parameters, body), standardAndroidSignature(parameters, body))
        assertEquals(main.sign(parameters, body), KugouRequestSigner.sign(parameters, body))
    }

    @Test
    fun currentSearchAndSourceRequests_remainByteEquivalentToFrozenFixtures() {
        val search = KugouSearchRequestFactory(
            context = KugouAnonymousContext(mid = "123456789"),
            clockSeconds = { 1_760_000_000L },
        ).create("A&B / C? #")
        val source = KugouSourceRequestFactory(
            context = KugouAnonymousContext(mid = "0123456789abcdef0123456789abcdef"),
            clockSeconds = { 1_760_000_000L },
        ).create("e255c7511aed08294d531664b0be6805", AudioQuality.HighQuality)

        assertEquals("1005", search.url.queryParameter("appid"))
        assertEquals("20489", search.url.queryParameter("clientver"))
        assertEquals("4d2a7b3cb3838b5aacac7f210f0ca6f1", search.url.queryParameter("signature"))

        assertEquals("1005", source.url.queryParameter("appid"))
        assertEquals("11430", source.url.queryParameter("clientver"))
        assertEquals("11430", source.url.queryParameter("version"))
        assertEquals("55352db9dc682ac72a914630649287fe", source.url.queryParameter("signature"))
    }

    @Test
    fun acceptedStandardRecognitionProfile_isNowTheProductionWire_whileLiteRemainsInactive() {
        val body = byteArrayOf(0, 1, 2, 0xff.toByte())
        val request = KugouRecognitionProtocol(
            context = KugouAnonymousContext(mid = "mid-1", uuid = "uuid-1", dfid = "-", userId = "0"),
            clockSeconds = { 1_700_000_000L },
        ).createRequest("fpid-1", body)

        assertEquals("1005", request.url.queryParameter("appid"))
        assertEquals("20489", request.url.queryParameter("clientver"))
        assertEquals("0", request.url.queryParameter("useid"))
        assertEquals("1", request.url.queryParameter("multi_result"))
        assertFalse(request.url.queryParameterNames.contains("userid"))
        assertFalse(request.url.queryParameterNames.contains("token"))
        assertFalse(request.url.queryParameterNames.contains("x-router"))

        assertEquals("11440", KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440.clientVersion)
        assertEquals("20489", KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.clientVersion)
        assertEquals(
            KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.clientVersion,
            request.url.queryParameter("clientver"),
        )
        assertTrue(request.url.queryParameter("clientver") != KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440.clientVersion)
    }

    @Test
    fun authPlatformFlavor_hasTypedBackendBridge_withoutChangingStandardGate() {
        assertEquals(KugouBackend.STANDARD, AuthPlatformFlavor.StandardAndroid.kugouBackend)
        assertEquals(KugouBackend.LITE, AuthPlatformFlavor.LiteAndroid.kugouBackend)

        val profile = AuthPlatformProfile.repositoryStandardEvidenceBacked()
        assertEquals(KugouBackend.STANDARD, profile.kugouBackend)
        assertEquals(KugouRequestProfiles.STANDARD_MAIN_1005_20489.appId, profile.appId)
        assertEquals(KugouRequestProfiles.STANDARD_MAIN_1005_20489.clientVersion, profile.clientVersion)
        assertTrue(profile.isProviderWireAccepted)
    }
}
