package com.wenking.samoyedmusic.feature.player

import androidx.compose.ui.geometry.Rect
import com.wenking.samoyedmusic.feature.player.motion.PlayerMotionState
import org.junit.Assert.*
import org.junit.Test

class PlayerMotionStateTest {
    private fun measured() = PlayerMotionState().apply {
        updateWindow(Rect(0f, 24f, 1200f, 824f))
        miniBounds = Rect(50f, 740f, 1150f, 800f)
        miniArtwork = Rect(66f, 750f, 106f, 790f)
        fullArtwork = Rect(100f, 160f, 500f, 560f)
    }

    @Test fun measuredGeometryInterpolatesInOneWindowSpace() {
        val motion = measured()
        motion.open()
        motion.routeChanged(true, false, false)
        motion.advance(motion.epoch, 0.5f)
        assertEquals(Rect(25f, 382f, 1175f, 812f), motion.containerBounds)
        assertEquals(Rect(83f, 455f, 303f, 675f), motion.artworkBounds)
    }

    @Test fun immediateBackReversesFromCurrentProgressAndRejectsOldCompletion() {
        val motion = measured()
        motion.open()
        motion.routeChanged(true, false, false)
        val opening = motion.epoch
        motion.advance(opening, 0.25f)
        motion.routeChanged(false, false, true)
        assertTrue(motion.active)
        assertEquals(0f, motion.target, 0f)
        assertEquals(0.25f, motion.progress, 0f)
        motion.finish(opening)
        assertTrue(motion.active)
        motion.finish(motion.epoch)
        assertFalse(motion.active)
        assertEquals(0f, motion.progress, 0f)
    }

    @Test fun repeatedOpenDoesNotRestartCurrentFlight() {
        val motion = measured()
        motion.open()
        motion.routeChanged(true, false, false)
        motion.advance(motion.epoch, 0.4f)
        val version = motion.epoch
        motion.open()
        assertEquals(version, motion.epoch)
        assertEquals(0.4f, motion.progress, 0f)
    }

    @Test fun downwardDragAndReverseTrackFingerAndCancelDoesNotRequestDismiss() {
        val motion = measured()
        motion.routeChanged(true, false, false)
        motion.startDrag()
        motion.dragBy(240f)
        assertEquals(0.7f, motion.progress, 0.001f)
        motion.dragBy(-160f)
        assertEquals(0.9f, motion.progress, 0.001f)
        motion.cancelDrag()
        assertEquals(1f, motion.target, 0f)
        assertFalse(motion.dragging)
    }

    @Test fun releaseUsesExistingDistanceAndVelocityRulesWithoutWaitingForAnimation() {
        val motion = measured()
        motion.routeChanged(true, false, false)
        motion.startDrag()
        motion.dragBy(80f)
        assertFalse(motion.release(0f, 900f, 12f))
        motion.finish(motion.epoch)
        motion.startDrag()
        motion.dragBy(16f)
        assertTrue(motion.release(1000f, 900f, 12f))
        assertEquals(0f, motion.target, 0f)
    }

    @Test fun resizeDiscardsOldGeometryAndSnapsToRealRoute() {
        val motion = measured()
        motion.open()
        motion.routeChanged(true, false, false)
        motion.advance(motion.epoch, 0.5f)
        motion.updateWindow(Rect(0f, 24f, 800f, 1224f))
        assertFalse(motion.active)
        assertEquals(1f, motion.progress, 0f)
        assertNull(motion.miniBounds)
        assertNull(motion.fullArtwork)
    }

    @Test fun missingGeometryFallbackAndImmersiveLeaveNoOverlay() {
        val motion = PlayerMotionState()
        motion.open()
        motion.routeChanged(true, false, false)
        motion.snapToRoute()
        assertFalse(motion.active)
        assertEquals(1f, motion.progress, 0f)
        val measured = measured()
        measured.open()
        measured.routeChanged(true, false, false)
        measured.routeChanged(false, true, false)
        assertFalse(measured.active)
    }

    @Test fun navigatingToAnotherPageDoesNotRunCollapseOverUnrelatedContent() {
        val motion = measured()
        motion.routeChanged(true, false, false)
        motion.routeChanged(false, false, false)
        assertFalse(motion.active)
        assertEquals(0f, motion.progress, 0f)
    }

    @Test fun failedDismissNavigationSettlesBackToAuthoritativeFullRoute() {
        val motion = measured()
        motion.routeChanged(true, false, false)
        motion.startDrag()
        motion.dragBy(600f)
        assertTrue(motion.release(0f, 900f, 12f))
        // The callback could not pop (for example a restored root destination).
        motion.finish(motion.epoch)
        assertEquals(1f, motion.progress, 0f)
        assertFalse(motion.active)
    }
}
