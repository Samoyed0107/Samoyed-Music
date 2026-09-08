package com.wenking.samoyedmusic.feature.account.login

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LoginScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun initialMode_isQrAndContentIsMutuallyExclusive() {
        setLoginContent()

        composeRule.onNodeWithText(LoginCopy.qrMode).assertIsSelected()
        composeRule.onNodeWithText(LoginCopy.qrTitle).assertIsDisplayed()
        composeRule.onNodeWithText(LoginCopy.qrWaiting).assertIsDisplayed()
        composeRule.onNodeWithText(LoginCopy.phonePlaceholder).assertDoesNotExist()
        composeRule.onNodeWithText(LoginCopy.verificationPlaceholder).assertDoesNotExist()
    }

    @Test
    fun qrConfirming_exposesSuccessAndExpiryAndInvokesSuccessExactlyOnce() {
        var successCount = 0
        setLoginContent(onLoginSuccess = { successCount += 1 })

        composeRule.onNodeWithText("模拟扫码").performClick()

        composeRule.onNodeWithText(LoginCopy.qrConfirming).assertIsDisplayed()
        composeRule.onNodeWithText("模拟确认登录").assertIsDisplayed()
        composeRule.onNodeWithText("模拟过期").assertIsDisplayed()
        composeRule.onNodeWithText("模拟确认登录").performClick()

        composeRule.runOnIdle { assertEquals(1, successCount) }
    }

    @Test
    fun qrExpiryAndRefresh_preserveTheDeterministicFailurePath() {
        setLoginContent()

        composeRule.onNodeWithText("模拟扫码").performClick()
        composeRule.onNodeWithText("模拟过期").performClick()

        composeRule.onNodeWithText(LoginCopy.qrExpired).assertIsDisplayed()
        composeRule.onNodeWithText("刷新二维码").performClick()
        composeRule.onNodeWithText(LoginCopy.qrWaiting).assertIsDisplayed()
    }

    @Test
    fun modeSwitch_replacesQrWithPhoneForm() {
        setLoginContent()

        composeRule.onNodeWithText(LoginCopy.phoneMode).performClick()

        composeRule.onNode(hasText(LoginCopy.phoneMode) and hasClickAction()).assertIsSelected()
        composeRule.onNodeWithText(LoginCopy.qrTitle).assertDoesNotExist()
        composeRule.onNodeWithText(LoginCopy.regionCode).assertIsDisplayed()
        composeRule.onNodeWithText(LoginCopy.phonePlaceholder).assertIsDisplayed()
        composeRule.onNodeWithText(LoginCopy.verificationPlaceholder).assertIsDisplayed()
    }

    @Test
    fun validPhoneAndVerificationCode_enableFakeLoginCallback() {
        var successCount = 0
        setLoginContent(onLoginSuccess = { successCount += 1 })
        composeRule.onNodeWithText(LoginCopy.phoneMode).performClick()

        composeRule.onNodeWithText(LoginCopy.login).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("手机号").performTextInput("13800138000")
        composeRule.onNodeWithText(LoginCopy.requestCode).assertIsEnabled()
        composeRule.onNodeWithContentDescription("验证码").performTextInput("123456")
        composeRule.onNodeWithText(LoginCopy.login).assertIsEnabled().performClick()

        composeRule.runOnIdle { assertEquals(1, successCount) }
    }

    @Test
    fun prohibitedLoginModesAndAutoCreationCopy_areAbsent() {
        setLoginContent()

        listOf(
            "微信",
            "WeChat",
            "QQ",
            "密码登录",
            "未注册的手机号验证后将自动创建账户",
        ).forEach { prohibited ->
            composeRule.onNodeWithText(prohibited, substring = true).assertDoesNotExist()
        }
    }

    private fun setLoginContent(onLoginSuccess: () -> Unit = {}) {
        composeRule.setContent {
            KugouConceptTheme {
                LoginScreen(
                    onBack = {},
                    onLoginSuccess = onLoginSuccess,
                )
            }
        }
    }
}
