package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.BuildConfig

/**
 * Scoped Debug-only, non-identifying timing markers. A JVM unit test's
 * Android Log stub may throw; logging must never affect mutation semantics.
 */
internal object FavoriteLatencyLog {
    fun nowMs(): Long = System.nanoTime() / 1_000_000L

    fun emit(message: () -> String) {
        if (BuildConfig.DEBUG) runCatching {
            android.util.Log.d("FavoriteLatency", message())
        }
    }
}
