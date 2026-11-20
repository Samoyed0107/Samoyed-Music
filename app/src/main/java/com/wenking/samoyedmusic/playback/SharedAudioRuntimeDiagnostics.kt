package com.wenking.samoyedmusic.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.DecoderReuseEvaluation

/** Debug-only renderer facts; no titles, identity, URL, headers or payload are logged. */
@UnstableApi
internal class SharedAudioRuntimeDiagnostics : AnalyticsListener {
    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean,
    ) {
        if (mediaLoadData.dataType == C.DATA_TYPE_MEDIA) {
            CloudABTrace.emit("MEDIA_LOAD_ERROR", state = error.javaClass.simpleName,
                httpStatus = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode,
                elapsedMs = loadEventInfo.loadDurationMs)
        }
    }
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
