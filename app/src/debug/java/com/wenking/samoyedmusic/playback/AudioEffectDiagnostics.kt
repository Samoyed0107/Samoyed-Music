package com.wenking.samoyedmusic.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Util
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import kotlin.math.*

/** Debug only: bounded PCM sampling, lifetime frame/failure counters, no song metadata. */
internal class AudioEffectDiagnostics(private val logger: (String) -> Unit = { Log.i("SamoyedDSP", it); Unit }) {
    var state = "DSP_READY_NO_FRAMES"; private set
    var processedFrames = 0L; private set
    var failures = 0L; private set
    var differenceRms = 0.0; private set
    var switchTimeNs = 0L; private set
    private var rate = 0; private var channels = 0; private var encoding = 0
    private var active = false
    private var executedBuffer = false
    private var applied = AudioEffectPreset.OFF
    private var inputSquares = 0.0; private var outputSquares = 0.0; private var differenceSquares = 0.0
    private var samples = 0L; private var streamFrames = 0L
    private var lastLog = 0L; private var lastState = ""; private var loggingAvailable = true
    private var reason = "awaiting_pcm"
    fun configure(format: AudioFormat, supported: Boolean) {
        rate = format.sampleRate; channels = format.channelCount; encoding = format.encoding; active = supported
        streamFrames = 0
        applied = AudioEffectPreset.OFF; switchTimeNs = 0
        bypass(if (supported) "DSP_READY_NO_FRAMES" else if (format.encoding == C.ENCODING_PCM_FLOAT)
            "DSP_BYPASS_FLOAT_OR_OFFLOAD" else "DSP_BYPASS_UNSUPPORTED_FORMAT", "processor_configure")
    }
    fun switched(preset: AudioEffectPreset) {
        applied = preset; switchTimeNs = System.nanoTime()
        // The choice alone does not establish DSP_ACTIVE. observe() establishes execution.
    }
    fun bypass(value: String, why: String) { state = value; reason = why; executedBuffer = false; emit(force = state != lastState) }
    fun observe(input: ByteBuffer, start: Int, output: ByteBuffer, executed: Int, failure: Boolean = false, exception: Boolean = false) {
        if (exception) failures++
        processedFrames += executed; streamFrames += executed
        executedBuffer = executed > 0
        state = if (failure) "DSP_FAILURE_FALLBACK" else if (executed > 0) "DSP_ACTIVE" else "DSP_OFF"
        reason = if (failure) "processing_exception_dry_buffer_restored" else if (executed > 0) "pcm_executed" else "transparent_copy"
        // At most 64 input/output sample pairs per buffer; absolute reads do not change positions.
        val channelCount = channels.coerceIn(1, 2)
        val count = output.remaining() / (2 * channelCount)
        val budget = 64 / channelCount
        val stride = max(1, (count + budget - 1) / budget)
        var i = 0
        while (i < count) {
            for (channel in 0 until channelCount) {
                val offset = (i * channelCount + channel) * 2
                val a = input.getShort(start + offset) / 32768.0
                val b = output.getShort(output.position() + offset) / 32768.0
                inputSquares += a * a; outputSquares += b * b; differenceSquares += (b - a) * (b - a)
                samples++
            }
            i += stride
        }
        differenceRms = sqrt(differenceSquares / samples.coerceAtLeast(1))
        emit(force = state != lastState)
    }
    private fun emit(force: Boolean) {
        val now = System.nanoTime()
        if (!force && now - lastLog < 2_000_000_000L) return
        if (loggingAvailable) try {
            logger("$state preset=$applied rate=$rate channels=$channels encoding=$encoding processorActive=$active " +
                "executed=$executedBuffer frames=$processedFrames streamFrames=$streamFrames " +
                "inputRms=${sqrt(inputSquares / samples.coerceAtLeast(1))} outputRms=${sqrt(outputSquares / samples.coerceAtLeast(1))} " +
                "differenceRms=$differenceRms sampled=$samples failures=$failures switchNs=$switchTimeNs reason=$reason")
        } catch (_: RuntimeException) { loggingAvailable = false } // Plain JVM tests have no Android logger.
        lastLog = now; lastState = state
        inputSquares = 0.0; outputSquares = 0.0; differenceSquares = 0.0; samples = 0
    }
    fun wrapSink(sink: DefaultAudioSink, enableFloat: Boolean): AudioSink = object : ForwardingAudioSink(sink) {
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
            if (inputFormat.sampleMimeType != MimeTypes.AUDIO_RAW ||
                (enableFloat && Util.isEncodingHighResolutionPcm(inputFormat.pcmEncoding))) {
                rate = inputFormat.sampleRate; channels = inputFormat.channelCount; encoding = inputFormat.pcmEncoding
                active = false; streamFrames = 0
                bypass("DSP_BYPASS_FLOAT_OR_OFFLOAD", if (inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW) "float_direct" else "encoded_passthrough_or_offload")
            }
        }
        override fun setListener(listener: AudioSink.Listener) {
            super.setListener(object : AudioSink.Listener by listener {
                override fun onAudioTrackInitialized(config: AudioSink.AudioTrackConfig) {
                    if (loggingAvailable) try {
                        logger("DSP_AUDIO_TRACK_INITIALIZED rate=${config.sampleRate} encoding=${config.encoding} channelMask=${config.channelConfig} offload=${config.offload} tunneling=${config.tunneling}")
                    } catch (_: RuntimeException) { loggingAvailable = false }
                    if (config.offload || config.encoding == C.ENCODING_PCM_FLOAT) {
                        active = false; streamFrames = 0
                        bypass("DSP_BYPASS_FLOAT_OR_OFFLOAD", "audio_track_encoding=${config.encoding}_offload=${config.offload}")
                    }
                    listener.onAudioTrackInitialized(config)
                }
                override fun onUnderrun(bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
                    if (loggingAvailable) try { logger("DSP_AUDIO_TRACK_UNDERRUN bufferBytes=$bufferSize bufferMs=$bufferSizeMs feedGapMs=$elapsedSinceLastFeedMs") } catch (_: RuntimeException) { loggingAvailable = false }
                    listener.onUnderrun(bufferSize, bufferSizeMs, elapsedSinceLastFeedMs)
                }
            })
        }
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            val handled = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            if (!active) emit(force = false)
            return handled
        }
    }
}
