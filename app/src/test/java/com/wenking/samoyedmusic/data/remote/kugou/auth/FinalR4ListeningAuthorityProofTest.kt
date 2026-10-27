package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.rank.*
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankProtocol
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

/** Independent offline acceptance proof; all credentials are synthetic. */
class FinalR4ListeningAuthorityProofTest {
    @Test fun rawRsaProofAndSignatureAgreeWithIndependentArithmeticForBothPeriods() {
        val credential = AccountCredentialEnvelope(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "123"),
            token = "synthetic-r4-token", protocolProfile = LITE_CREDENTIAL_PROFILE, credentialVersion = 1)
        val device = InstallDeviceIdentity("r4-install", "r4-seed", "123456", "r4-uuid", "lite", "r4-dfid")
        val factory = KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_000L })
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
        ))) as RSAPublicKey
        val plaintext = "{\"clienttime\":1700000000,\"token\":\"synthetic-r4-token\"}".toByteArray(Charsets.UTF_8)
        val block = plaintext + ByteArray(128 - plaintext.size)
        val expected = BigInteger(1, block).modPow(key.publicExponent, key.modulus).toString(16).padStart(256, '0').uppercase()
        for (period in ListeningRankPeriod.entries) {
            val request = factory.listeningRankRead(KugouListeningRankProtocol.request(period, KugouBackend.LITE), credential, device)
            val text = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val body = JsonParser.parseString(text).asJsonObject
            assertEquals(expected, body["p"].asString)
            assertEquals(period.listType, body["list_type"].asInt)
            assertEquals(setOf("userid", "t_userid", "p", "area_code", "list_type", "cover", "concept"), body.keySet())
            assertEquals(setOf("dfid", "appid", "mid", "uuid", "clientver", "clienttime", "plat", "signature"), request.url.queryParameterNames)
            val fields = request.url.queryParameterNames.filter { it != "signature" }.sorted()
                .joinToString("") { it + "=" + request.url.queryParameter(it) }
            val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
            val signature = MessageDigest.getInstance("MD5").digest((salt + fields + text + salt).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            assertEquals(signature, request.url.queryParameter("signature"))
        }
    }

    @Test fun narrowAuthorityRequiresBothNamespaceFieldsEvenWithSameNumericUid() {
        val standard = context(KugouSessionNamespace.STANDARD)
        val lite = context(KugouSessionNamespace.LITE)
        assertSame(lite, accountListeningRankReadAuthorityOrNull(KugouBackend.LITE, lite))
        assertNull(accountListeningRankReadAuthorityOrNull(KugouBackend.LITE, standard))
        assertNull(accountListeningRankReadAuthorityOrNull(KugouBackend.STANDARD, lite))
        assertNull(accountListeningRankReadAuthorityOrNull(KugouBackend.LITE, lite.copy(sessionGeneration = standard.sessionGeneration)))
        assertNull(accountListeningRankReadAuthorityOrNull(KugouBackend.STANDARD, standard.copy(sessionGeneration = lite.sessionGeneration)))
        assertFalse(accountPrivateAuthorityAvailable(KugouBackend.LITE))
        assertNull(accountPrivateAuthorityOrNull(KugouBackend.LITE, lite))
    }

    @Test fun sameUidBackendSwitchHidesLoadingErrorAndLateResults() = runBlocking {
        val standard = context(KugouSessionNamespace.STANDARD)
        val lite = context(KugouSessionNamespace.LITE)
        var current: AuthenticatedRequestContext? = standard
        val pending = mutableListOf<CompletableDeferred<ListeningRankLoadResult>>()
        val owner = ListeningRankStateOwner(ListeningRankRepository { _, _ ->
            CompletableDeferred<ListeningRankLoadResult>().also(pending::add).await()
        }, { current }, this)
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        current = lite
        assertEquals(ListeningRankState.Idle, owner.stateFor(lite))
        owner.refreshAuthBinding()
        owner.load(ListeningRankPeriod.Cumulative)
        yield()
        pending[0].complete(ListeningRankLoadResult.Success(snapshot(standard, ListeningRankPeriod.RecentWeek)))
        yield()
        assertEquals(ListeningRankState.Loading(ListeningRankPeriod.Cumulative), owner.stateFor(lite))
        pending[1].complete(ListeningRankLoadResult.Failure(com.wenking.samoyedmusic.core.remote.RemoteDataError.Network))
        yield()
        assertTrue(owner.stateFor(lite) is ListeningRankState.Error)
        current = standard
        assertEquals(ListeningRankState.Idle, owner.stateFor(standard))
        current = null
        assertEquals(ListeningRankState.LoginRequired, owner.stateFor(null))
        owner.close()
    }

    private fun context(namespace: KugouSessionNamespace) = AuthenticatedRequestContext(
        AccountIdentity(AccountProvider.KUGOU, "123"), SessionGeneration(7, namespace), AccountProvider.KUGOU,
        AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
        AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") }, namespace)
    private fun snapshot(context: AuthenticatedRequestContext, period: ListeningRankPeriod) =
        ListeningRankSnapshot(context.accountIdentity, context.sessionGeneration, period, emptyList(), null, null)
}
