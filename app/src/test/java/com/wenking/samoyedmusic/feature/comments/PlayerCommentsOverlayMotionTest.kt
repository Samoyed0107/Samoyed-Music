package com.wenking.samoyedmusic.feature.comments

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp")
class PlayerCommentsOverlayMotionTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun closingRemovesDismissLayerAfterPanelAndScrimExit() {
        var opened by mutableStateOf(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PlayerCommentsOverlay(
                isOpen = opened,
                title = "Motion Test",
                state = PlayerCommentsState.Unavailable,
                repliesState = PlayerRepliesState.Closed,
                onDismiss = { opened = false },
                onRetry = {},
                onSort = {},
                onAppend = {},
                onOpenReplies = {},
                onCloseReplies = {},
                onRetryReplies = {},
                onAppendReplies = {},
            )
        }

        composeRule.onNodeWithContentDescription("关闭评论").assertExists()
        composeRule.runOnIdle { opened = false }
        composeRule.mainClock.advanceTimeByFrame() // apply visibility change before measuring exit
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(320L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("关闭评论").assertDoesNotExist()
    }
}
