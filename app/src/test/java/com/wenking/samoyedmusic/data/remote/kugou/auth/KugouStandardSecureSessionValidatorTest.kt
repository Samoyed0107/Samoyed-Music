package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthProviderGateway
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.DeviceRegistrationResult
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import com.wenking.samoyedmusic.feature.account.auth.SmsSendReceipt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class KugouStandardSecureSessionValidatorTest {
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "durable-token",
        credentialVersion = 7,
    )
    private val device = InstallDeviceIdentity(
        installationId = "install",
        providerSeed = "seed",
        mid = "mid",
        uuid = "uuid",
        deviceCode = "android",
        dfid = "registered-dfid",
    )

    @Test
    fun matchingProfileIdentity_validatesExistingCredentialThroughProfileRead() = runTest {
        val gateway = ValidatorGateway(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":"42","nickname":"Samoyed"}}"""),
        )
        val validator = KugouStandardSecureSessionValidator(gateway)

        val result = validator.validate(credential, device)

        assertEquals(AuthGatewayResult.Success(credential), result)
        assertEquals("/v3/get_my_info", gateway.lastRequest?.endpoint)
        assertEquals("POST", gateway.lastRequest?.method)
        assertEquals(device, gateway.executorDevice)
    }

    @Test
    fun sessionExpired_isDestructiveReauthEvidence() = runTest {
        assertFailure(
            response = AuthenticatedResponse(200, """{"status":0,"errcode":20017,"errmsg":"expired"}"""),
            expected = AuthFailure.SessionExpired,
        )
    }

    @Test
    fun acceptedRiskCodes_preserveCredentialAsRiskChallenge_withOrWithoutEventId() = runTest {
        assertFailure(
            response = AuthenticatedResponse(200, """{"status":0,"errcode":20028,"errmsg":"risk"}"""),
            expected = AuthFailure.RiskVerificationRequired(),
        )
        assertFailure(
            response = AuthenticatedResponse(200, """{"status":0,"errcode":34139,"ssa_code":"event-34139"}"""),
            expected = AuthFailure.RiskVerificationRequired("event-34139"),
        )
    }

    @Test
    fun identityMismatch_isIntegrityFailure() = runTest {
        assertFailure(
            response = AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":"43"}}"""),
            expected = AuthFailure.AccountIdentityMismatch,
        )
    }

    @Test
    fun transientTransportAndProviderFailures_remainNonDestructiveFailures() = runTest {
        assertFailure(AuthenticatedResponse(429, ""), AuthFailure.RateLimited)
        assertFailure(AuthenticatedResponse(599, "Timeout"), AuthFailure.Timeout)
        assertFailure(AuthenticatedResponse(599, "Network"), AuthFailure.Network)
        assertFailure(
            AuthenticatedResponse(503, "unavailable"),
            AuthFailure.ProviderFailure(503, "HTTP 503"),
        )
        assertFailure(AuthenticatedResponse(200, "not-json"), AuthFailure.InvalidResponse)
    }

    @Test
    fun successfulBodyWithoutReturnedUserid_validatesOriginalCredential() = runTest {
        assertSuccess(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"nickname":"missing-id"}}"""),
        )
    }

    @Test
    fun successfulBodyWithExplicitNullUserid_validatesOriginalCredential() = runTest {
        assertSuccess(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":null,"nickname":"null-id"}}"""),
        )
    }

    @Test
    fun numericallyEquivalentProviderUserid_validatesOriginalCredential() = runTest {
        val equivalentCredential = credential.copy(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "10042"),
        )
        val gateway = ValidatorGateway(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":"00010042"}}"""),
        )

        val result = KugouStandardSecureSessionValidator(gateway).validate(equivalentCredential, device)

        assertEquals(AuthGatewayResult.Success(equivalentCredential), result)
        assertSame(equivalentCredential, (result as AuthGatewayResult.Success<*>).value)
        assertSame(equivalentCredential, gateway.executorCredential)
    }

    @Test
    fun successfulProfileWithMalformedProviderUserid_isInvalidResponse() = runTest {
        assertFailure(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":"not-a-native-id","nickname":"Samoyed"}}"""),
            AuthFailure.InvalidResponse,
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":{},"nickname":"Samoyed"}}"""),
            AuthFailure.InvalidResponse,
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":1.5}}"""),
            AuthFailure.InvalidResponse,
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":true}}"""),
            AuthFailure.InvalidResponse,
        )
    }

    @Test
    fun malformedSuccessEnvelope_isInvalidResponse() = runTest {
        assertFailure(AuthenticatedResponse(200, "not-json"), AuthFailure.InvalidResponse)
        assertFailure(AuthenticatedResponse(200, """{"status":1,"error_code":0}"""), AuthFailure.InvalidResponse)
        assertFailure(AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":[]}"""), AuthFailure.InvalidResponse)
    }

    @Test
    fun ordinaryProviderBusinessError_isNonDestructiveProviderFailure() = runTest {
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":10001,"error_msg":"ordinary failure"}"""),
            AuthFailure.ProviderFailure(10001, "ordinary failure"),
        )
    }

    private suspend fun assertSuccess(response: AuthenticatedResponse) {
        val gateway = ValidatorGateway(response)
        val result = KugouStandardSecureSessionValidator(gateway).validate(credential, device)

        assertEquals(AuthGatewayResult.Success(credential), result)
        assertSame(credential, (result as AuthGatewayResult.Success<*>).value)
        assertSame(credential, gateway.executorCredential)
        assertEquals(device, gateway.executorDevice)
    }

    private suspend fun assertFailure(response: AuthenticatedResponse, expected: AuthFailure) {
        val gateway = ValidatorGateway(response)
        val result = KugouStandardSecureSessionValidator(gateway).validate(credential, device)
        val failure = result as AuthGatewayResult.Failure
        assertEquals(expected, failure.error)
        assertSame(credential, gateway.executorCredential)
        assertEquals(device, gateway.executorDevice)
    }
}

private class ValidatorGateway(
    private val response: AuthenticatedResponse,
) : AuthProviderGateway {
    var executorCredential: AccountCredentialEnvelope? = null
    var executorDevice: InstallDeviceIdentity? = null
    var lastRequest: AuthenticatedRequest? = null

    override suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): AuthGatewayResult<DeviceRegistrationResult> = error("unused")

    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> = error("unused")

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> = error("unused")

    override suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt> = error("unused")

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> = error("unused")

    override fun authenticatedExecutor(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthenticatedRequestExecutor {
        executorCredential = credential
        executorDevice = device
        return AuthenticatedRequestExecutor { request ->
            lastRequest = request
            response
        }
    }
}
