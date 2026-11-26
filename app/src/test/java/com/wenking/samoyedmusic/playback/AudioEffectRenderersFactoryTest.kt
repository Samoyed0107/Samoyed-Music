package com.wenking.samoyedmusic.playback

import android.app.Application
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.DefaultAudioSink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AudioEffectRenderersFactoryTest {
    @Test fun productionSinkUsesLiveOwnerAndReturnsToOriginalPcmWithoutReconfiguration() {
        val context = RuntimeEnvironment.getApplication()
        val owner = AudioEffectPreferenceOwner(context)
        val sink = AudioEffectRenderersFactory(context, owner.preset)
            .buildAudioSink(context, enableFloatOutput = false, enableAudioOutputPlaybackParams = false)
        val original = tone16()
        val audio = ByteArrayOutputStream()
        val tracks = mutableSetOf<AudioTrack>()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { track, bytes, format ->
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, format.encoding)
            tracks += track
            audio.write(bytes)
        }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            sink.configure(format(C.ENCODING_PCM_16BIT), 0, null)
            fun write(at: Long): ByteArray {
                audio.reset()
                assertTrue(sink.handleBuffer(direct(original), at, 1))
                return audio.toByteArray()
            }
            // DefaultAudioSink ramps the first 20 ms even when using the stock chain.
            write(0)
            assertArrayEquals(original, write(100_000))
            owner.setPreset(AudioEffectPreset.SUPER_BASS)
            val bass = write(200_000)
            assertEquals(original.size, bass.size)
            assertFalse(original.contentEquals(bass))
            owner.setPreset(AudioEffectPreset.OFF)
            write(300_000)
            assertArrayEquals(original, write(400_000))
            assertEquals(1, tracks.size)
        } finally {
            sink.release()
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }

    @Test fun floatOutputMatchesStockSinkAndKeepsPrecisionEvenWithAnEffectSelected() {
        val context = RuntimeEnvironment.getApplication()
        val owner = AudioEffectPreferenceOwner(context).apply { setPreset(AudioEffectPreset.SUPER_BASS) }
        val stock = DefaultAudioSink.Builder(context).setEnableFloatOutput(true).build()
        val effect = AudioEffectRenderersFactory(context, owner.preset)
            .buildAudioSink(context, enableFloatOutput = true, enableAudioOutputPlaybackParams = false)
        val source = ByteBuffer.allocate(4_800 * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(4_800 * 2) { source.putFloat(it / 30_000f) }
        val audio = ByteArrayOutputStream()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, format ->
            assertEquals(AudioFormat.ENCODING_PCM_FLOAT, format.encoding)
            audio.write(bytes)
        }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            val output = listOf(stock, effect).map { sink ->
                audio.reset()
                sink.configure(format(C.ENCODING_PCM_FLOAT), 0, null)
                assertTrue(sink.handleBuffer(direct(source.array()), 0, 1))
                audio.toByteArray()
            }
            val rampBytes = 960 * 2 * Float.SIZE_BYTES
            assertEquals(source.capacity(), output.first().size)
            assertArrayEquals(
                source.array().copyOfRange(rampBytes, source.capacity()),
                output.first().copyOfRange(rampBytes, source.capacity()),
            )
            assertArrayEquals(output.first(), output.last())
        } finally {
            stock.release()
            effect.release()
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }

    @Test fun defaultHighResolutionPcmConversionWithOffMatchesStockSink() {
        val context = RuntimeEnvironment.getApplication()
        val owner = AudioEffectPreferenceOwner(context)
        val stock = DefaultAudioSink.Builder(context).build()
        val effect = AudioEffectRenderersFactory(context, owner.preset)
            .buildAudioSink(context, enableFloatOutput = false, enableAudioOutputPlaybackParams = false)
        val source = ByteArray(4_800 * 2 * 3) { (it * 17).toByte() }
        val audio = ByteArrayOutputStream()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, format ->
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, format.encoding)
            audio.write(bytes)
        }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            val output = listOf(stock, effect).map { sink ->
                audio.reset()
                sink.configure(format(C.ENCODING_PCM_24BIT), 0, null)
                assertTrue(sink.handleBuffer(direct(source), 0, 1))
                audio.toByteArray()
            }
            assertEquals(4_800 * 2 * Short.SIZE_BYTES, output.first().size)
            assertArrayEquals(output.first(), output.last())
        } finally {
            stock.release()
            effect.release()
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }

    @Test fun streamDiscontinuityDiscardsLiveRoomHistoryBeforeTheNextBuffer() {
        val context = RuntimeEnvironment.getApplication()
        val owner = AudioEffectPreferenceOwner(context).apply { setPreset(AudioEffectPreset.HIFI_LIVE) }
        val sink = AudioEffectRenderersFactory(context, owner.preset)
            .buildAudioSink(context, enableFloatOutput = false, enableAudioOutputPlaybackParams = false)
        val silence = ByteArray(4_800 * 2 * Short.SIZE_BYTES)
        val impulse = silence.copyOf()
        ByteBuffer.wrap(impulse).order(ByteOrder.LITTLE_ENDIAN).putShort(4_700 * 4, 24_000.toShort())
        val audio = ByteArrayOutputStream()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, _ -> audio.write(bytes) }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            sink.configure(format(C.ENCODING_PCM_16BIT), 0, null)
            fun write(input: ByteArray, timeUs: Long): ByteArray {
                audio.reset()
                assertTrue(sink.handleBuffer(direct(input), timeUs, 1))
                return audio.toByteArray()
            }
            write(impulse, 0)
            assertFalse(silence.contentEquals(write(silence, 100_000)))
            write(impulse, 200_000)
            sink.handleDiscontinuity()
            assertArrayEquals(silence, write(silence, 300_000))
            assertEquals(AudioEffectPreset.HIFI_LIVE, owner.preset.value)
        } finally {
            sink.release()
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }

    private fun format(encoding: Int) = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setChannelCount(2)
        .setSampleRate(48_000)
        .setPcmEncoding(encoding)
        .build()

    private fun tone16(): ByteArray =
        ByteBuffer.allocate(4_800 * 2 * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(4_800) {
                val sample = (8_000 * sin(2 * PI * 70 * it / 48_000)).toInt().toShort()
                putShort(sample)
                putShort(sample)
            }
        }.array()

    private fun direct(input: ByteArray): ByteBuffer =
        ByteBuffer.allocateDirect(input.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(input)
            flip()
        }
}
