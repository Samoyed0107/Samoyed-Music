package com.wenking.samoyedmusic.feature.splash

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SamoyedBrandSplashMotionTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun logoPersistsDuringRevealAndHold_thenExitsAfterFrozenMotion() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { SamoyedBrandSplash() }

        composeRule.onNodeWithContentDescription("Samoyed Music").assertExists()
        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Samoyed Music").assertExists()

        // 380ms reveal + 240ms hold + 220ms fade, with a frame of scheduling slack.
        composeRule.mainClock.advanceTimeBy(510L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Samoyed Music").assertDoesNotExist()
    }
}
