package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AudioEffectProcessorTest {
    @Test fun surroundRotationAndConvolutionAreIndependentOfCodecBufferBoundaries() {
        val signal = ShortArray(48_000 * 2) { i -> (8_000 * sin(2 * PI * (if (i % 2 == 0) 600 else 1_900) * (i / 2) / 48_000)).toInt().toShort() }
        val expected = render(open(MutableStateFlow(AudioEffectPreset.SURROUND_3D)), signal)
        val p = open(MutableStateFlow(AudioEffectPreset.SURROUND_3D))
        val actual = ShortArray(signal.size)
        val sizes = intArrayOf(1,7,127,256,1031)
        var frame = 0; var chunk = 0
        while (frame < signal.size / 2) {
            val end = (frame + sizes[chunk++ % sizes.size]).coerceAtMost(signal.size / 2)
            render(p, signal.copyOfRange(frame * 2, end * 2)).copyInto(actual, frame * 2)
            frame = end
        }
        assertArrayEquals(expected, actual)
    }

    @Test fun rapidSwitchesConvergeToOffWithoutOverflowOrHistoryLeak() {
        val selected = MutableStateFlow(AudioEffectPreset.OFF)
        val p = open(selected)
        val signal = ShortArray(96) { if (it % 2 == 0) Short.MIN_VALUE else Short.MAX_VALUE }
        repeat(80) { i -> selected.value = AudioEffectPreset.entries[i % AudioEffectPreset.entries.size]; assertEquals(signal.size, render(p, signal).size) }
        selected.value = AudioEffectPreset.OFF
        repeat(30) { render(p, signal) }
        assertArrayEquals(signal, render(p, signal))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertArrayEquals(ShortArray(96), render(p, ShortArray(96)))
    }
    @Test fun offCopiesEveryByteAndProcessingDoesNotWriteToCodecInput() {
        val samples = shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE, -1, 1, 0, 12, -43, 88)
        val input = pcm(samples)
        val original = ByteArray(input.remaining()) { input.get(it) }
        val processor = SamoyedAudioEffectProcessor(MutableStateFlow(AudioEffectPreset.OFF))
        val pipeline = AudioProcessingPipeline(ImmutableList.of(processor))
        assertEquals(stereoFormat, pipeline.configure(stereoFormat))
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        pipeline.queueInput(input.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN))
        val output = pipeline.output
        assertArrayEquals(original, ByteArray(output.remaining()) { output.get() })

        val changing = MutableStateFlow(AudioEffectPreset.SUPER_BASS)
        val active = open(changing)
        val tone = tone(70)
        val codecInput = pcm(tone)
        active.queueInput(codecInput.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN))
        assertFalse(tone.contentEquals(samples(active.output)))
        assertArrayEquals(tone, samples(codecInput))
    }

    @Test fun presetChangesInTheSameConfigurationAndOffBecomesBitExactAgain() {
        val preset = MutableStateFlow(AudioEffectPreset.OFF)
        val processor = open(preset)
        val signal = tone(70)
        assertArrayEquals(signal, render(processor, signal))

        preset.value = AudioEffectPreset.SUPER_BASS
        val bass = render(processor, signal)
        assertTrue(rms(bass) > rms(signal) * 1.3)

        preset.value = AudioEffectPreset.CLEAR_VOCALS
        val vocal = render(processor, signal)
        assertTrue(rms(vocal) < rms(bass) * 0.8)

        preset.value = AudioEffectPreset.OFF
        render(processor, signal)
        assertArrayEquals(signal, render(processor, signal))
    }

    @Test fun vocalPresenceBandGainsMoreThanTheLowMidBand() {
        val lowMid = tone(290)
        val presence = tone(2_550)
        val vocal = MutableStateFlow(AudioEffectPreset.CLEAR_VOCALS)
        assertTrue(rms(render(open(vocal), lowMid)) < rms(lowMid) * 0.83)
        assertTrue(rms(render(open(vocal), presence)) > rms(presence) * 1.25)
    }

    @Test fun fivePresetsProduceDistinctBoundedOutputAtCommonAndHighSampleRates() {
        for (rate in listOf(8_000, 44_100, 48_000, 96_000, 192_000)) {
            val signal = ShortArray(rate / 4 * 2) { i ->
                val frequency = if (i % 2 == 0) 75 else 2_550
                ((if ((i / 2) % 31 == 0) 0.98 else 0.90) * Short.MAX_VALUE *
                    sin(2 * PI * frequency * (i / 2) / rate)).toInt().toShort()
            }
            val output = AudioEffectPreset.entries.filter { it != AudioEffectPreset.OFF }.map { mode ->
                render(open(MutableStateFlow(mode), rate = rate), signal).also { wet ->
                    assertEquals(signal.size, wet.size)
                    assertFalse("$mode at $rate", wet.contentEquals(signal))
                    assertTrue("$mode clipped at $rate", wet.all { abs(it.toInt()) < Short.MAX_VALUE })
                }
            }
            assertEquals(5, output.map { it.toList() }.distinct().size)
        }
    }

    @Test fun surroundMovesSignalAcrossStereoAndLiveProducesADampedTail() {
        val stereoImpulse = ShortArray(sampleRate / 3 * 2).apply { this[2 * 1_000] = 24_000 }
        val surround = render(open(MutableStateFlow(AudioEffectPreset.SURROUND_3D)), stereoImpulse)
        val live = render(open(MutableStateFlow(AudioEffectPreset.HIFI_LIVE)), stereoImpulse)
        assertTrue(surround.indices.any { it > 2_000 && it % 2 == 1 && surround[it] != 0.toShort() })
        assertTrue(live.indices.any { it > 2 * (1_000 + sampleRate / 10) && live[it] != 0.toShort() })
        assertTrue(rms(live.copyOfRange(live.size - 960, live.size), 0) < 20.0)
    }

    @Test fun vinylAttenuatesTrebleAndAddsLowLevelTextureToSilence() {
        val selected = MutableStateFlow(AudioEffectPreset.VINYL)
        val treble = tone(10_000)
        val wet = render(open(selected), treble)
        assertTrue(rms(wet) < rms(treble) * 0.48)
        val texture = render(open(selected), ShortArray(8_192))
        assertTrue(rms(texture) in 2.0..60.0)
    }

    @Test fun flushAndFormatChangeClearHistoryAndPreservePresetAcrossStreams() {
        val selected = MutableStateFlow(AudioEffectPreset.HIFI_LIVE)
        val processor = open(selected)
        render(processor, tone(500))
        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val silence = ShortArray(8_192)
        assertArrayEquals(silence, render(processor, silence))

        val mono = AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT)
        assertEquals(mono, processor.configure(mono))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val signal = tone(70, rate = 44_100, channels = 1)
        selected.value = AudioEffectPreset.SUPER_BASS
        assertTrue(rms(render(processor, signal)) > rms(signal) * 1.3)
        processor.reset()
        assertFalse(processor.isActive)
        assertEquals(mono, processor.configure(mono))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertTrue(rms(render(processor, signal)) > rms(signal) * 1.3)
    }

    @Test fun unsupportedFormatsAreInactiveAndMalformedPcmIsCopiedWithoutReinterpretation() {
        val preset = MutableStateFlow(AudioEffectPreset.SUPER_BASS)
        val processor = SamoyedAudioEffectProcessor(preset)
        for (format in listOf(
            AudioProcessor.AudioFormat(sampleRate, 6, C.ENCODING_PCM_16BIT),
            AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_24BIT),
            AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT),
        )) {
            assertEquals(AudioProcessor.AudioFormat.NOT_SET, processor.configure(format))
            assertFalse(processor.isActive)
        }

        processor.configure(stereoFormat)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val raw = byteArrayOf(1, 2, 3, 4, 5)
        val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        processor.queueInput(input)
        val output = processor.output
        assertArrayEquals(raw, ByteArray(output.remaining()).also(output::get))
        assertFalse(input.hasRemaining())
        val signal = tone(70)
        assertTrue(rms(render(processor, signal)) > rms(signal) * 1.3)
    }

    private fun open(preset: MutableStateFlow<AudioEffectPreset>, rate: Int = sampleRate) =
        SamoyedAudioEffectProcessor(preset).also {
            it.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
            it.flush(AudioProcessor.StreamMetadata.DEFAULT)
        }

    private fun render(processor: SamoyedAudioEffectProcessor, input: ShortArray): ShortArray {
        processor.queueInput(pcm(input))
        return samples(processor.output)
    }

    private fun pcm(input: ShortArray): ByteBuffer =
        ByteBuffer.allocateDirect(input.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .apply { input.forEach { putShort(it) }; flip() }

    private fun samples(buffer: ByteBuffer): ShortArray =
        ShortArray(buffer.remaining() / Short.SIZE_BYTES) { buffer.short }

    private fun tone(frequency: Int, rate: Int = sampleRate, channels: Int = 2): ShortArray =
        ShortArray(rate / 5 * channels) {
            (10_000 * sin(2 * PI * frequency * (it / channels) / rate)).toInt().toShort()
        }

    private fun rms(samples: ShortArray, skip: Int = 2_000): Double =
        sqrt((skip until samples.size).sumOf { samples[it].toDouble() * samples[it] } / (samples.size - skip))

    private companion object {
        const val sampleRate = 48_000
        val stereoFormat = AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT)
    }
}
