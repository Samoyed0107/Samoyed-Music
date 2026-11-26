package com.wenking.samoyedmusic.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.AudioSink
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

@UnstableApi
internal class AudioEffectRenderersFactory(
    context: Context,
    private val preset: StateFlow<AudioEffectPreset>,
) : DefaultRenderersFactory(context) {
    public override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink {
        val diagnostics = AudioEffectDiagnostics()
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioProcessors(arrayOf(SamoyedAudioEffectProcessor(preset, diagnostics)))
            .build()
        return diagnostics.wrapSink(sink, enableFloatOutput)
    }
}

@UnstableApi
internal class SamoyedAudioEffectProcessor(
    private val preset: StateFlow<AudioEffectPreset>,
    private val diagnostics: AudioEffectDiagnostics = AudioEffectDiagnostics(),
) : BaseAudioProcessor() {
    private var currentPreset = AudioEffectPreset.OFF
    private var failedPreset: AudioEffectPreset? = null
    private var current: AudioEffectDsp? = null
    private var previous: AudioEffectDsp? = null
    private var fadeLength = 1
    private var fadeRemaining = 0
    private var hrtfBank: HrtfBank? = null

    // Media3 fixes the active processors at flush. Keep this stage available for a live switch.
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount in 1..2 && inputAudioFormat.sampleRate in 8_000..192_000
        if (supported && hrtfBank?.rate != inputAudioFormat.sampleRate) {
            hrtfBank = try { HrtfBank(inputAudioFormat.sampleRate) } catch (_: RuntimeException) { null }
        }
        diagnostics.configure(inputAudioFormat, supported)
        return if (supported) inputAudioFormat else AudioFormat.NOT_SET
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        clearHistory()
        fadeLength = (inputAudioFormat.sampleRate / 100).coerceAtLeast(1)
        diagnostics.configure(inputAudioFormat, outputAudioFormat != AudioFormat.NOT_SET)
    }

    override fun onReset() { clearHistory(); hrtfBank = null }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        val frameBytes = inputAudioFormat.bytesPerFrame
        if (outputAudioFormat == AudioFormat.NOT_SET || frameBytes <= 0 ||
            inputBuffer.order() != ByteOrder.LITTLE_ENDIAN || inputBuffer.remaining() % frameBytes != 0
        ) {
            clearHistory()
            output.put(inputBuffer).flip()
            diagnostics.bypass("DSP_BYPASS_MALFORMED_PCM", "frame_alignment_or_byte_order")
            return
        }

        val requested = preset.value
        val start = inputBuffer.position()
        var executed = 0
        var failure = requested == failedPreset
        var exception = false
        try {
            if (requested != failedPreset) {
                failedPreset = null
                if (requested != currentPreset && fadeRemaining == 0) {
                    val next = if (requested == AudioEffectPreset.OFF) null else {
                        if (requested == AudioEffectPreset.SURROUND_3D) checkNotNull(hrtfBank)
                        AudioEffectDsp(requested, inputAudioFormat.sampleRate, hrtfBank)
                    }
                    previous = current
                    current = next
                    currentPreset = requested
                    fadeRemaining = fadeLength
                    diagnostics.switched(requested)
                }
                executed = writeEffectFrames(inputBuffer, output, frameBytes)
            }
            // The unprocessed portion, including all steady-state OFF buffers, stays byte-exact.
            output.put(inputBuffer)
        } catch (_: RuntimeException) {
            // The decoder buffer is still intact. Drop the failed render and avoid retrying
            // the same preset on every buffer until the user changes it or the stream flushes.
            clearHistory()
            failedPreset = requested
            inputBuffer.position(start)
            output.clear()
            output.put(inputBuffer)
            failure = true
            exception = true
        }
        output.flip()
        diagnostics.observe(inputBuffer, start, output, if (failure) 0 else executed, failure, exception)
    }

    private fun writeEffectFrames(input: ByteBuffer, output: ByteBuffer, frameBytes: Int): Int {
        val stereo = inputAudioFormat.channelCount == 2
        val start = input.position()
        var offset = start
        while (offset < input.limit() && (current != null || fadeRemaining > 0)) {
            val dryLeft = input.getShort(offset) / PCM_SCALE
            val dryRight = if (stereo) input.getShort(offset + Short.SIZE_BYTES) / PCM_SCALE else dryLeft
            val active = current
            active?.process(dryLeft, dryRight)
            var left = active?.left ?: dryLeft
            var right = active?.right ?: dryRight
            if (fadeRemaining > 0) {
                val outgoing = previous
                outgoing?.process(dryLeft, dryRight)
                val oldLeft = outgoing?.left ?: dryLeft
                val oldRight = outgoing?.right ?: dryRight
                fadeRemaining--
                val mix = 1.0 - fadeRemaining.toDouble() / fadeLength
                left = oldLeft + (left - oldLeft) * mix
                right = oldRight + (right - oldRight) * mix
                if (fadeRemaining == 0) previous = null
            }
            check(left.isFinite() && right.isFinite())
            if (stereo) {
                output.putShort((left * PCM_SCALE).roundToInt().coerceIn(-32768, 32767).toShort())
                output.putShort((right * PCM_SCALE).roundToInt().coerceIn(-32768, 32767).toShort())
            } else {
                output.putShort(((left + right) * (PCM_SCALE / 2)).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            offset += frameBytes
        }
        input.position(offset)
        return (offset - start) / frameBytes
    }

    private fun clearHistory() {
        currentPreset = AudioEffectPreset.OFF
        current = null
        previous = null
        fadeRemaining = 0
        failedPreset = null
    }

    private companion object {
        const val PCM_SCALE = 32768.0
    }
}
