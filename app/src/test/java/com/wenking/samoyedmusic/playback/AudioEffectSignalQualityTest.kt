package com.wenking.samoyedmusic.playback

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Signal contracts reject the static/weak R1 algorithms; no subjective listening claims. */
class AudioEffectSignalQualityTest {
    private val rate = 44_100

    @Test fun surroundCompletesAFullOrbitWithAlternatingEarDominance() {
        for (sr in intArrayOf(44_100, 48_000, 96_000, 192_000)) {
            val dsp = AudioEffectDsp(AudioEffectPreset.SURROUND_3D, sr)
            val l = DoubleArray(24); val r = DoubleArray(24)
            repeat(sr * 12) { i ->
                val x = 0.15 * sin(2 * PI * 1_400 * i / sr)
                dsp.process(x, x)
                val bin = i / (sr / 2)
                l[bin] += dsp.left * dsp.left; r[bin] += dsp.right * dsp.right
            }
            val ratios = DoubleArray(24) { 10 * log10(l[it] / r[it]) }
            println("orbit rate=$sr ILD_dB=${ratios.toList()} minimumEarRms=${sqrt(min(l.min(), r.min()) / (sr / 2))}")
            assertTrue("full orbit must favor both ears at $sr", ratios.max() > 3 && ratios.min() < -3)
            // Measured far-ear head shadow can legitimately fall below 0.01 absolute RMS.
            // Each ear must instead stay above 2% of the loudest window RMS (>-34dB).
            assertTrue("neither ear may be muted", min(l.min(), r.min()) > 0.0004 * max(l.max(), r.max()))
        }
    }

    @Test fun bassCreatesAudibleHarmonicsAndSelectivelyBoostsPunchBand() {
        val x = render(AudioEffectPreset.SUPER_BASS, 75.0, 0.18)
        val h2 = amplitude(x, 150.0)
        val h3 = amplitude(x, 225.0)
        val punch = rms(render(AudioEffectPreset.SUPER_BASS, 150.0, 0.12)) / (0.12 / sqrt(2.0))
        val mid = rms(render(AudioEffectPreset.SUPER_BASS, 1_000.0, 0.12)) / (0.12 / sqrt(2.0))
        println("bass h2=$h2 h3=$h3 punchGain=$punch midGain=$mid")
        assertTrue("small speakers need audible harmonics", max(h2, h3) > 0.008)
        assertTrue("bass cannot be a global volume boost", punch / mid > 1.6)
    }

    @Test fun vocalsReduceMaskingAndFavorCenteredPresenceOverSideAmbience() {
        val mask = rms(render(AudioEffectPreset.CLEAR_VOCALS, 320.0))
        val presence = rms(render(AudioEffectPreset.CLEAR_VOCALS, 2_800.0))
        val side = rms(render(AudioEffectPreset.CLEAR_VOCALS, 2_800.0, antiPhase = true))
        println("vocal presence/mask=${presence / mask} center/side=${presence / side}")
        assertTrue(presence / mask > 2.2)
        assertTrue("center presence must survive more than side", presence / side > 1.2)
    }

    @Test fun liveHasDenseDecorrelatedTailBeyondOneSecond() {
        val dsp = AudioEffectDsp(AudioEffectPreset.HIFI_LIVE, rate)
        var late = 0.0; var early = 0.0; var occupied = 0; var count = 0
        var ll = 0.0; var rr = 0.0; var lr = 0.0
        repeat(rate * 3) { i ->
            dsp.process(if (i == 0) 0.6 else 0.0, if (i == 0) 0.6 else 0.0)
            val e = dsp.left * dsp.left + dsp.right * dsp.right
            if (i in rate / 5 until rate / 2) early += e
            if (i in rate until rate * 3 / 2) {
                late += e; count++
                if (abs(dsp.left) + abs(dsp.right) > 1e-6) occupied++
                ll += dsp.left * dsp.left; rr += dsp.right * dsp.right; lr += dsp.left * dsp.right
            }
        }
        val density = occupied.toDouble() / count
        val correlation = lr / sqrt(ll * rr).coerceAtLeast(1e-30)
        println("live lateEnergy=$late earlyEnergy=$early density=$density correlation=$correlation")
        assertTrue("hall must persist past 1s", late > 1e-6)
        assertTrue("hall tail must be diffuse", density > 0.5)
        assertTrue("hall must decay", late < early)
        assertTrue("stereo tail must decorrelate", abs(correlation) < 0.8)
    }

    @Test fun vinylHasHarmonicColorBeyondLowpassAndPitchModulation() {
        val x = render(AudioEffectPreset.VINYL, 500.0, 0.35)
        // Wow/flutter spreads the harmonic into sidebands; integrate the whole band.
        val harmonic = sqrt((1450..1550 step 2).sumOf { amplitude(x, it.toDouble()).pow(2) })
        val dsp = AudioEffectDsp(AudioEffectPreset.VINYL, rate)
        val intervals = mutableListOf<Int>()
        var previous = 0.0; var last = 0
        repeat(rate * 3) { i ->
            dsp.process(0.25 * sin(2 * PI * 1_000 * i / rate), 0.25 * sin(2 * PI * 1_000 * i / rate))
            if (i > rate / 4 && previous <= 0 && dsp.left > 0) {
                if (last != 0) intervals += i - last
                last = i
            }
            previous = dsp.left
        }
        println("vinyl h3=$harmonic periodMin=${intervals.min()} periodMax=${intervals.max()}")
        assertTrue("vintage saturation must add harmonic color", harmonic > 0.001)
        assertTrue("wow/flutter must alter pitch", intervals.max() - intervals.min() >= 2)
    }

    @Test fun fftHasCorrectSpectrumAndRoundTripAndConvolutionRetainsMeasuredImpulse() {
        val fft = DspFft(8)
        val impulse = DoubleArray(16).also { it[0] = 1.0 }
        fft.transform(impulse, false)
        repeat(8) { assertEquals(1.0, impulse[it * 2], 1e-12); assertEquals(0.0, impulse[it * 2 + 1], 1e-12) }
        fft.transform(impulse, true)
        assertEquals(1.0, impulse[0], 1e-12)
        assertTrue(impulse.drop(1).all { abs(it) < 1e-12 })
        val bank = HrtfBank(rate)
        val kernel = bank.spectra[18][0].copyOf()
        bank.fft.transform(kernel, true)
        repeat(128) { i -> assertEquals(KemarData.samples[(18 * 128 + i) * 2] / 32768.0, kernel[i * 2], 1e-10) }
        val spatial = RotatingHrtf(bank)
        val l = DoubleArray(bank.block * 3); val r = DoubleArray(l.size)
        repeat(l.size) { i -> spatial.process(if (i == 0) 0.5 else 0.0, 0.0); l[i] = spatial.left; r[i] = spatial.right }
        assertTrue(l.take(bank.block).all { it == 0.0 })
        val lp = l.indices.maxBy { abs(l[it]) }; val rp = r.indices.maxBy { abs(r[it]) }
        assertTrue("left virtual speaker reaches left ear first", lp < rp)
        assertTrue("full finite FIR must end", (bank.block + 128 until l.size).all { abs(l[it]) + abs(r[it]) < 1e-10 })
        println("hrtf impulse latencyFrames=${bank.block} leftPeak=$lp rightPeak=$rp")
    }

    @Test fun presetFrequencyResponsesAndDynamicsHaveMaterialSelectiveBehavior() {
        for (preset in listOf(AudioEffectPreset.SUPER_BASS, AudioEffectPreset.CLEAR_VOCALS, AudioEffectPreset.VINYL)) {
            val frequencies = listOf(75.0,150.0,320.0,1_000.0,2_800.0,8_000.0,12_000.0)
            val db = frequencies.map { 20 * log10(rms(render(preset, it, 0.10)) / (0.10 / sqrt(2.0))) }
            println("response preset=$preset hz=$frequencies gain_dB=$db")
            when (preset) {
                AudioEffectPreset.SUPER_BASS -> assertTrue(db[1] - db[3] > 4.0)
                AudioEffectPreset.CLEAR_VOCALS -> assertTrue(db[4] - db[2] > 7.0)
                AudioEffectPreset.VINYL -> { assertTrue(db[3] - db[6] > 10); assertTrue(db[3] > db[0] + 2) }
                else -> Unit
            }
        }
        val quietGain = rms(render(AudioEffectPreset.SUPER_BASS, 75.0, 0.08)) / 0.08
        val loudGain = rms(render(AudioEffectPreset.SUPER_BASS, 75.0, 0.70)) / 0.70
        println("bass dynamic quietGain=$quietGain loudGain=$loudGain")
        assertTrue("bass compression must control loud passages", quietGain / loudGain > 1.3)
    }

    @Test fun hallDecayTimeIsStableAcrossSupportedMusicRates() {
        val times = mutableListOf<Double>()
        for (sr in intArrayOf(44_100,48_000,96_000,192_000)) {
            val dsp = AudioEffectDsp(AudioEffectPreset.HIFI_LIVE, sr)
            val energy = DoubleArray(sr * 4) { i ->
                dsp.process(if (i == 0) 0.6 else 0.0, if (i == 0) 0.6 else 0.0)
                dsp.left * dsp.left + dsp.right * dsp.right
            }
            var total = 0.0
            for (i in energy.lastIndex downTo 1) { total += energy[i]; energy[i] = total }
            val reference = energy[(sr * 0.08).toInt()]
            val t5 = energy.indices.drop((sr * 0.08).toInt()).first { energy[it] < reference * 10.0.pow(-0.5) }
            val t25 = (t5 until energy.size).first { energy[it] < reference * 10.0.pow(-2.5) }
            val t60 = 3.0 * (t25 - t5) / sr
            times += t60
            println("hall rate=$sr T20_extrapolated_T60_s=$t60")
            assertTrue(t60 in 0.65..2.8)
        }
        assertTrue("decay must not stretch with sample rate", times.max() / times.min() < 1.3)
    }

    @Test fun processingCostIsMeasuredForEveryPresetAtWorstRequestedRate() {
        for (sr in intArrayOf(48_000,192_000)) {
            for (preset in AudioEffectPreset.entries.filter { it != AudioEffectPreset.OFF }) {
                val setup = System.nanoTime()
                val dsp = AudioEffectDsp(preset, sr)
                val setupMs = (System.nanoTime() - setup) / 1e6
                repeat(sr / 4) { dsp.process(0.1, -0.08) }
                val start = System.nanoTime()
                repeat(sr) { dsp.process(0.12, -0.09); assertTrue(dsp.left.isFinite() && dsp.right.isFinite()) }
                val elapsedMs = (System.nanoTime() - start) / 1e6
                println("performance desktop_JVM rate=$sr preset=$preset setupMs=$setupMs msPerAudioSecond=$elapsedMs")
            }
        }
    }

    private fun render(preset: AudioEffectPreset, hz: Double, level: Double = 0.12, antiPhase: Boolean = false): DoubleArray {
        val dsp = AudioEffectDsp(preset, rate)
        return DoubleArray(rate) { i ->
            val x = level * sin(2 * PI * hz * i / rate)
            dsp.process(x, if (antiPhase) -x else x)
            dsp.left
        }.copyOfRange(rate / 2, rate)
    }
    private fun rms(x: DoubleArray) = sqrt(x.sumOf { it * it } / x.size)
    private fun amplitude(x: DoubleArray, hz: Double): Double {
        var re = 0.0; var im = 0.0
        x.forEachIndexed { i, v -> re += v * cos(2 * PI * hz * i / rate); im += v * sin(2 * PI * hz * i / rate) }
        return 2 * hypot(re, im) / x.size
    }
}
