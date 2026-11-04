package com.wenking.samoyedmusic.feature.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OwnedPlaylistDragHandleInteractionTest {
    @get:Rule val rule = createComposeRule()

    @Test fun directTouchDragContinuesAcrossRecomposition() {
        var deltas = 0
        var started = 0
        rule.setContent {
            var revision by remember { mutableIntStateOf(0) }
            MaterialTheme {
                OwnedPlaylistDragHandle(
                    id = "123",
                    authority = "standard:account-a",
                    enabled = true,
                    onStart = { started++ },
                    onDelta = { deltas++; revision++ },
                    onEnd = {},
                )
            }
        }
        rule.onNodeWithTag("owned-playlist-drag-123").performTouchInput {
            down(center)
            moveBy(Offset(0f, 75f))
            moveBy(Offset(0f, 75f))
            moveBy(Offset(0f, 75f))
            up()
        }
        rule.runOnIdle {
            assertEquals(1, started)
            assertTrue("drag should survive live-state recomposition", deltas >= 2)
        }
    }

    @Test fun disabledHandleNeverAdmitsDrag() {
        var started = 0
        var deltas = 0
        rule.setContent {
            MaterialTheme {
                OwnedPlaylistDragHandle(
                    id = "456",
                    authority = "lite:account-b",
                    enabled = false,
                    onStart = { started++ },
                    onDelta = { deltas++ },
                    onEnd = {},
                )
            }
        }
        rule.onNodeWithTag("owned-playlist-drag-456").performTouchInput {
            down(center)
            moveBy(Offset(0f, 80f))
            up()
        }
        rule.runOnIdle {
            assertEquals(0, started)
            assertEquals(0, deltas)
        }
    }
}
