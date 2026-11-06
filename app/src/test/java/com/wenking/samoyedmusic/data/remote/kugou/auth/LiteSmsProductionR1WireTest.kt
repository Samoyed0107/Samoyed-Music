package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import okio.Buffer
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteSmsProductionR1WireTest {
    private val phone = MainlandChinaPhone.parse("13800138000")!!
    private val device = InstallDeviceIdentity(
        installationId = "sms-r1-install",
        providerSeed = "sms-r1-seed",
        mid = "281949768489412648962353822266799178366",
        uuid = "must-not-project-standard-uuid",
        deviceCode = "lite",
        dfid = null,
    )

    @Test
    fun send_usesAcceptedV8Lite11590ExactSignedBody() {
        val factory = fixedFactory(ArrayDeque(listOf(1_700_000_000_000L)))
        val request = factory.sendSmsCode(phone, device)
        val body = request.bodyText()
        val json = JsonParser.parseString(body).asJsonObject

        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v8/send_mobile_code", request.url.encodedPath)
        assertEquals("loginservice.kugou.com", request.header("X-Router"))
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11590", request.url.queryParameter("clientver"))
        assertEquals(device.mid, request.url.queryParameter("mid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("138*****000", json["mobile"].asString)
        assertEquals("1", json["plat"].asString)
        assertEquals(5, json["businessid"].asInt)
        assertFalse(body.contains(phone.digits))
        assertTrue(json["pk"].asString.matches(Regex("[0-9A-F]{256}")))
        assertNotNull(request.url.queryParameter("signature"))
        assertEquals(expectedSignature(request, body), request.url.queryParameter("signature"))
    }

    @Test
    fun verify_usesAcceptedV7ClocksFingerprintAndExactSignedBody() {
        val clocks = ArrayDeque(listOf(1_700_000_000_000L, 1_700_000_000_101L, 1_700_000_000_102L, 1_700_000_000_103L))
        val factory = fixedFactory(clocks)
        val prepared = factory.loginBySms(phone, "123456", device)
        val request = prepared.request
        val body = request.bodyText()
        val json = JsonParser.parseString(body).asJsonObject

        assertEquals("https", request.url.scheme)
        assertEquals("loginserviceretry.kugou.com", request.url.host)
        assertEquals("/v7/login_by_verifycode", request.url.encodedPath)
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11590", request.url.queryParameter("clientver"))
        assertEquals("Android14-1070-11590-201-0-LOGIN-wifi", request.header("User-Agent"))
        assertEquals("1", request.header("SUPPORT-CALM"))
        assertEquals("138*****000", json["mobile"].asString)
        assertEquals(1, json["support_multi"].asInt)
        assertEquals("OPD2101", json["dev"].asString)
        assertEquals("257ad25", json["gitversion"].asString)
        assertFalse(body.contains(phone.digits))
        assertFalse(body.contains("123456"))
        assertEquals(
            "4032af8d61035123906e58e067140cc5|0f607264fc6318a92b9e13c65db7cd3c|02:00:00:00:00:00|OPD2101|1700000000102",
            decryptT2(json["t2"].asString),
        )
        assertEquals(expectedSignature(request, body), request.url.queryParameter("signature"))
        assertEquals("0011223344556677", prepared.responseDecryptSeed)
    }

    private fun fixedFactory(clocks: ArrayDeque<Long>) = KugouLiteAuthRequestFactory(
        clockMillis = { clocks.removeFirst() },
        responseSeed = { "0011223344556677" },
        machineModel = { "OPD2101" },
        originAndroidId = { "0123456789abcdef" },
        loginUserAgent = { "Android14-1070-11590-201-0-LOGIN-wifi" },
    )

    private fun expectedSignature(request: okhttp3.Request, body: String): String {
        val query = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { request.url.queryParameter(it).orEmpty() }
        val material = query.toSortedMap().entries.joinToString("") { (key, value) -> "$key=$value" }
        return md5("$APP_KEY$material$body$APP_KEY")
    }

    private fun decryptT2(cipherHex: String): String {
        val encrypted = cipherHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec("fd14b35e3f81af3817a20ae7adae7020".toByteArray(StandardCharsets.US_ASCII), "AES"),
                IvParameterSpec("17a20ae7adae7020".toByteArray(StandardCharsets.US_ASCII)),
            )
            doFinal(encrypted).toString(StandardCharsets.UTF_8)
        }
    }

    private fun md5(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
        .toByteString()
        .hex()

    private fun okhttp3.Request.bodyText(): String = Buffer().also { requireNotNull(body).writeTo(it) }.readUtf8()

    private companion object {
        const val APP_KEY = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    }
}
