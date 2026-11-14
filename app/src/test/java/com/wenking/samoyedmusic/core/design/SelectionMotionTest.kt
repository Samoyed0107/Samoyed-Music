package com.wenking.samoyedmusic.core.design

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class SelectionMotionTest {
    @Test fun indicatorUsesMeasuredTargetAndKeepsRequestedUnderlineShape() {
        assertEquals(Rect(102f, 55f, 130f, 58f), selectionIndicatorBounds(Rect(80f, 12f, 152f, 64f), 28f, 3f, 6f))
    }
    @Test fun unmeasuredOrInvalidTargetsDoNotLeaveAnOldIndicator() {
        assertNull(selectionIndicatorBounds(null))
        assertNull(selectionIndicatorBounds(Rect(0f, 0f, 0f, 48f)))
        assertNull(selectionIndicatorBounds(Rect(Float.NaN, 0f, 80f, 48f)))
    }
    @Test fun contentDirectionUsesDisplayedOrderAndUnknownSelectionDoesNotSlide() {
        val display = listOf("third", "first", "second")
        assertEquals(1, selectionDirection(display, "third", "first"))
        assertEquals(-1, selectionDirection(display, "second", "third"))
        assertEquals(0, selectionDirection(display, "absent", "third"))
        assertEquals(0, selectionDirection(display, "first", "first"))
    }
}
