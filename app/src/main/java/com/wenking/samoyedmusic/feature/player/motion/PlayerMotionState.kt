package com.wenking.samoyedmusic.feature.player.motion

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import com.wenking.samoyedmusic.feature.player.PlayerDismissGestureContract

/** Short lived visual state. Route and playback commands are always owned by their existing callers. */
@Stable
internal class PlayerMotionState {
    var progress by mutableFloatStateOf(0f)
        private set
    var target by mutableFloatStateOf(0f)
        private set
    var active by mutableStateOf(false)
        private set
    var dragging by mutableStateOf(false)
        private set
    var epoch by mutableIntStateOf(0)
        private set
    var window by mutableStateOf<Rect?>(null)
        private set
    var miniBounds by mutableStateOf<Rect?>(null)
    var miniArtwork by mutableStateOf<Rect?>(null)
    var fullArtwork by mutableStateOf<Rect?>(null)
    private var fullRoute = false
    private var opening = false

    val ready: Boolean get() = window.valid() && miniBounds.valid() && miniArtwork.valid() && fullArtwork.valid()
    val containerBounds: Rect? get() = interpolate(miniBounds, window)
    val artworkBounds: Rect? get() = interpolate(miniArtwork, fullArtwork)

    private fun interpolate(start: Rect?, end: Rect?): Rect? =
        if (start.valid() && end.valid()) lerp(start!!, end!!, progress) else null

    fun open() {
        if (fullRoute || (opening && target == 1f)) return
        opening = true
        target = 1f
        active = miniBounds.valid() && miniArtwork.valid()
        dragging = false
        epoch++
    }

    fun routeChanged(full: Boolean, immersive: Boolean, miniAllowed: Boolean) {
        val wasFull = fullRoute
        fullRoute = full
        when {
            immersive -> snapToRoute()
            full && opening -> { opening = false; target = 1f }
            full && !wasFull -> snapToRoute()
            !full && wasFull && miniAllowed && ready -> {
                opening = false
                active = true
                dragging = false
                target = 0f
                epoch++
            }
            !full -> snapToRoute()
        }
    }

    fun advance(version: Int, value: Float) {
        if (version == epoch && active) progress = value.coerceIn(0f, 1f)
    }

    fun finish(version: Int) {
        if (version != epoch) return
        target = if (fullRoute) 1f else 0f
        progress = target
        active = false
        dragging = false
    }

    fun startDrag() {
        if (!fullRoute || !ready) return
        epoch++
        opening = false
        active = true
        dragging = true
    }

    fun dragBy(deltaPx: Float): Float {
        if (!dragging) startDrag()
        if (!dragging) return 0f
        val travel = window!!.height
        val previous = progress
        progress = (progress - deltaPx / travel).coerceIn(0f, 1f)
        return (previous - progress) * travel
    }

    /** Returns the navigation decision synchronously; the caller dispatches it before visual settling. */
    fun release(velocity: Float, minimumVelocity: Float, minimumTravel: Float): Boolean {
        if (!dragging) return false
        val distance = (1f - progress) * (window?.height ?: 0f)
        val dismiss = progress <= 1f - PlayerDismissGestureContract.positionThresholdFraction ||
            (distance >= minimumTravel && velocity >= minimumVelocity)
        dragging = false
        target = if (dismiss) 0f else 1f
        epoch++
        return dismiss
    }

    fun cancelDrag() {
        if (!dragging) return
        dragging = false
        target = if (fullRoute) 1f else 0f
        epoch++
    }

    fun updateWindow(bounds: Rect) {
        if (window != null && window != bounds) {
            miniBounds = null
            miniArtwork = null
            fullArtwork = null
            snapToRoute()
        }
        window = bounds
    }

    fun snapToRoute() {
        epoch++
        progress = if (fullRoute) 1f else 0f
        target = progress
        opening = false
        active = false
        dragging = false
    }
}

private fun Rect?.valid(): Boolean = this != null && width > 0f && height > 0f &&
    left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()
