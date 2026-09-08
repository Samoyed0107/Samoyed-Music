package com.wenking.samoyedmusic.feature.account.login

enum class LoginMode(val label: String) {
    Qr(LoginCopy.qrMode),
    Phone(LoginCopy.phoneMode),
}

enum class FakeQrStatus {
    Waiting,
    Confirming,
    Expired,
}

data class LoginUiState(
    val mode: LoginMode = LoginMode.Qr,
    val phone: String = "",
    val verificationCode: String = "",
    val requestCodeSecondsRemaining: Int = 0,
    val qrStatus: FakeQrStatus = FakeQrStatus.Waiting,
) {
    val canRequestCode: Boolean
        get() = isValidMainlandPhone(phone) && requestCodeSecondsRemaining == 0

    val canLogin: Boolean
        get() = isValidMainlandPhone(phone) && isValidVerificationCode(verificationCode)

    fun selectMode(selectedMode: LoginMode): LoginUiState = copy(mode = selectedMode)

    fun updatePhone(value: String): LoginUiState = copy(
        phone = value.filter(Char::isDigit).take(PHONE_DIGIT_COUNT),
    )

    fun updateVerificationCode(value: String): LoginUiState = copy(
        verificationCode = value.filter(Char::isDigit).take(VERIFICATION_CODE_DIGIT_COUNT),
    )

    fun requestFakeCode(): LoginUiState = if (canRequestCode) {
        copy(requestCodeSecondsRemaining = FAKE_CODE_COUNTDOWN_SECONDS)
    } else {
        this
    }

    fun tickFakeCodeCountdown(): LoginUiState = copy(
        requestCodeSecondsRemaining = (requestCodeSecondsRemaining - 1).coerceAtLeast(0),
    )

    fun markFakeQrScanned(): LoginUiState = copy(qrStatus = FakeQrStatus.Confirming)

    fun expireFakeQr(): LoginUiState = copy(qrStatus = FakeQrStatus.Expired)

    fun refreshFakeQr(): LoginUiState = copy(qrStatus = FakeQrStatus.Waiting)

    fun submitFakeLogin(onLoginSuccess: () -> Unit): Boolean {
        if (!canLogin) return false
        onLoginSuccess()
        return true
    }

    companion object {
        const val PHONE_DIGIT_COUNT = 11
        const val VERIFICATION_CODE_DIGIT_COUNT = 6
        const val FAKE_CODE_COUNTDOWN_SECONDS = 60

        fun isValidMainlandPhone(value: String): Boolean =
            value.length == PHONE_DIGIT_COUNT &&
                value.firstOrNull() == '1' &&
                value[1] in '3'..'9' &&
                value.all(Char::isDigit)

        fun isValidVerificationCode(value: String): Boolean =
            value.length == VERIFICATION_CODE_DIGIT_COUNT && value.all(Char::isDigit)
    }
}

object LoginCopy {
    const val qrMode = "扫码登录"
    const val phoneMode = "手机号登录"
    const val brand = "Samoyed Music"
    const val qrTitle = "使用酷狗音乐 / 酷狗概念版扫码登录"
    const val qrWaiting = "二维码有效，请使用手机扫码"
    const val qrConfirming = "已扫码，请在手机上确认"
    const val qrExpired = "二维码已过期"
    const val phoneTitle = "手机号登录"
    const val regionCode = "+86"
    const val phonePlaceholder = "请输入手机号"
    const val verificationPlaceholder = "请输入验证码"
    const val requestCode = "获取验证码"
    const val login = "登录"
    const val agreementPrefix = "登录即表示同意"
    const val userAgreement = "用户协议"
    const val privacyPolicy = "隐私政策"

    fun visibleContent(mode: LoginMode): Set<String> = buildSet {
        add(brand)
        add(qrMode)
        add(phoneMode)
        when (mode) {
            LoginMode.Qr -> {
                add(qrTitle)
                add(qrWaiting)
            }

            LoginMode.Phone -> {
                add(phoneTitle)
                add(regionCode)
                add(phonePlaceholder)
                add(verificationPlaceholder)
                add(requestCode)
                add(login)
            }
        }
        add(agreementPrefix)
        add(userAgreement)
        add(privacyPolicy)
    }
}
