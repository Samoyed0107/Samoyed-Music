package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.nio.charset.StandardCharsets
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteCloudWriteAuthenticatedPolicyTest {
    private val device = InstallDeviceIdentity(
        "lite-write-install",
        "lite-write-seed",
        "lite-write-mid",
        "lite-write-uuid",
        "lite-device-code",
        "lite-write-dfid",
    )
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-lite-write-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 7,
    )

    @Test
    fun liteDeleteUsesConceptAuthorityAndEncryptedV1MutationWire() {

        val policy = KugouLiteCloudWriteDeletePolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )
        val prepared = policy.prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_DELETE_PURPOSE,
                endpoint = CLOUD_WRITE_DELETE_URL,
                method = "POST",
                body = """{"data":[{"kv_id":"123","album_audio_id":123}]}""",
            ),
            credential,
            device,
        )

        assertEquals("https", prepared.request.url.scheme)
        assertEquals("mcloudservice.kugou.com", prepared.request.url.host)
        assertEquals("/v1/del_files", prepared.request.url.encodedPath)
        assertEquals("3116", prepared.request.url.queryParameter("appid"))
        assertEquals("11590", prepared.request.url.queryParameter("clientver"))
        assertEquals("788a671d7cde3604665564fc00edfd60", prepared.request.url.queryParameter("key"))
        assertTrue(requireNotNull(prepared.request.url.queryParameter("p")).matches(Regex("[0-9A-F]{256}")))
        assertFalse(prepared.request.url.toString().contains(credential.token))

        val encrypted = Buffer().also { requireNotNull(prepared.request.body).writeTo(it) }.readByteArray()
        val plaintext = String(requireNotNull(standardCloudAesDecrypt(encrypted, "abcdef")), StandardCharsets.UTF_8)
        val deleteRow = JsonParser.parseString(plaintext).asJsonObject["data"].asJsonArray[0].asJsonObject
        assertTrue(deleteRow["kv_id"].asJsonPrimitive.isNumber)
        assertEquals(123L, deleteRow["kv_id"].asLong)

        val encryptedResponse = standardCloudAesEncrypt(
            """{"status":1,"error_code":0}""".toByteArray(StandardCharsets.UTF_8),
            "abcdef",
        )
        val diagnosticLines = mutableListOf<String>()
        RuntimeClosureDiagnostics.setObserverForTesting(diagnosticLines::add)
        try {
            assertEquals(
                """{"provider_commit_accepted":true}""",
                prepared.responseBodyTransformer(
                    KugouAuthHttpResponse(
                        statusCode = 200,
                        body = "",
                        bodyBytes = encryptedResponse,
                    ),
                ),
            )
        } finally {
            RuntimeClosureDiagnostics.setObserverForTesting(null)
        }
        val deleteWire = diagnosticLines.single { it.startsWith("event=CLOUD_WRITE_DELETE_WIRE") }
        assertTrue(deleteWire.contains("raw_bytes_present=true"))
        assertTrue(deleteWire.contains("block_aligned=true"))
        assertTrue(deleteWire.contains("decrypt_success=true"))
        assertTrue(deleteWire.contains("root_type=OBJECT"))
        assertTrue(deleteWire.contains("status_type=NUMBER"))
        assertTrue(deleteWire.contains("error_code_type=NUMBER"))
        assertFalse(deleteWire.contains("123"))
    }

    @Test
    fun liteDeleteRejectsNonnumericProviderKvIdBeforeDispatch() {
        val policy = KugouLiteCloudWriteDeletePolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(
                AuthenticatedRequest(
                    backend = KugouBackend.LITE,
                    purpose = CLOUD_WRITE_DELETE_PURPOSE,
                    endpoint = CLOUD_WRITE_DELETE_URL,
                    method = "POST",
                    body = """{"data":[{"kv_id":"kv-1","album_audio_id":123}]}""",
                ),
                credential,
                device,
            )
        }
    }

    @Test
    fun liteUploadInitiateCarriesBoundedFileTailAndLiteSignature() {
        val tail = ByteArray(64 * 1024) { (it % 251).toByte() }
        val prepared = KugouLiteCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_INITIATE_URL,
                method = "POST",
                query = mapOf(
                    "filename" to FILE_MD5,
                    "extendname" to "flac",
                    "filesize" to "123456",
                    "authorization" to "provider-capability",
                ),
                binaryBody = tail,
            ),
            credential,
            device,
        )

        val provider = prepared.request
        assertEquals("3116", provider.url.queryParameter("appid"))
        assertEquals("11590", provider.url.queryParameter("clientver"))
        assertEquals("1", provider.url.queryParameter("body_empty"))
        assertEquals("provider-capability", provider.header("Authorization"))
        assertEquals(tail.toList(), Buffer().also { requireNotNull(provider.body).writeTo(it) }.readByteArray().toList())
        val unsigned = provider.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(provider.url.queryParameter(it)) }
        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(unsigned), provider.url.queryParameter("signature"))
    }

    @Test
    fun liteUploadInitiate_acceptsOfficialAbsoluteHttpsExternalHost_andNormalizesAuthority() {
        val prepared = KugouLiteCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_INITIATE_URL,
                method = "POST",
                query = mapOf(
                    "filename" to FILE_MD5,
                    "extendname" to "mp3",
                    "filesize" to "123456",
                    "authorization" to "provider-capability",
                ),
                binaryBody = byteArrayOf(1, 2, 3),
            ),
            credential,
            device,
        )

        val accepted = prepared.responseBodyTransformer(
            KugouAuthHttpResponse(
                200,
                """{"status":1,"error_code":0,"data":{"upload_id":123,"external_host":"https://upload.example.com:443","x-bss-filename":"provider-hash","receipt":"r1"}}""",
            ),
        )
        val acceptedJson = JsonParser.parseString(requireNotNull(accepted)).asJsonObject
        assertEquals(123L, acceptedJson["upload_id"].asLong)
        assertEquals("upload.example.com:443", acceptedJson["external_host"].asString)

        val httpHostAccepted = prepared.responseBodyTransformer(
            KugouAuthHttpResponse(
                200,
                """{"status":1,"error_code":0,"data":{"upload_id":123,"external_host":"http://upload.example.com"}}""",
            ),
        )
        assertEquals(
            "upload.example.com",
            JsonParser.parseString(requireNotNull(httpHostAccepted)).asJsonObject["external_host"].asString,
        )
    }

    @Test
    fun liteUploadInitiate_acceptsOfficialSecondUpload_withoutMultipartCapability() {
        val prepared = KugouLiteCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_INITIATE_URL,
                method = "POST",
                query = mapOf(
                    "filename" to FILE_MD5,
                    "extendname" to "mp3",
                    "filesize" to "123456",
                    "authorization" to "provider-capability",
                ),
                binaryBody = byteArrayOf(1, 2, 3),
            ),
            credential,
            device,
        )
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
    fun liteUploadInitiate_acceptsProviderNumericStringUploadIdLikeOfficialOptLong() {
        val prepared = KugouLiteCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_INITIATE_URL,
                method = "POST",
                query = mapOf(
                    "filename" to FILE_MD5,
                    "extendname" to "mp3",
                    "filesize" to "123456",
                    "authorization" to "provider-capability",
                ),
                binaryBody = byteArrayOf(1, 2, 3),
            ),
            credential,
            device,
        )

        val accepted = prepared.responseBodyTransformer(
            KugouAuthHttpResponse(
                200,
                """{"status":1,"error_code":0,"data":{"upload_id":"123","external_host":"upload.example.com","x-bss-filename":"provider-hash","receipt":"r1"}}""",
            ),
        )
        val acceptedJson = JsonParser.parseString(requireNotNull(accepted)).asJsonObject
        assertEquals(123L, acceptedJson["upload_id"].asLong)
    }

    @Test
    fun liteUploadCapabilities_doNotRequireLongUploadId_orStrictHostParser() {
        val token = "UP-opaque-18446744073709551616"
        val initiate = KugouLiteCloudWriteUploadInitiatePolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_INITIATE_URL,
                method = "POST",
                query = mapOf(
                    "filename" to FILE_MD5,
                    "extendname" to "mp3",
                    "filesize" to "123456",
                    "authorization" to "provider-capability",
                ),
                binaryBody = byteArrayOf(1, 2, 3),
            ),
            credential,
            device,
        )
        val accepted = initiate.responseBodyTransformer(
            KugouAuthHttpResponse(
                200,
                """{"status":"1","error_code":"0","data":{"upload_id":"$token","external_host":" https://upload.example.com:443/ ","x-bss-filename":"provider-hash","receipt":"r1"}}""",
            ),
        )
        val acceptedJson = JsonParser.parseString(requireNotNull(accepted)).asJsonObject
        assertEquals(token, acceptedJson["upload_id"].asString)
        assertEquals("upload.example.com:443", acceptedJson["external_host"].asString)

        val part = KugouLiteCloudWriteUploadPartPolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_UPLOAD_PART_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_PART_LOGICAL_ENDPOINT,
                method = "POST",
                query = mapOf(
                    "external_host" to "upload.example.com:443",
                    "authorization" to "provider-capability",
                    "filename" to FILE_MD5,
                    "partnumber" to "1",
                    "upload_id" to token,
                ),
                binaryBody = byteArrayOf(1, 2, 3),
            ),
            credential,
            device,
        ).request
        assertEquals(token, part.url.queryParameter("upload_id"))

        val complete = KugouLiteCloudWriteUploadCompletePolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_COMPLETE_LOGICAL_ENDPOINT,
                method = "POST",
                query = mapOf(
                    "external_host" to "upload.example.com:443",
                    "authorization" to "provider-capability",
                    "filename" to FILE_MD5,
                    "partnumber" to "1",
                    "upload_id" to token,
                ),
            ),
            credential,
            device,
        ).request
        assertEquals(token, complete.url.queryParameter("upload_id"))
    }

    @Test
    fun liteAddFilesInjectsCredentialOnlyAtAuthBoundaryAndUsesV3Gateway() {
        val logicalBody = """{"data":[{"name":"song.flac","ext":"flac","author_name":"artist","hash":"$FILE_MD5","hash_std":"$FILE_MD5","audio_id":0,"bitrate":0,"album_audio_id":0,"size":123456,"timelen":180000,"receipt":"r-1"}],"list_ver":9}"""
        val prepared = KugouLiteCloudWriteAddFilesPolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_ADD_FILES_PURPOSE,
                endpoint = CLOUD_WRITE_ADD_FILES_URL,
                method = "POST",
                body = logicalBody,
            ),
            credential,
            device,
        )

        assertEquals("gateway.kugou.com", prepared.request.url.host)
        assertEquals("/mcloudservice/v3/add_files", prepared.request.url.encodedPath)
        assertEquals("3116", prepared.request.url.queryParameter("appid"))
        assertEquals("11590", prepared.request.url.queryParameter("clientver"))
        val providerBody = Buffer().also { requireNotNull(prepared.request.body).writeTo(it) }.readUtf8()
        val providerJson = JsonParser.parseString(providerBody).asJsonObject
        assertEquals("42", providerJson["userid"].asString)
        assertEquals(credential.token, providerJson["token"].asString)
        assertFalse(logicalBody.contains(credential.token))
        val unsigned = prepared.request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(prepared.request.url.queryParameter(it)) }
        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(unsigned, providerBody),
            prepared.request.url.queryParameter("signature"),
        )
    }

    @Test
    fun liteAddFiles_preservesProviderMembershipAndListVersionForAuthoritativeReadback() {
        val logicalBody = """{"data":[{"name":"song.flac","ext":"flac","author_name":"artist","hash":"$FILE_MD5","hash_std":"$FILE_MD5","audio_id":0,"bitrate":0,"album_audio_id":0,"size":123456,"timelen":180000,"receipt":"r-1"}],"list_ver":9}"""
        val prepared = KugouLiteCloudWriteAddFilesPolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = CLOUD_WRITE_ADD_FILES_PURPOSE,
                endpoint = CLOUD_WRITE_ADD_FILES_URL,
                method = "POST",
                body = logicalBody,
            ),
            credential,
            device,
        )
        val transformed = JsonParser.parseString(
            requireNotNull(
                prepared.responseBodyTransformer(
                    KugouAuthHttpResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"list_ver":10,"list_count":1,"list":[{"kv_id":67890,"name":"song.flac"}]}}""",
                    ),
                ),
            ),
        ).asJsonObject

        assertTrue(transformed["provider_commit_accepted"].asBoolean)
        assertEquals(10L, transformed["provider_list_ver"].asLong)
        assertEquals("67890", transformed["provider_kv_id"].asString)
    }

    @Test
    fun litePoliciesRejectStandardCredentialsAndCrossBackendRequests() {
        val policy = KugouLiteCloudWriteUploadAuthPolicy(clockSeconds = { 1_700_000_000L })
        val logical = AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = CLOUD_WRITE_UPLOAD_AUTH_PURPOSE,
            endpoint = CLOUD_WRITE_UPLOAD_AUTH_URL,
            method = "GET",
            query = mapOf("filename" to FILE_MD5),
        )
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(
                logical,
                credential.copy(protocolProfile = AuthPlatformProfile.repositoryStandardEvidenceBacked().id),
                device,
            )
        }
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(logical.copy(backend = KugouBackend.STANDARD), credential, device)
        }
        assertNotNull(productionLiteCloudWriteAuthenticatedPolicies()[CLOUD_WRITE_UPLOAD_AUTH_PURPOSE])
    }

    private companion object {
        const val FILE_MD5 = "abcdef0123456789abcdef0123456789"
    }
}
