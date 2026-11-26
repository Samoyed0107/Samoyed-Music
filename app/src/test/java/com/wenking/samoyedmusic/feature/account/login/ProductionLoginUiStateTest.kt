package com.wenking.samoyedmusic.feature.account.login

import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.QrChallengeStatus
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionLoginUiStateTest {
    @Test
    fun qrPresentation_isDrivenByProviderChallengeState_notSimulation() {
        val challenge = QrLoginChallenge("key-1", "payload-1")
        val waiting = ProductionLoginUiState(qrChallenge = challenge, qrStatus = QrChallengeStatus.Waiting)
        val scanned = waiting.copy(qrStatus = QrChallengeStatus.ScannedAwaitingConfirmation)
        val expired = waiting.copy(qrStatus = QrChallengeStatus.Expired)

        assertEquals(LoginCopy.qrWaiting, waiting.qrStatusText)
        assertEquals(LoginCopy.qrConfirming, scanned.qrStatusText)
        assertEquals(LoginCopy.qrExpired, expired.qrStatusText)
        assertTrue(expired.canRefreshQr)
    }

    @Test
    fun mainlandPhoneAndVerificationCode_areTransientValidatedInputs() {
        val state = ProductionLoginUiState(mode = LoginMode.Phone)
            .updatePhone("138 0013 8000")
            .updateVerificationCode("12a3456")

        assertEquals(MainlandChinaPhone.parse("13800138000"), state.parsedPhone)
        assertEquals("123456", state.verificationCode)
        assertTrue(state.canSubmitSmsLogin)
    }

    @Test
    fun resendAvailability_isNotManufacturedByLocalCountdown() {
        val base = ProductionLoginUiState(mode = LoginMode.Phone).updatePhone("13800138000")
        val sending = base.copy(smsSendState = SmsSendUiState.Sending)
        val acceptedWithoutProviderRetry = base.copy(smsSendState = SmsSendUiState.Sent(resendAfterSeconds = null))
        val acceptedWithProviderRetry = base.copy(smsSendState = SmsSendUiState.Sent(resendAfterSeconds = 30))

        assertTrue(base.canRequestSmsCode)
        assertFalse(sending.canRequestSmsCode)
        assertTrue(acceptedWithoutProviderRetry.canRequestSmsCode)
        assertFalse(acceptedWithProviderRetry.canRequestSmsCode)
        assertEquals(30, acceptedWithProviderRetry.providerResendAfterSeconds)
    }

    @Test
    fun productionUiPreservesProviderFailure_withoutInventingSmsCodeMeaning() {
        val failure = AuthFailure.ProviderFailure(29999, "provider message")
        val state = ProductionLoginUiState(error = failure)

        assertEquals(failure, state.error)
        assertFalse(state.error is AuthFailure.InvalidCredentials)
    }

    @Test
    fun productionLoginScreen_hasNoSimulationPath_andWiresRealPhoneOperations() {
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/account/login/ProductionLoginScreen.kt").readText()

        listOf(
            "模拟扫码",
            "模拟确认登录",
            "requestFakeCode",
            "submitFakeLogin",
            "FakeQrArtwork",
        ).forEach { prohibited -> assertFalse(screen.contains(prohibited)) }
        assertTrue(screen.contains("LoginMode.Qr -> ProductionQrLoginContent"))
        assertTrue(screen.contains("LoginMode.Phone -> ProductionPhoneLoginContent"))
        assertTrue(screen.contains("selected == LoginMode.Qr || owner.phoneLoginEnabled"))
        assertTrue(screen.contains("PadLibrarySegmentedControl("))
        assertTrue(screen.contains("onRequestCode = { scope.launch { owner.sendSmsCode() } }"))
        assertTrue(screen.contains("onLogin = { scope.launch { owner.submitSmsLogin() } }"))
    }

    @Test
    fun productionLoginScreen_isScrollableAndBringsFocusedFieldsAboveIme_withoutAutoFocus() {
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/account/login/ProductionLoginScreen.kt").readText()

        assertTrue(screen.contains("BoxWithConstraints("))
        assertTrue(screen.contains(".imePadding()"))
        assertTrue(screen.contains(".verticalScroll(loginScrollState)"))
        assertTrue(screen.contains(".align(Alignment.TopCenter)"))
        assertTrue(screen.contains("BringIntoViewRequester()"))
        assertTrue(screen.contains(".bringIntoViewRequester(phoneBringIntoViewRequester)"))
        assertTrue(screen.contains(".bringIntoViewRequester(codeBringIntoViewRequester)"))
        assertTrue(screen.contains(".onFocusChanged { focused ->"))
        assertTrue(screen.contains("phoneBringIntoViewRequester.bringIntoView()"))
        assertTrue(screen.contains("codeBringIntoViewRequester.bringIntoView()"))
        assertFalse(screen.contains(".requestFocus()"))
    }
}
