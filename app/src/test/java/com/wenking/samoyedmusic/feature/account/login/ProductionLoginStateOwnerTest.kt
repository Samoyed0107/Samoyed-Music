package com.wenking.samoyedmusic.feature.account.login

import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.QrChallengeStatus
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import com.wenking.samoyedmusic.feature.account.auth.SmsSendReceipt
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionLoginStateOwnerTest {
    @Test
    fun stalePollForChallengeA_cannotOverwriteNewChallengeB() = runTest {
        val operations = StaleQrLoginOperations()
        val owner = ProductionLoginStateOwner(operations)

        owner.createQrChallenge()
        val pollA = async(Dispatchers.Default) { owner.pollQrOnce() }
        operations.awaitPollAStarted()
        owner.createQrChallenge()
        val challengeB = owner.state.qrChallenge

        operations.releasePollA()
        pollA.await()

        assertEquals("key-b", challengeB?.key)
        assertEquals(challengeB, owner.state.qrChallenge)
        assertEquals(QrChallengeStatus.Waiting, owner.state.qrStatus)
    }

    @Test
    fun qrLifecycle_comesOnlyFromProviderChallengeAndPollResults() = runTest {
        val challenge = QrLoginChallenge("key-1", "data:image/png;base64,AAAA")
        val operations = FakeLoginOperations(
            qrCreate = AuthGatewayResult.Success(challenge),
            qrPoll = ArrayDeque(
                listOf(
                    AuthGatewayResult.Success(QrPollResult.Waiting),
                    AuthGatewayResult.Success(QrPollResult.ScannedAwaitingConfirmation),
                    AuthGatewayResult.Success(QrPollResult.Expired),
                ),
            ),
        )
        val owner = ProductionLoginStateOwner(operations)

        owner.createQrChallenge()
        assertEquals(challenge, owner.state.qrChallenge)
        assertEquals(QrChallengeStatus.Waiting, owner.state.qrStatus)
        owner.pollQrOnce()
        assertEquals(QrChallengeStatus.Waiting, owner.state.qrStatus)
        owner.pollQrOnce()
        assertEquals(QrChallengeStatus.ScannedAwaitingConfirmation, owner.state.qrStatus)
        owner.pollQrOnce()
        assertEquals(QrChallengeStatus.Expired, owner.state.qrStatus)

        owner.refreshQr()
        assertEquals(2, operations.qrCreateCalls)
    }

    @Test
    fun smsSend_usesProviderRetryEvidence_withDeadlineBasedCooldown() = runTest {
        val operations = FakeLoginOperations(
            smsSend = AuthGatewayResult.Success(SmsSendReceipt(resendAfterSeconds = 45)),
        )
        var now = 1_000L
        val owner = ProductionLoginStateOwner(operations, monotonicMillis = { now })
        owner.selectMode(LoginMode.Phone)
        owner.updatePhone("13800138000")

        owner.sendSmsCode()

        assertEquals(45, owner.state.providerResendAfterSeconds)
        assertFalse(owner.state.canRequestSmsCode)

        now += 44_000L
        owner.refreshSmsCooldown()
        assertEquals(1, owner.state.providerResendAfterSeconds)
        assertFalse(owner.state.canRequestSmsCode)
        now += 1_000L
        owner.refreshSmsCooldown()
        assertEquals(0, owner.state.providerResendAfterSeconds)
        assertTrue(owner.state.canRequestSmsCode)
    }

    @Test
    fun smsSend_withoutProviderRetryEvidence_usesBoundedLocalFallbackDeadline() = runTest {
        var now = 2_000L
        val owner = ProductionLoginStateOwner(
            FakeLoginOperations(smsSend = AuthGatewayResult.Success(SmsSendReceipt(resendAfterSeconds = null))),
            monotonicMillis = { now },
        )
        owner.selectMode(LoginMode.Phone)
        owner.updatePhone("13800138000")

        owner.sendSmsCode()
        assertEquals(60, owner.state.providerResendAfterSeconds)
        assertFalse(owner.state.canRequestSmsCode)
        now += 60_000L
        owner.refreshSmsCooldown()

        assertEquals(0, owner.state.providerResendAfterSeconds)
        assertTrue(owner.state.canRequestSmsCode)
    }

    @Test
    fun unknownSmsFailure_isPreservedAndDoesNotBecomeFakeSuccess() = runTest {
        val failure = AuthFailure.ProviderFailure(29999, "provider truth")
        val operations = FakeLoginOperations(smsLogin = AuthGatewayResult.Failure(failure))
        val owner = ProductionLoginStateOwner(operations)
        owner.selectMode(LoginMode.Phone)
        owner.updatePhone("13800138000")
        owner.updateVerificationCode("123456")

        owner.submitSmsLogin()

        assertEquals(failure, owner.state.error)
        assertFalse(owner.state.submitting)
        assertNull(operations.acceptedCredential)
    }
}

private class StaleQrLoginOperations : ProductionLoginOperations {
    private var createCount = 0
    private val pollAStarted = CountDownLatch(1)
    private val releasePollA = CountDownLatch(1)

    override suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> =
        AuthGatewayResult.Success(QrLoginChallenge(if (createCount++ == 0) "key-a" else "key-b"))

    override suspend fun pollQrChallenge(challenge: QrLoginChallenge): AuthGatewayResult<QrPollResult> {
        if (challenge.key == "key-a") {
            pollAStarted.countDown()
            check(releasePollA.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release stale QR poll." }
            return AuthGatewayResult.Success(QrPollResult.Expired)
        }
        return AuthGatewayResult.Success(QrPollResult.Waiting)
    }

    override suspend fun sendSmsCode(phone: MainlandChinaPhone): AuthGatewayResult<SmsSendReceipt> =
        AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
    ): AuthGatewayResult<AccountCredentialEnvelope> =
        AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))

    fun awaitPollAStarted() {
        check(pollAStarted.await(3, TimeUnit.SECONDS)) { "Stale QR poll did not start." }
    }

    fun releasePollA() {
        releasePollA.countDown()
    }
}

private class FakeLoginOperations(
    private val qrCreate: AuthGatewayResult<QrLoginChallenge> =
        AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused")),
    private val qrPoll: ArrayDeque<AuthGatewayResult<QrPollResult>> = ArrayDeque(),
    private val smsSend: AuthGatewayResult<SmsSendReceipt> =
        AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused")),
    private val smsLogin: AuthGatewayResult<AccountCredentialEnvelope> =
        AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused")),
) : ProductionLoginOperations {
    var qrCreateCalls = 0
    var acceptedCredential: AccountCredentialEnvelope? = null

    override suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> {
        qrCreateCalls += 1
        return qrCreate
    }

    override suspend fun pollQrChallenge(challenge: QrLoginChallenge): AuthGatewayResult<QrPollResult> =
        qrPoll.removeFirst()

    override suspend fun sendSmsCode(phone: MainlandChinaPhone): AuthGatewayResult<SmsSendReceipt> = smsSend

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
    ): AuthGatewayResult<AccountCredentialEnvelope> = smsLogin.also { result ->
        if (result is AuthGatewayResult.Success) acceptedCredential = result.value
    }
}
