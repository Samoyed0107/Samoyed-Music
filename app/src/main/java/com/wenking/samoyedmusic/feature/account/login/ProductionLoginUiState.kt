package com.wenking.samoyedmusic.feature.account.login

import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.QrChallengeStatus
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge

sealed interface SmsSendUiState {
    data object Idle : SmsSendUiState
    data object Sending : SmsSendUiState
    data class Sent(
        val resendAfterSeconds: Int?,
        val cooldownDeadlineMillis: Long? = null,
    ) : SmsSendUiState
    data class Failed(val error: AuthFailure) : SmsSendUiState
}

data class ProductionLoginUiState(
    val mode: LoginMode = LoginMode.Qr,
    val phone: String = "",
    val verificationCode: String = "",
    val qrChallenge: QrLoginChallenge? = null,
    val qrStatus: QrChallengeStatus = QrChallengeStatus.Waiting,
    val smsSendState: SmsSendUiState = SmsSendUiState.Idle,
    val submitting: Boolean = false,
    val error: AuthFailure? = null,
) {
    val parsedPhone: MainlandChinaPhone?
        get() = MainlandChinaPhone.parse(phone)

    val canRequestSmsCode: Boolean
        get() = parsedPhone != null && when (val send = smsSendState) {
            SmsSendUiState.Idle,
            is SmsSendUiState.Failed,
            -> true
            SmsSendUiState.Sending -> false
            is SmsSendUiState.Sent -> send.resendAfterSeconds == null || send.resendAfterSeconds <= 0
        }

    val providerResendAfterSeconds: Int?
        get() = (smsSendState as? SmsSendUiState.Sent)?.resendAfterSeconds

    val canSubmitSmsLogin: Boolean
        get() = parsedPhone != null && verificationCode.length == VERIFICATION_CODE_DIGIT_COUNT && !submitting

    val canRefreshQr: Boolean
        get() = qrStatus == QrChallengeStatus.Expired

    val qrStatusText: String
        get() = when (qrStatus) {
            QrChallengeStatus.Waiting -> LoginCopy.qrWaiting
            QrChallengeStatus.ScannedAwaitingConfirmation -> LoginCopy.qrConfirming
            QrChallengeStatus.Expired -> LoginCopy.qrExpired
            QrChallengeStatus.Authorized -> "已授权，正在建立登录会话"
        }

    fun selectMode(selected: LoginMode): ProductionLoginUiState = copy(mode = selected, error = null)

    fun updatePhone(value: String): ProductionLoginUiState = copy(
        phone = value.filter(Char::isDigit).take(PHONE_DIGIT_COUNT),
        error = null,
    )

    fun updateVerificationCode(value: String): ProductionLoginUiState = copy(
        verificationCode = value.filter(Char::isDigit).take(VERIFICATION_CODE_DIGIT_COUNT),
        error = null,
    )

    companion object {
        const val PHONE_DIGIT_COUNT = 11
        const val VERIFICATION_CODE_DIGIT_COUNT = 6
    }
}
