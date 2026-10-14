package com.wenking.samoyedmusic.playback

import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.DecoderReuseEvaluation

/** Debug-only renderer facts; no titles, identity, URL, headers or payload are logged. */
@UnstableApi
internal class SharedAudioRuntimeDiagnostics : AnalyticsListener {
    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        Log.i("SharedAudioRuntime", "audio_decoder_initialized=true")
    }
    override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, evaluation: DecoderReuseEvaluation?) {
        val mime = if (format.sampleMimeType == "audio/raw") "pcm" else "encoded"
        Log.i("SharedAudioRuntime", "input=$mime rate=${format.sampleRate} channels=${format.channelCount}")
    }
    override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
        Log.i("SharedAudioRuntime", "audio_sink_position_advancing=true")
    }
    override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, counters: DecoderCounters) {
        counters.ensureUpdated()
        Log.i("SharedAudioRuntime", "audio_disabled rendered=${counters.renderedOutputBufferCount} skipped=${counters.skippedOutputBufferCount}")
    }
}
