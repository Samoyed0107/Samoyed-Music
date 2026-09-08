package com.wenking.samoyedmusic.feature.account.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginUiStateTest {
    @Test
    fun initialMode_isQrWaiting() {
        val state = LoginUiState()

        assertEquals(LoginMode.Qr, state.mode)
        assertEquals(FakeQrStatus.Waiting, state.qrStatus)
        assertTrue(LoginCopy.qrTitle in LoginCopy.visibleContent(state.mode))
    }

    @Test
    fun qrAndPhoneModes_switchWithoutMixingTheirContent() {
        val qrContent = LoginCopy.visibleContent(LoginMode.Qr)
        val phoneState = LoginUiState().selectMode(LoginMode.Phone)
        val phoneContent = LoginCopy.visibleContent(phoneState.mode)

        assertEquals(LoginMode.Phone, phoneState.mode)
        assertTrue(LoginCopy.qrTitle in qrContent)
        assertFalse(LoginCopy.phonePlaceholder in qrContent)
        assertFalse(LoginCopy.verificationPlaceholder in qrContent)
        assertTrue(LoginCopy.phonePlaceholder in phoneContent)
        assertTrue(LoginCopy.verificationPlaceholder in phoneContent)
        assertFalse(LoginCopy.qrTitle in phoneContent)
        assertFalse(LoginCopy.qrWaiting in phoneContent)
    }

    @Test
    fun phoneField_keepsOnlyElevenDigitsAndDrivesRequestCodeState() {
        val incomplete = LoginUiState(mode = LoginMode.Phone).updatePhone("138-0013")
        val complete = incomplete.updatePhone("138 0013 8000 extra 42")

        assertEquals("1380013", incomplete.phone)
        assertFalse(incomplete.canRequestCode)
        assertEquals("13800138000", complete.phone)
        assertTrue(complete.canRequestCode)
    }

    @Test
    fun verificationCode_keepsOnlySixDigitsAndControlsLoginEnablement() {
        val phoneReady = LoginUiState(mode = LoginMode.Phone).updatePhone("13800138000")
        val incomplete = phoneReady.updateVerificationCode("12a34")
        val complete = incomplete.updateVerificationCode("12a345678")

        assertEquals("1234", incomplete.verificationCode)
        assertFalse(incomplete.canLogin)
        assertEquals("123456", complete.verificationCode)
        assertTrue(complete.canLogin)
    }

    @Test
    fun requestCode_isLocalCountdownOnly() {
        val requested = LoginUiState(mode = LoginMode.Phone)
            .updatePhone("13800138000")
            .requestFakeCode()

        assertEquals(LoginUiState.FAKE_CODE_COUNTDOWN_SECONDS, requested.requestCodeSecondsRemaining)
        assertFalse(requested.canRequestCode)
        assertEquals(
            LoginUiState.FAKE_CODE_COUNTDOWN_SECONDS - 1,
            requested.tickFakeCodeCountdown().requestCodeSecondsRemaining,
        )
    }

    @Test
    fun fakeSubmission_invokesSuccessCallbackOnlyForValidForm() {
        var successCount = 0
        val invalid = LoginUiState(mode = LoginMode.Phone)
            .updatePhone("13800138000")
            .updateVerificationCode("123")
        val valid = invalid.updateVerificationCode("123456")

        assertFalse(invalid.submitFakeLogin { successCount += 1 })
        assertEquals(0, successCount)
        assertTrue(valid.submitFakeLogin { successCount += 1 })
        assertEquals(1, successCount)
    }

    @Test
    fun fakeQrLifecycle_supportsConfirmExpireAndRefresh() {
        val confirming = LoginUiState().markFakeQrScanned()
        val expired = confirming.expireFakeQr()
        val refreshed = expired.refreshFakeQr()

        assertEquals(FakeQrStatus.Confirming, confirming.qrStatus)
        assertEquals(FakeQrStatus.Expired, expired.qrStatus)
        assertEquals(FakeQrStatus.Waiting, refreshed.qrStatus)
    }

    @Test
    fun loginContract_excludesThirdPartyPasswordPromotionAndAutoCreationCopy() {
        val allVisibleCopy = LoginMode.entries
            .flatMap(LoginCopy::visibleContent)
            .joinToString(separator = "\n")
        val prohibitedCopy = listOf(
            "微信",
            "WeChat",
            "QQ",
            "密码登录",
            "会员",
            "未注册的手机号验证后将自动创建账户",
        )

        assertEquals(setOf(LoginMode.Qr, LoginMode.Phone), LoginMode.entries.toSet())
        prohibitedCopy.forEach { copy -> assertFalse(copy in allVisibleCopy) }
    }
}
