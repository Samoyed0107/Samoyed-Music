package com.wenking.samoyedmusic.playback

import kotlin.math.*

/** Kotlin port of Jezar's public-domain Freeverb Components/{comb,allpass,revmodel,tuning}.
 * Original: Jezar at Dreampoint, June 2000. See assets/licenses/SAMOYED_DSP.txt.
 * Keeps all 8 parallel damped combs and 4 serial diffusers per ear. Adds rate-aware
 * decay, a 17ms predelay, high-passed excitation and four early room reflections.
 */
internal class FreeverbRoom(rate: Int) {
    private val excitation = Biquad.cut(rate, 180.0, lowPass = false)
    private val predelay = DspDelay((rate * 0.017).roundToInt())
    private val early = arrayOf(0.019, 0.031, 0.043, 0.059).map { DspDelay((rate * it).roundToInt()) }.toTypedArray()
    private val combs = Array(2) { ear ->
        intArrayOf(1116,1188,1277,1356,1422,1491,1557,1617).map { tuning ->
            val size = ((tuning + ear * 23) * rate / 44_100.0).roundToInt().coerceAtLeast(1)
            Comb(size, 10.0.pow(-3.0 * size / (rate * 1.75)), exp(-2 * PI * 5_200 / rate))
        }.toTypedArray()
    }
    private val diffusers = Array(2) { ear ->
        intArrayOf(556,441,341,225).map { Allpass(((it + ear * 23) * rate / 44_100.0).roundToInt().coerceAtLeast(1)) }.toTypedArray()
    }
    var left = 0.0; private set
    var right = 0.0; private set
    fun process(l: Double, r: Double) {
        val mono = excitation.left((l + r) * 0.5)
        val lateInput = predelay.tick(mono) * 0.03
        val a = early[0].tick(mono); val b = early[1].tick(mono)
        val c = early[2].tick(mono); val d = early[3].tick(mono)
        var wl = 0.0; var wr = 0.0
        for (comb in combs[0]) wl += comb.tick(lateInput)
        for (comb in combs[1]) wr += comb.tick(lateInput)
        for (ap in diffusers[0]) wl = ap.tick(wl)
        for (ap in diffusers[1]) wr = ap.tick(wr)
        left = l * 0.85 + 0.66 * wl + 0.12 * a + 0.075 * c - 0.04 * d
        right = r * 0.85 + 0.66 * wr + 0.12 * b + 0.075 * d - 0.04 * c
    }
    private class Comb(size: Int, private val feedback: Double, private val damping: Double) {
        private val delay = DoubleArray(size); private var pos = 0; private var filtered = 0.0
        fun tick(input: Double): Double {
            val out = delay[pos]
            filtered = out * (1 - damping) + filtered * damping
            if (abs(filtered) < 1e-25) filtered = 0.0
            delay[pos] = input + filtered * feedback
            if (++pos == delay.size) pos = 0
            return out
        }
    }
    private class Allpass(size: Int) {
        private val delay = DoubleArray(size); private var pos = 0
        fun tick(input: Double): Double {
            val old = delay[pos]
            delay[pos] = input + old * 0.5
            if (++pos == delay.size) pos = 0
            return old - input
        }
    }
}

internal class DspDelay(size: Int) {
    private val buffer = DoubleArray(size.coerceAtLeast(1)); private var pos = 0
    fun tick(x: Double): Double {
        val old = buffer[pos]; buffer[pos] = x
        if (++pos == buffer.size) pos = 0
        return old
    }
}
