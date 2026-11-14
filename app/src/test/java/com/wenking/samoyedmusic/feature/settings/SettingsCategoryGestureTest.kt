package com.wenking.samoyedmusic.feature.settings

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsCategoryGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectedPillDragCommitsOnlyOnReleaseAndCancelKeepsContent() {
        val selected = mutableStateOf(SettingsCategory.Playback)
        val commits = mutableListOf<SettingsCategory>()
        compose.setContent {
            SettingsCategoryNavigation(
                SettingsCategory.frozenOrder, selected.value,
                { selected.value = it; commits += it },
                Modifier.width(240.dp).height(560.dp),
            )
        }
        val playback = compose.onNodeWithContentDescription("设置分类：播放")
        playback.performTouchInput {
            down(center)
            moveTo(center + Offset(0f, 70.dp.toPx()))
        }
        compose.runOnIdle { assertEquals(emptyList<SettingsCategory>(), commits) }
        playback.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(SettingsCategory.SoundEffects), commits) }
        val sound = compose.onNodeWithContentDescription("设置分类：音效")
        sound.performTouchInput {
            down(center)
            moveTo(center + Offset(0f, 65.dp.toPx()))
            cancel()
        }
        compose.runOnIdle { assertEquals(listOf(SettingsCategory.SoundEffects), commits) }
    }

    @Test fun accessibleClickCommitsImmediately() {
        val commits = mutableListOf<SettingsCategory>()
        compose.setContent {
            SettingsCategoryNavigation(SettingsCategory.frozenOrder, SettingsCategory.Playback,
                { commits += it }, Modifier.width(240.dp).height(560.dp))
        }
        compose.onNodeWithContentDescription("设置分类：关于").performClick()
        compose.runOnIdle { assertEquals(listOf(SettingsCategory.About), commits) }
    }
}
