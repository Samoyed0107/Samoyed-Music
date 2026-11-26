package com.wenking.samoyedmusic.core.design

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptivePlayerOverlayPolicyTest {
    @Test fun phonePortraitUsesBottomSheet() {
        assertTrue(playerPaneFromBottom(393.dp, 852.dp))
        assertTrue(playerPaneFromBottom(360.dp, 740.dp))
    }
    @Test fun wideOrShortWindowsKeepSidePane() {
        assertFalse(playerPaneFromBottom(1200.dp, 800.dp))
        assertFalse(playerPaneFromBottom(768.dp, 1024.dp))
        assertFalse(playerPaneFromBottom(852.dp, 393.dp))
        assertFalse(playerPaneFromBottom(500.dp, 420.dp))
    }
}
