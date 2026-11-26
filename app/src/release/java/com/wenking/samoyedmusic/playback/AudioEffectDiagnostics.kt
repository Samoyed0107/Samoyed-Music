package com.wenking.samoyedmusic.playback

import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer

/** Release/benchmark: no logging, PCM sampling, counters, clock reads or sink wrapper. */
@Suppress("UNUSED_PARAMETER")
internal class AudioEffectDiagnostics {
    fun configure(format: AudioFormat, supported: Boolean) = Unit
    fun switched(preset: AudioEffectPreset) = Unit
    fun bypass(value: String, why: String) = Unit
    fun observe(input: ByteBuffer, start: Int, output: ByteBuffer, executed: Int, failure: Boolean = false, exception: Boolean = false) = Unit
    fun wrapSink(sink: DefaultAudioSink, enableFloat: Boolean): AudioSink = sink
}
