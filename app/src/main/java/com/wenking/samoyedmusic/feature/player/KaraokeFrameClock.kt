package com.wenking.samoyedmusic.feature.player

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.isActive
import kotlin.math.abs

/**
 * Separates the authoritative Media3 350ms snapshot from the lyric-only display clock.
 * Never changes Media3 sampling, the shared PlayerUiState or the playback owner.
 */
internal class KaraokeTimeInterpolator {
    private var initialized = false
    private var playing = false
    private var lastReportedMs = 0L
    private var anchorMs = 0L
    private var anchorNanos = 0L

    fun reconcile(reportedMs: Long, isPlaying: Boolean, nowNanos: Long) {
        val safe = reportedMs.coerceAtLeast(0L)
        if (!initialized || !isPlaying || !playing) {
            initialized = true
            playing = isPlaying
            lastReportedMs = safe
            anchorMs = safe
            anchorNanos = nowNanos
            return
        }
        if (safe != lastReportedMs) {
            val predicted = positionAt(nowNanos)
            val error = safe - predicted
            // A seek/skip snaps to its true position. Small controller delivery
            // jitter receives a bounded correction, never a 350ms jump.
            anchorMs = if (abs(error) > 140L) safe else predicted + error.coerceIn(-28L, 28L)
            anchorNanos = nowNanos
            lastReportedMs = safe
        }
        playing = isPlaying
    }

    fun positionAt(nowNanos: Long): Long {
        if (!initialized) return 0L
        if (!playing) return anchorMs
        val elapsed = ((nowNanos - anchorNanos).coerceAtLeast(0L) / 1_000_000L)
        return (anchorMs + elapsed).coerceAtLeast(0L)
    }
}

/**
 * Only the ACTIVE karaoke text reads this State, and only inside drawWithCache's
 * onDrawWithContent. 60/120Hz lyric paint updates do not recompose PlayerUiState,
 * the player controls, the LazyColumn, or unrelated destinations.
 */
@Composable
internal fun rememberKaraokeFramePosition(
    playbackPositionMs: Long,
    isPlaying: Boolean,
    lyricIdentity: Any,
): State<Long> {
    val model = remember(lyricIdentity) { KaraokeTimeInterpolator() }
    val output = remember(lyricIdentity) { mutableLongStateOf(playbackPositionMs) }
    SideEffect {
        val now = SystemClock.elapsedRealtimeNanos()
        model.reconcile(playbackPositionMs, isPlaying, now)
        if (!isPlaying) output.longValue = model.positionAt(now)
    }
    LaunchedEffect(lyricIdentity, isPlaying) {
        if (isPlaying) {
            while (isActive) {
                withFrameNanos {
                    output.longValue = model.positionAt(SystemClock.elapsedRealtimeNanos())
                }
            }
        } else {
            output.longValue = model.positionAt(SystemClock.elapsedRealtimeNanos())
        }
    }
    return output
}
