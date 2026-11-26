package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioEffectRuntimeDiagnosticsTest {
    @Test fun processingFailureRestoresDryBufferAndCountsExceptionsOnceUntilPresetChanges() {
        val stats = AudioEffectDiagnostics { }
        val selected = MutableStateFlow(AudioEffectPreset.SUPER_BASS)
        val p = SamoyedAudioEffectProcessor(selected, stats)
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        fun input() = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN).apply { repeat(2048) { putShort((it * 11).toShort()) }; flip() }
        p.queueInput(input()); p.output
        // Test-only fault injection into real DSP state; no production test hook.
        val current = p.javaClass.getDeclaredField("current").apply { isAccessible = true }.get(p)
        current.javaClass.getDeclaredField("limiterGain").apply { isAccessible = true }.setDouble(current, Double.NaN)
        val before = stats.processedFrames
        repeat(2) {
            val dry = input(); val expected = ByteArray(dry.remaining()) { i -> dry.get(i) }
            p.queueInput(dry)
            val out = p.output
            assertArrayEquals(expected, ByteArray(out.remaining()).also(out::get))
            assertEquals("DSP_FAILURE_FALLBACK", stats.state)
            assertEquals(1L, stats.failures)
            assertEquals(before, stats.processedFrames)
        }
        selected.value = AudioEffectPreset.CLEAR_VOCALS
        p.queueInput(input()); p.output
        assertEquals("DSP_ACTIVE", stats.state)
        assertTrue(stats.processedFrames > before)
    }

    @Test fun rightOnlyPcmIsIncludedAndFlushToOffDoesNotReportAnOldPreset() {
        val lines = mutableListOf<String>()
        val stats = AudioEffectDiagnostics { lines += it }
        val selected = MutableStateFlow(AudioEffectPreset.SUPER_BASS)
        val p = SamoyedAudioEffectProcessor(selected, stats)
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val input = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        repeat(1024) { i -> input.putShort(0); input.putShort((9000 * kotlin.math.sin(2 * Math.PI * 75 * i / 48_000)).toInt().toShort()) }
        input.flip(); p.queueInput(input); p.output
        assertTrue("right-only differences must be sampled", stats.differenceRms > 0)
        selected.value = AudioEffectPreset.OFF
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        p.queueInput(ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)); p.output
        assertTrue(lines.last().contains("DSP_OFF preset=OFF"))
        assertTrue(lines.last().contains("executed=false"))
    }

    @Test fun selectedPresetIsNotExecutionUntilPcmRunsAndOffIsCountedSeparately() {
        val lines = mutableListOf<String>()
        val stats = AudioEffectDiagnostics(lines::add)
        val selected = MutableStateFlow(AudioEffectPreset.SUPER_BASS)
        val processor = SamoyedAudioEffectProcessor(selected, stats)
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertEquals(0L, stats.processedFrames)
        assertNotEquals("DSP_ACTIVE", stats.state)
        fun run() {
            val bytes = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
            repeat(2048) { bytes.putShort((it % 310 * 90).toShort()) }; bytes.flip()
            processor.queueInput(bytes); processor.output
        }
        run()
        assertEquals(1024L, stats.processedFrames)
        assertEquals("DSP_ACTIVE", stats.state)
        assertTrue(stats.differenceRms > 0)
        assertTrue(stats.switchTimeNs > 0)
        selected.value = AudioEffectPreset.OFF
        run(); run()
        val frames = stats.processedFrames
        run()
        assertEquals(frames, stats.processedFrames)
        assertEquals("DSP_OFF", stats.state)
        assertTrue(lines.any { "DSP_ACTIVE" in it && "rate=48000" in it })
    }

    @Test fun unsupportedAndMalformedBuffersCannotBeReportedAsExecuted() {
        val stats = AudioEffectDiagnostics { }
        val p = SamoyedAudioEffectProcessor(MutableStateFlow(AudioEffectPreset.HIFI_LIVE), stats)
        p.configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_16BIT))
        assertEquals("DSP_BYPASS_UNSUPPORTED_FORMAT", stats.state)
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        assertEquals("DSP_BYPASS_FLOAT_OR_OFFLOAD", stats.state)
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        p.queueInput(ByteBuffer.wrap(byteArrayOf(1,2,3)).order(ByteOrder.LITTLE_ENDIAN))
        assertEquals("DSP_BYPASS_MALFORMED_PCM", stats.state)
        assertEquals(0L, stats.processedFrames)
        assertEquals(0L, stats.failures)
    }
}
