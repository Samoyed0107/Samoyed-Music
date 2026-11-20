package com.wenking.samoyedmusic.playback

import android.util.Log
import com.wenking.samoyedmusic.BuildConfig

/**
 * Debug-only, payload-free Cloud A->B handoff evidence.
 * Do NOT add media URLs, request headers, account/session identity, song names or exception messages.
 */
internal object CloudABTrace {
    private const val TAG = "CloudABTrace"
    private val safeWord = Regex("[a-zA-Z0-9_-]{1,36}")

    fun emit(
        step: String,
        occurrenceId: PlaybackQueueEntryId? = null,
        attempt: Long? = null,
        generation: Long? = null,
        state: String? = null,
        backend: String? = null,
        playWhenReady: Boolean? = null,
        positionMs: Long? = null,
        elapsedMs: Long? = null,
        httpStatus: Int? = null,
    ) {
        if (!BuildConfig.DEBUG) return
        runCatching { Log.d(TAG, format(
            step, occurrenceId, attempt, generation, state, backend,
            playWhenReady, positionMs, elapsedMs, httpStatus,
        )) }
    }

    internal fun format(
        step: String,
        occurrenceId: PlaybackQueueEntryId? = null,
        attempt: Long? = null,
        generation: Long? = null,
        state: String? = null,
        backend: String? = null,
        playWhenReady: Boolean? = null,
        positionMs: Long? = null,
        elapsedMs: Long? = null,
        httpStatus: Int? = null,
    ): String {
        fun word(value: String?) = value?.takeIf(safeWord::matches) ?: "-"
        // Hash the occurrence identifier; it is only needed to correlate events.
        val opaqueOccurrence = occurrenceId?.value?.hashCode()?.toUInt()?.toString(16) ?: "-"
        return "step=${word(step)} occurrence=$opaqueOccurrence attempt=${attempt ?: "-"} " +
            "generation=${generation ?: "-"} state=${word(state)} backend=${word(backend)} " +
            "wpr=${playWhenReady ?: "-"} pos=${positionMs ?: "-"} " +
            "elapsed=${elapsedMs ?: "-"} http=${httpStatus ?: "-"}"
    }
}
