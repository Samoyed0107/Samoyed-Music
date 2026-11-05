package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.nio.charset.StandardCharsets
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouCloudWriteAuthenticatedPolicyTest {
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "credential-token",
        credentialVersion = 7,
    )
    private val device = InstallDeviceIdentity(
        installationId = "install-1",
        providerSeed = "seed-1",
        mid = "authority-mid",
        uuid = "authority-uuid",
        deviceCode = "android-test",
        dfid = "authority-dfid",
    )

    @Test
    fun productionRegistry_keepsCloudAndEvidenceCompleteAccountPurposes() {
        val keys = productionAuthenticatedRequestPolicies().keys.map(AuthenticatedRequestPurpose::value).toSet()

        val expected = setOf(
                "cloud-read",
                "cloud-capacity",
                "cloud-source-resolve",
                "cloud-write-upload-auth",
                "cloud-write-upload-initiate",
                "cloud-write-upload-part",
                "cloud-write-upload-complete",
                "cloud-write-add-files",
                "cloud-write-delete",
                "profile-read",
                "listening-rank-read",
                "account-read",
                "purchased-read",
                "account-write-cloudlist-add-list",
                "account-write-cloudlist-add-songs",
                "account-write-cloudlist-delete-songs",
                "account-write-cloudlist-delete-list",
                "account-write-cloudlist-modify-list-v4-rename",
                "artist-follow-exact-read",
                "artist-follow-list-read",
                "mv-collect-read",
                "tracker-source",
                "audio-identity",
                "standard-download-privilege",
                "standard-mv-privilege-play",
                "standard-mv-privilege-download",
            ) + if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
                setOf(
                    "artist-follow-singer",
                    "artist-unfollow-singer",
                    "mv-collect",
                    "mv-cancel-collect",
                )
            } else {
                emptySet()
            }
        assertEquals(
            expected,
            keys,
        )
        assertFalse(keys.any { it.contains("lite", ignoreCase = true) })
    }

    @Test
    fun uploadAuth_buildsEvidenceBackedStandardAndroidWire_andOwnsCredentialDeviceFields() {
        val policy = KugouCloudWriteUploadAuthPolicy(clockSeconds = { 1_700_000_000L })
        val prepared = policy.prepare(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = CLOUD_WRITE_UPLOAD_AUTH_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_AUTH_URL,
                method = "GET",
                query = mapOf("filename" to "ABCDEF0123456789ABCDEF0123456789"),
            ),
            credential,
            device,
        )

        val provider = prepared.request
        assertEquals("GET", provider.method)
        assertEquals("https", provider.url.scheme)
        assertEquals("gateway.kugou.com", provider.url.host)
        assertEquals("/bsstrackercdngz/v1/upload/auth", provider.url.encodedPath)
        assertEquals("musicclound", provider.url.queryParameter("bucket"))
        assertEquals("abcdef0123456789abcdef0123456789", provider.url.queryParameter("filename"))
        assertEquals("POST", provider.url.queryParameter("method"))
        assertEquals("1", provider.url.queryParameter("loginType"))
        assertEquals("b098e89c30103216e0b440ef3036e380", provider.url.queryParameter("buVerifyCode"))
        assertEquals("1", provider.url.queryParameter("extranet"))
        assertEquals("42", provider.url.queryParameter("userid"))
        assertEquals("credential-token", provider.url.queryParameter("token"))
        assertEquals(KUGOU_CLIENT_VERSION, provider.url.queryParameter("version"))
        assertEquals("authority-dfid", provider.url.queryParameter("dfid"))
        assertEquals("authority-mid", provider.url.queryParameter("mid"))
        assertEquals("authority-uuid", provider.url.queryParameter("uuid"))
        assertEquals(KUGOU_APP_ID, provider.url.queryParameter("appid"))
        assertEquals(KUGOU_CLIENT_VERSION, provider.url.queryParameter("clientver"))
        assertEquals("1700000000", provider.url.queryParameter("clienttime"))
        val unsigned = provider.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(provider.url.queryParameter(it)) }
        assertEquals(standardAndroidSignature(unsigned), provider.url.queryParameter("signature"))

        assertRejected(policy, uploadAuthLogical(query = mapOf("filename" to FILE_MD5, "token" to "feature-token")))
        assertRejected(policy, uploadAuthLogical(query = mapOf("filename" to FILE_MD5, "mid" to "feature-mid")))
    }

    @Test
    fun uploadAuth_exposesOnlyAuthorizationCapability_andFailsClosedOnMalformedProviderResult() {
        val prepared = KugouCloudWriteUploadAuthPolicy(clockSeconds = { 1L })
            .prepare(uploadAuthLogical(), credential, device)

        assertEquals(
            """{"authorization":"provider-capability"}""",
            prepared.responseBodyTransformer(
                KugouAuthHttpResponse(200, """{"status":1,"data":{"authorization":"provider-capability","extra":"hidden"}}"""),
            ),
        )
        assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, """{"status":0,"data":{"authorization":"bad"}}""")))
        assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, """{"status":1,"data":{}}""")))
        assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "not-json")))
        assertNull(
            prepared.responseBodyTransformer(
                KugouAuthHttpResponse(500, """{"status":1,"data":{"authorization":"provider-capability"}}"""),
            ),
        )
    }

    @Test
    fun initiate_usesOnlySecureV4_andRequiresExplicitMultipartCapability() {
        val policy = KugouCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L })
        val tail = byteArrayOf(1, 2, 3, 4, 5, 6)
        val prepared = policy.prepare(initiateLogical(tail), credential, device)
        val provider = prepared.request

        assertEquals("POST", provider.method)
        assertEquals("https", provider.url.scheme)
        assertEquals("bssulbig.service.kugou.com", provider.url.host)
        assertEquals("/v4/multipart/musicclound/initiate", provider.url.encodedPath)
        assertFalse(provider.url.toString().contains("bssulbig.kugou.com/v2"))
        assertEquals("musicclound", provider.url.queryParameter("bucket"))
        assertEquals(FILE_MD5, provider.url.queryParameter("filename"))
        assertNull(provider.url.queryParameter("ssl"))
        assertNull(provider.url.queryParameter("uuid"))
        assertEquals("m4a", provider.url.queryParameter("extendname"))
        assertEquals("123456", provider.url.queryParameter("filesize"))
        assertEquals("1", provider.url.queryParameter("body_empty"))
        assertEquals("source-hash", provider.url.queryParameter("source_hash"))
        assertNull(provider.url.queryParameter("authorization"))
        assertEquals("provider-capability", provider.header("Authorization"))
        assertArrayEquals(tail, provider.bodyBytes())

        val diagnosticLines = mutableListOf<String>()
        RuntimeClosureDiagnostics.setObserverForTesting(diagnosticLines::add)
        val accepted = try {
            prepared.responseBodyTransformer(
                KugouAuthHttpResponse(
                    200,
                    """{"status":1,"data":{"upload_id":"123","external_host":"upload.example.com:443","x-bss-filename":"provider-hash","receipt":"r1"}}""",
                ),
            )
        } finally {
            RuntimeClosureDiagnostics.setObserverForTesting(null)
        }
        val initiateWire = diagnosticLines.single { it.startsWith("event=CLOUD_WRITE_INITIATE_WIRE") }
        assertTrue(initiateWire.contains("backend=STANDARD"))
        assertTrue(initiateWire.contains("upload_id_type=STRING"))
        assertTrue(initiateWire.contains("external_host_shape=AUTHORITY"))
        val initiateParser = diagnosticLines.single { it.startsWith("event=CLOUD_WRITE_INITIATE_PARSER") }
        assertTrue(initiateParser.contains("backend=STANDARD"))
        assertTrue(initiateParser.contains("upload_id_accepted=true"))
        assertTrue(initiateParser.contains("external_host_present=true"))
        assertTrue(initiateParser.contains("external_host_accepted=true"))
        val acceptedJson = JsonParser.parseString(requireNotNull(accepted)).asJsonObject
        assertEquals(123L, acceptedJson["upload_id"].asLong)
        assertEquals("upload.example.com:443", acceptedJson["external_host"].asString)
        assertEquals("provider-hash", acceptedJson["x-bss-filename"].asString)

        listOf(
            """{"status":1,"data":{"external_host":"upload.example.com"}}""",
            """{"status":1,"data":{"upload_id":1,"external_host":"upload.example.com/path"}}""",
            """{"status":1,"data":{"upload_id":1,"external_host":"upload.example.com?x=1"}}""",
            """{"status":1,"data":{"upload_id":1,"external_host":"u:p@upload.example.com"}}""",
        ).forEach { body -> assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, body))) }
        val httpHostAccepted = prepared.responseBodyTransformer(
            KugouAuthHttpResponse(200, """{"status":1,"data":{"upload_id":"bad","external_host":"http://upload.example.com"}}"""),
        )
        val httpHostJson = JsonParser.parseString(requireNotNull(httpHostAccepted)).asJsonObject
        assertEquals("bad", httpHostJson["upload_id"].asString)
        assertEquals("upload.example.com", httpHostJson["external_host"].asString)
        assertRejected(policy, initiateLogical())
        assertRejected(policy, initiateLogical(ByteArray(65_537)))
        assertNull(
            prepared.responseBodyTransformer(
                KugouAuthHttpResponse(
                    503,
                    """{"status":1,"data":{"upload_id":123,"external_host":"upload.example.com:443"}}""",
                ),
            ),
        )
    }

    @Test
    fun initiate_acceptsOfficialSecondUpload_withoutMultipartCapability() {
        val policy = KugouCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L })
        val prepared = policy.prepare(initiateLogical(byteArrayOf(1, 2, 3)), credential, device)
        val accepted = prepared.responseBodyTransformer(
            KugouAuthHttpResponse(
                200,
                """{"status":1,"error_code":0,"data":{"upload_id":"","external_host":"","x-bss-filename":"$FILE_MD5","x-bss-hash":"server-hash","receipt":"r-second"}}""",
            ),
        )
        val json = JsonParser.parseString(requireNotNull(accepted)).asJsonObject
        assertEquals(false, json["multipart_required"].asBoolean)
        assertEquals(FILE_MD5, json["x-bss-filename"].asString)
        assertEquals("server-hash", json["x-bss-hash"].asString)
        assertEquals("r-second", json["receipt"].asString)
    }

    @Test
    fun initiate_trustsProviderCapabilityTokens_withoutLongOrDnsSelfGates() {
        val policy = KugouCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L })
        val prepared = policy.prepare(initiateLogical(byteArrayOf(1, 2, 3)), credential, device)
        val accepted = prepared.responseBodyTransformer(
            KugouAuthHttpResponse(
                200,
                """{"status":"1","error_code":"0","data":{"upload_id":"UP-opaque-18446744073709551616","external_host":" upload.example.com:443 ","x-bss-filename":"provider-hash","receipt":"r1"}}""",
            ),
        )
        val json = JsonParser.parseString(requireNotNull(accepted)).asJsonObject
        assertEquals("UP-opaque-18446744073709551616", json["upload_id"].asString)
        assertEquals("upload.example.com:443", json["external_host"].asString)
    }

    @Test
    fun partAndComplete_forwardOpaqueProviderUploadId() {
        val token = "UP-opaque-18446744073709551616"
        val bytes = byteArrayOf(1, 2, 3)
        val part = KugouCloudWriteUploadPartPolicy(clockSeconds = { 1_700_000_000L }).prepare(
            partLogical(bytes = bytes, uploadId = token),
            credential,
            device,
        ).request
        assertEquals(token, part.url.queryParameter("upload_id"))

        val complete = KugouCloudWriteUploadCompletePolicy(clockSeconds = { 1_700_000_000L }).prepare(
            completeLogical(uploadId = token),
            credential,
            device,
        ).request
        assertEquals(token, complete.url.queryParameter("upload_id"))
    }

    @Test
    fun uploadPart_acceptsProviderOriginCapability_andPreservesRawBinaryBodyByteForByte() {
        val bytes = byteArrayOf(0, 1, 2, 0x7f, 0x80.toByte(), 0xff.toByte())
        val policy = KugouCloudWriteUploadPartPolicy(clockSeconds = { 1_700_000_000L })
        val prepared = policy.prepare(partLogical(bytes = bytes), credential, device)
        val provider = prepared.request

        assertEquals("https", provider.url.scheme)
        assertEquals("upload.example.com", provider.url.host)
        assertEquals("/v4/multipart/musicclound/upload_part", provider.url.encodedPath)
        assertEquals("upload.example.com:443", provider.header("Host"))
        assertEquals("provider-capability", provider.header("Authorization"))
        assertEquals("application/octet-stream", provider.body?.contentType().toString())
        assertArrayEquals(bytes, provider.bodyBytes())
        assertEquals("1", provider.url.queryParameter("body_empty"))
        assertEquals("2", provider.url.queryParameter("partnumber"))
        assertEquals("123", provider.url.queryParameter("upload_id"))
        assertTrue(provider.tag(KugouNoAutomaticReplay::class.java) != null)
        assertEquals(1024 * 1024, CLOUD_WRITE_CLIENT_PART_SIZE_BYTES)

        assertRejected(policy, partLogical(endpoint = "https://upload.example.com/v4/multipart/musicclound/upload_part", bytes = bytes))
        assertEquals(
            "upload.example.com",
            policy.prepare(partLogical(externalHost = "http://upload.example.com", bytes = bytes), credential, device).request.url.host,
        )
        assertEquals(
            "upload.example.com",
            policy.prepare(partLogical(externalHost = "https://upload.example.com", bytes = bytes), credential, device).request.url.host,
        )
        listOf(
            "upload.example.com/path",
            "upload.example.com?x=1",
            "upload.example.com#f",
            "u:p@upload.example.com",
            "upload.exa\nmple.com",
            "",
        ).forEach { host -> assertRejected(policy, partLogical(externalHost = host, bytes = bytes)) }
        assertEquals(
            "upload.example.com",
            policy.prepare(partLogical(externalHost = "  upload.example.com  ", bytes = bytes), credential, device).request.url.host,
        )
    }

    @Test
    fun complete_usesFixedSecureV4Path_andExactAcceptedSessionHashFields() {
        val policy = KugouCloudWriteUploadCompletePolicy(clockSeconds = { 1_700_000_000L })
        val prepared = policy.prepare(completeLogical(), credential, device)
        val provider = prepared.request

        assertEquals("https", provider.url.scheme)
        assertEquals("/v4/multipart/musicclound/complete", provider.url.encodedPath)
        assertEquals("provider-capability", provider.header("Authorization"))
        assertEquals(FILE_MD5, provider.url.queryParameter("filename"))
        assertEquals(FILE_MD5, provider.url.queryParameter("md5"))
        assertEquals("3", provider.url.queryParameter("partnumber"))
        assertEquals("123", provider.url.queryParameter("upload_id"))
        assertEquals("1", provider.url.queryParameter("if_id3"))
        assertTrue(provider.tag(KugouNoAutomaticReplay::class.java) != null)

        val ack = prepared.responseBodyTransformer(
            KugouAuthHttpResponse(200, """{"status":1,"error_code":0,"data":{"x-bss-filename":"provider-final-hash"}}"""),
        )
        assertEquals("provider-final-hash", JsonParser.parseString(requireNotNull(ack)).asJsonObject["x-bss-filename"].asString)
        assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, """{"status":0,"error_code":1}""")))
        assertNull(
            prepared.responseBodyTransformer(
                KugouAuthHttpResponse(500, """{"status":1,"error_code":0,"data":{"x-bss-filename":"provider-final-hash"}}"""),
            ),
        )
    }

    @Test
    fun addFiles_reusesCloudCrypto_exactOneItemBody_andReturnsProviderCommitAcceptedOnly() {
        val logicalBody = """{"data":[{"name":"Track","ext":"m4a","author_name":"Artist","hash":"provider-hash","hash_std":"std-hash","audio_id":0,"bitrate":4,"album_audio_id":0,"size":123456,"timelen":210000}],"list_ver":0}"""
        val policy = KugouCloudWriteAddFilesPolicy(
            cloudWireFactory = deterministicCloudWireFactory(),
        )
        val prepared = policy.prepare(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = CLOUD_WRITE_ADD_FILES_PURPOSE,
                endpoint = CLOUD_WRITE_ADD_FILES_URL,
                method = "POST",
                body = logicalBody,
            ),
            credential,
            device,
        )
        val provider = prepared.request

        assertEquals("https://mcloudservice.kugou.com/v1/add_files", provider.url.newBuilder().query(null).build().toString())
        assertEquals(setOf("clienttime", "mid", "key", "clientver", "appid", "p"), provider.url.queryParameterNames)
        assertNull(provider.url.queryParameter("signature"))
        assertNull(provider.url.queryParameter("token"))
        assertNull(provider.url.queryParameter("userid"))
        assertEquals(logicalBody, String(requireNotNull(standardCloudAesDecrypt(provider.bodyBytes(), "abcdef")), StandardCharsets.UTF_8))
        assertTrue(provider.tag(KugouNoAutomaticReplay::class.java) != null)

        val encryptedAck = standardCloudAesEncrypt("""{"status":1,"error_code":0,"data":{"flag":999}}""".toByteArray(), "abcdef")
        assertEquals(
            """{"provider_commit_accepted":true}""",
            prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "ciphertext", encryptedAck)),
        )
        assertFalse(requireNotNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "ciphertext", encryptedAck))).contains("UploadSucceeded"))
        assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(500, "ciphertext", encryptedAck)))
    }

    @Test
    fun addFiles_preservesProviderMembershipAndListVersionForAuthoritativeReadback() {
        val logicalBody = """{"data":[{"name":"Track","ext":"m4a","author_name":"Artist","hash":"provider-hash","hash_std":"std-hash","audio_id":0,"bitrate":4,"album_audio_id":0,"size":123456,"timelen":210000}],"list_ver":9}"""
        val policy = KugouCloudWriteAddFilesPolicy(cloudWireFactory = deterministicCloudWireFactory())
        val prepared = policy.prepare(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = CLOUD_WRITE_ADD_FILES_PURPOSE,
                endpoint = CLOUD_WRITE_ADD_FILES_URL,
                method = "POST",
                body = logicalBody,
            ),
            credential,
            device,
        )
        val providerBody = """{"status":1,"error_code":0,"data":{"list_ver":10,"list_count":1,"list":[{"kv_id":12345,"name":"Track","hash":"server-hash","hash_std":"server-std"}]}}"""
        val encryptedAck = standardCloudAesEncrypt(providerBody.toByteArray(), "abcdef")
        val transformed = JsonParser.parseString(
            requireNotNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "ciphertext", encryptedAck))),
        ).asJsonObject

        assertTrue(transformed["provider_commit_accepted"].asBoolean)
        assertEquals(10L, transformed["provider_list_ver"].asLong)
        assertEquals("12345", transformed["provider_kv_id"].asString)
    }

    @Test
    fun delete_keepsKvIdOpaqueString_usesZeroAlbumFallback_andReturnsProviderCommitAcceptedOnly() {
        val logicalBody = """{"data":[{"kv_id":"000123opaque","album_audio_id":0}]}"""
        val policy = KugouCloudWriteDeletePolicy(cloudWireFactory = deterministicCloudWireFactory())
        val prepared = policy.prepare(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = CLOUD_WRITE_DELETE_PURPOSE,
                endpoint = CLOUD_WRITE_DELETE_URL,
                method = "POST",
                body = logicalBody,
            ),
            credential,
            device,
        )
        val decrypted = String(requireNotNull(standardCloudAesDecrypt(prepared.request.bodyBytes(), "abcdef")), StandardCharsets.UTF_8)
        val row = JsonParser.parseString(decrypted).asJsonObject["data"].asJsonArray.single().asJsonObject
        assertTrue(row["kv_id"].asJsonPrimitive.isString)
        assertEquals("000123opaque", row["kv_id"].asString)
        assertEquals(0L, row["album_audio_id"].asLong)

        val encryptedAck = standardCloudAesEncrypt("""{"status":1,"error_code":0,"data":{"flag":1}}""".toByteArray(), "abcdef")
        val transformed = prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "ciphertext", encryptedAck))
        assertEquals("""{"provider_commit_accepted":true}""", transformed)
        assertFalse(requireNotNull(transformed).contains("Deleted"))
        assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(500, "ciphertext", encryptedAck)))

        val numericPrepared = policy.prepare(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = CLOUD_WRITE_DELETE_PURPOSE,
                endpoint = CLOUD_WRITE_DELETE_URL,
                method = "POST",
                body = """{"data":[{"kv_id":123,"album_audio_id":0}]}""",
            ),
            credential,
            device,
        )
        val numericBody = String(
            requireNotNull(standardCloudAesDecrypt(numericPrepared.request.bodyBytes(), "abcdef")),
            StandardCharsets.UTF_8,
        )
        val numericRow = JsonParser.parseString(numericBody).asJsonObject["data"].asJsonArray.single().asJsonObject
        assertTrue(numericRow["kv_id"].asJsonPrimitive.isNumber)
        assertEquals(123L, numericRow["kv_id"].asLong)
    }

    @Test
    fun standardDeleteEmitsClosedWireShapeDiagnosticsBeforeCommitParser() {
        val policy = KugouCloudWriteDeletePolicy(cloudWireFactory = deterministicCloudWireFactory())
        val prepared = policy.prepare(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = CLOUD_WRITE_DELETE_PURPOSE,
                endpoint = CLOUD_WRITE_DELETE_URL,
                method = "POST",
                body = """{"data":[{"kv_id":"000123opaque","album_audio_id":0}]}""",
            ),
            credential,
            device,
        )
        val encryptedAck = standardCloudAesEncrypt(
            """{"status":"1","error_code":"0","data":{"flag":1}}""".toByteArray(),
            "abcdef",
        )
        val lines = mutableListOf<String>()
        RuntimeClosureDiagnostics.setObserverForTesting(lines::add)
        try {
            assertEquals(
                """{"provider_commit_accepted":true}""",
                prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "ciphertext", encryptedAck)),
            )
        } finally {
            RuntimeClosureDiagnostics.setObserverForTesting(null)
        }

        val wire = lines.single { it.startsWith("event=CLOUD_WRITE_DELETE_WIRE") }
        assertTrue(wire.contains("backend=STANDARD"))
        assertTrue(wire.contains("http_status=200"))
        assertTrue(wire.contains("decrypt_success=true"))
        assertTrue(wire.contains("root_type=OBJECT"))
        assertTrue(wire.contains("status_type=STRING"))
        assertTrue(wire.contains("business_status=1"))
        assertTrue(wire.contains("error_code_type=STRING"))
        assertTrue(wire.contains("error_code=0"))
        assertFalse(wire.contains("000123opaque"))
    }

    private fun deterministicCloudWireFactory() = KugouCloudEncryptedWireFactory(
        clockSeconds = { 1_700_000_000L },
        seedProvider = { "abcdef" },
    )

    private fun uploadAuthLogical(query: Map<String, String> = mapOf("filename" to FILE_MD5)) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = CLOUD_WRITE_UPLOAD_AUTH_PURPOSE,
        endpoint = CLOUD_WRITE_UPLOAD_AUTH_URL,
        method = "GET",
        query = query,
    )

    private fun initiateLogical(tail: ByteArray? = null) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE,
        endpoint = CLOUD_WRITE_UPLOAD_INITIATE_URL,
        method = "POST",
        query = mapOf(
            "filename" to FILE_MD5,
            "extendname" to "m4a",
            "filesize" to "123456",
            "source_hash" to "source-hash",
            "authorization" to "provider-capability",
        ),
        binaryBody = tail,
    )

    private fun partLogical(
        endpoint: String = CLOUD_WRITE_UPLOAD_PART_LOGICAL_ENDPOINT,
        externalHost: String = "upload.example.com:443",
        bytes: ByteArray,
        uploadId: String = "123",
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = CLOUD_WRITE_UPLOAD_PART_PURPOSE,
        endpoint = endpoint,
        method = "POST",
        query = mapOf(
            "external_host" to externalHost,
            "authorization" to "provider-capability",
            "filename" to FILE_MD5,
            "partnumber" to "2",
            "upload_id" to uploadId,
        ),
        binaryBody = bytes,
    )

    private fun completeLogical(uploadId: String = "123") = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE,
        endpoint = CLOUD_WRITE_UPLOAD_COMPLETE_LOGICAL_ENDPOINT,
        method = "POST",
        query = mapOf(
            "external_host" to "upload.example.com:443",
            "authorization" to "provider-capability",
            "filename" to FILE_MD5,
            "partnumber" to "3",
            "upload_id" to uploadId,
        ),
    )

    private fun assertRejected(policy: KugouAuthenticatedRequestPolicy, request: AuthenticatedRequest) {
        try {
            policy.prepare(request, credential, device)
            fail("Expected closed Cloud-W policy to reject request")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }

    private fun okhttp3.Request.bodyBytes(): ByteArray {
        val buffer = Buffer()
        requireNotNull(body).writeTo(buffer)
        return buffer.readByteArray()
    }

    private companion object {
        const val FILE_MD5 = "abcdef0123456789abcdef0123456789"
    }
}
