package com.wenking.samoyedmusic.feature.account.login

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthController
import com.wenking.samoyedmusic.feature.account.auth.QrChallengeStatus
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import com.wenking.samoyedmusic.feature.account.auth.SmsSendReceipt
import java.util.concurrent.atomic.AtomicLong

interface ProductionLoginOperations {
    suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge>
    suspend fun pollQrChallenge(challenge: QrLoginChallenge): AuthGatewayResult<QrPollResult>
    suspend fun sendSmsCode(phone: MainlandChinaPhone): AuthGatewayResult<SmsSendReceipt>
    suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
    ): AuthGatewayResult<AccountCredentialEnvelope>
    fun cancelSmsAttempt() = Unit
}

class ProductionAuthLoginOperations(
    private val controller: ProductionAuthController,
) : ProductionLoginOperations {
    override suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> =
        controller.createQrChallenge()

    override suspend fun pollQrChallenge(challenge: QrLoginChallenge): AuthGatewayResult<QrPollResult> =
        controller.pollQrChallenge(challenge)

    override suspend fun sendSmsCode(phone: MainlandChinaPhone): AuthGatewayResult<SmsSendReceipt> =
        controller.sendSmsCode(phone)

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
    ): AuthGatewayResult<AccountCredentialEnvelope> = controller.loginBySms(phone, verificationCode)

    override fun cancelSmsAttempt() = controller.cancelSmsAttempt()
}

class ProductionLoginStateOwner(
    private val operations: ProductionLoginOperations,
    initialState: ProductionLoginUiState = ProductionLoginUiState(),
    val phoneLoginEnabled: Boolean = true,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val qrCreateSequence = AtomicLong(0L)
    private val smsSequence = AtomicLong(0L)

    var state: ProductionLoginUiState by mutableStateOf(initialState)
        private set

    fun selectMode(mode: LoginMode) {
        if (mode == LoginMode.Phone && !phoneLoginEnabled) return
        if (state.mode == mode) return
        qrCreateSequence.incrementAndGet()
        smsSequence.incrementAndGet()
        operations.cancelSmsAttempt()
        state = state.selectMode(mode).copy(
            verificationCode = "",
            smsSendState = SmsSendUiState.Idle,
            submitting = false,
        )
    }

    fun updatePhone(value: String) {
        val updated = state.updatePhone(value)
        if (updated.phone != state.phone) {
            smsSequence.incrementAndGet()
            operations.cancelSmsAttempt()
            state = updated.copy(
                verificationCode = "",
                smsSendState = SmsSendUiState.Idle,
                submitting = false,
            )
        }
    }

    fun updateVerificationCode(value: String) {
        state = state.updateVerificationCode(value)
    }

    suspend fun createQrChallenge() {
        val requestSequence = qrCreateSequence.incrementAndGet()
        state = state.copy(error = null)
        when (val result = operations.createQrChallenge()) {
            is AuthGatewayResult.Success -> {
                if (qrCreateSequence.get() != requestSequence) return
                state = state.copy(
                    qrChallenge = result.value,
                    qrStatus = QrChallengeStatus.Waiting,
                    error = null,
                )
            }
            is AuthGatewayResult.Failure -> {
                if (qrCreateSequence.get() != requestSequence) return
                state = state.copy(error = result.error)
            }
        }
    }

    suspend fun refreshQr() {
        if (!state.canRefreshQr) return
        qrCreateSequence.incrementAndGet()
        state = state.copy(qrChallenge = null, qrStatus = QrChallengeStatus.Waiting, error = null)
        createQrChallenge()
    }

    suspend fun pollQrOnce() {
        val challenge = state.qrChallenge ?: return
        val result = operations.pollQrChallenge(challenge)
        if (!state.qrChallenge.sameAuthorityAs(challenge)) return
        when (result) {
            is AuthGatewayResult.Success -> state = when (result.value) {
                QrPollResult.Waiting -> state.copy(qrStatus = QrChallengeStatus.Waiting, error = null)
                QrPollResult.ScannedAwaitingConfirmation -> state.copy(
                    qrStatus = QrChallengeStatus.ScannedAwaitingConfirmation,
                    error = null,
                )
                QrPollResult.Expired -> state.copy(qrStatus = QrChallengeStatus.Expired, error = null)
                is QrPollResult.Authorized -> state.copy(qrStatus = QrChallengeStatus.Authorized, error = null)
            }
            is AuthGatewayResult.Failure -> state = state.copy(error = result.error)
        }
    }

    suspend fun sendSmsCode() {
        if (!phoneLoginEnabled || state.mode != LoginMode.Phone) return
        val phone = state.parsedPhone ?: return
        if (!state.canRequestSmsCode) return
        val requestSequence = smsSequence.incrementAndGet()
        val requestedDigits = phone.digits
        state = state.copy(smsSendState = SmsSendUiState.Sending, error = null)
        when (val result = operations.sendSmsCode(phone)) {
            is AuthGatewayResult.Success -> {
                if (!isCurrentSmsUiAttempt(requestSequence, requestedDigits)) return
                val cooldownSeconds = result.value.resendAfterSeconds?.coerceAtLeast(1)
                    ?: LOCAL_SMS_COOLDOWN_SECONDS
                val deadline = Math.addExact(monotonicMillis(), cooldownSeconds * 1_000L)
                state = state.copy(
                    smsSendState = SmsSendUiState.Sent(cooldownSeconds, deadline),
                    error = null,
                )
            }
            is AuthGatewayResult.Failure -> {
                if (!isCurrentSmsUiAttempt(requestSequence, requestedDigits)) return
                state = state.copy(
                    smsSendState = SmsSendUiState.Failed(result.error),
                    error = result.error,
                )
            }
        }
    }

    fun refreshSmsCooldown() {
        val sent = state.smsSendState as? SmsSendUiState.Sent ?: return
        val deadline = sent.cooldownDeadlineMillis ?: return
        val remainingMillis = (deadline - monotonicMillis()).coerceAtLeast(0L)
        val remaining = ((remainingMillis + 999L) / 1_000L).toInt()
        state = state.copy(
            smsSendState = sent.copy(resendAfterSeconds = remaining),
        )
    }

    @Deprecated("Cooldown is deadline-based; use refreshSmsCooldown().")
    fun advanceProviderResendCountdown() = refreshSmsCooldown()

    suspend fun submitSmsLogin() {
        if (!phoneLoginEnabled || state.mode != LoginMode.Phone) return
        val phone = state.parsedPhone ?: return
        if (!state.canSubmitSmsLogin) return
        val code = state.verificationCode
        val requestSequence = smsSequence.get()
        val requestedDigits = phone.digits
        state = state.copy(submitting = true, error = null)
        when (val result = operations.loginBySms(phone, code)) {
            is AuthGatewayResult.Success -> {
                if (!isCurrentSmsUiAttempt(requestSequence, requestedDigits)) return
                state = state.copy(submitting = false, verificationCode = "", error = null)
            }
            is AuthGatewayResult.Failure -> {
                if (!isCurrentSmsUiAttempt(requestSequence, requestedDigits)) return
                state = state.copy(submitting = false, error = result.error)
            }
        }
    }

    fun deactivate() {
        qrCreateSequence.incrementAndGet()
        smsSequence.incrementAndGet()
        operations.cancelSmsAttempt()
        state = state.copy(
            smsSendState = SmsSendUiState.Idle,
            submitting = false,
            error = null,
        )
    }

    private fun isCurrentSmsUiAttempt(sequence: Long, phoneDigits: String): Boolean =
        smsSequence.get() == sequence &&
            state.mode == LoginMode.Phone &&
            state.phone == phoneDigits

    private companion object {
        const val LOCAL_SMS_COOLDOWN_SECONDS = 60
    }
}

private fun QrLoginChallenge?.sameAuthorityAs(expected: QrLoginChallenge): Boolean =
    this != null && key == expected.key && authorityEpoch == expected.authorityEpoch

internal fun AuthFailure.userFacingLoginMessage(): String = when (this) {
    AuthFailure.Network -> "网络连接失败，请稍后重试"
    AuthFailure.Timeout -> "请求超时，请稍后重试"
    AuthFailure.RateLimited -> "请求过于频繁，请稍后重试"
    AuthFailure.InvalidResponse -> "登录服务返回了无法识别的数据"
    is AuthFailure.ProviderFailure -> message?.takeIf(String::isNotBlank)
        ?: code?.let { "登录服务错误（$it）" }
        ?: "登录服务暂时不可用"
    AuthFailure.InvalidCredentials -> "登录凭据已失效，请重新登录"
    AuthFailure.ChallengeExpired -> "登录挑战已过期，请重新获取"
    is AuthFailure.RiskVerificationRequired -> "需要完成服务商风险验证后继续"
    is AuthFailure.DeviceValidationRequired -> "需要完成设备验证后继续"
    AuthFailure.SecureValidationUnavailable -> "当前无法安全验证已保存登录状态，请重新登录"
    AuthFailure.SessionExpired,
    AuthFailure.ReAuthRequired,
    AuthFailure.ProviderSessionRevoked,
    AuthFailure.RemoteDeviceKick,
    -> "登录状态已失效，请重新登录"
    AuthFailure.AccessDenied -> "登录请求被服务商拒绝"
    AuthFailure.AccountIdentityMismatch -> "账号身份校验不一致，请重新登录"
}
