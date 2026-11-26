package com.wenking.samoyedmusic.feature.settings

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class SettingsSelectionMotionTest {
    @Test fun phoneUnderlineInterpolatesAcrossAllEightMeasuredTabs() {
        val categories = SettingsCategory.frozenOrder
        assertEquals(8, categories.size)
        val measured = categories.mapIndexed { index, category ->
            category to (index * 80f to 60)
        }.toMap()
        assertEquals(30f, settingsTabIndicatorCenter(categories, measured, 0f)!!, 0.01f)
        assertEquals(70f, settingsTabIndicatorCenter(categories, measured, 0.5f)!!, 0.01f)
        assertEquals(590f, settingsTabIndicatorCenter(categories, measured, 7f)!!, 0.01f)
        assertEquals(590f, settingsTabIndicatorCenter(categories, measured, 20f)!!, 0.01f)
        assertNull(settingsTabIndicatorCenter(emptyList(), emptyMap(), 0f))
    }

    private val bounds = mapOf(
        SettingsCategory.Playback to Rect(0f, -35f, 200f, 17f),
        SettingsCategory.SoundEffects to Rect(0f, 25f, 200f, 95f),
        SettingsCategory.About to Rect(0f, 103f, 200f, 155f),
    )
    @Test fun draggingPreviewsMeasuredItemsWithoutACommitUntilRelease() {
        val started = beginSettingsDrag(SettingsCategory.Playback, 0f, bounds)!!
        val moved = moveSettingsDrag(started, 124f, bounds)
        assertEquals(SettingsCategory.Playback, moved.origin)
        assertEquals(SettingsCategory.About, moved.hovered)
        assertEquals(115f, moved.centerY, 0.01f)
        assertEquals(SettingsCategory.About, finishSettingsDrag(moved, cancelled = false))
    }
    @Test fun cancellationAndLostGeometryNeverCommitPreviewCategory() {
        val started = beginSettingsDrag(SettingsCategory.SoundEffects, 50f, bounds)!!
        val moved = moveSettingsDrag(started, 130f, bounds)
        assertNull(finishSettingsDrag(moved, cancelled = true))
        assertNull(beginSettingsDrag(SettingsCategory.Playback, 500f, bounds))
        assertNull(finishSettingsDrag(moveSettingsDrag(moved, 100f, emptyMap()), cancelled = false))
    }
    @Test fun unequalRowsAndScrollOffsetDetermineNearestReleaseTarget() {
        val started = beginSettingsDrag(SettingsCategory.Playback, 0f, bounds)!!
        val moved = moveSettingsDrag(started, 55f, bounds)
        assertEquals(SettingsCategory.SoundEffects, finishSettingsDrag(moved, cancelled = false))
    }
}
