package com.wenking.samoyedmusic.playback

import kotlin.math.*

/** One stream/preset state; reused across PCM buffers and discarded on flush/seek. */
internal class AudioEffectDsp(preset: AudioEffectPreset, sampleRate: Int, hrtfBank: HrtfBank? = null) {
    private val surround = if (preset == AudioEffectPreset.SURROUND_3D) RotatingHrtf(hrtfBank ?: HrtfBank(sampleRate)) else null
    private val bass = if (preset == AudioEffectPreset.SUPER_BASS) HarmonicBass(sampleRate) else null
    private val vocal = if (preset == AudioEffectPreset.CLEAR_VOCALS) VocalPresence(sampleRate) else null
    private val room = if (preset == AudioEffectPreset.HIFI_LIVE) FreeverbRoom(sampleRate) else null
    private val vinyl = if (preset == AudioEffectPreset.VINYL) VinylColor(sampleRate) else null
    private val release = exp(-1.0 / (0.080 * sampleRate))
    private var limiterGain = 1.0
    var left = 0.0; private set
    var right = 0.0; private set
    fun process(inputLeft: Double, inputRight: Double) {
        var l = inputLeft; var r = inputRight
        surround?.let { it.process(l, r); l = it.left; r = it.right }
        bass?.let { it.process(l, r); l = it.left; r = it.right }
        vocal?.let { it.process(l, r); l = it.left; r = it.right }
        room?.let { it.process(l, r); l = it.left; r = it.right }
        vinyl?.let { it.process(l, r); l = it.left; r = it.right }
        // Instant linked attack, 80ms release, then a bounded soft safety knee.
        // No lookahead or extra limiter latency; image is preserved by one gain.
        val peak = max(abs(l), abs(r))
        val target = if (peak > 0.94) 0.94 / peak else 1.0
        limiterGain = if (target < limiterGain) target else release * limiterGain + (1 - release) * target
        left = l * limiterGain
        right = r * limiterGain
    }
}

private class HarmonicBass(rate: Int) {
    private val low = Biquad.cut(rate, 145.0, lowPass = true)
    private val harmonics = Biquad.cut(rate, 90.0, lowPass = false)
    private val smoothHarmonics = Biquad.cut(rate, 650.0, lowPass = true)
    private val eq = arrayOf(Biquad.lowShelf(rate, 180.0, 7.5), Biquad.peak(rate, 115.0, 0.8, 2.5), Biquad.peak(rate, 360.0, 0.9, -2.0))
    private val attack = exp(-1.0 / (0.004 * rate)); private val release = exp(-1.0 / (0.140 * rate))
    private var envelope = 0.0
    var left = 0.0; private set
    var right = 0.0; private set
    fun process(l: Double, r: Double) {
        val bl = low.left(l); val br = low.right(r)
        val peak = max(abs(bl), abs(br))
        val c = if (peak > envelope) attack else release
        envelope = c * envelope + (1 - c) * peak
        // Compress only bass, retaining transients and untouched vocal/treble dynamics.
        val gain = if (envelope > 0.16) sqrt(0.16 / envelope) else 1.0
        var outL = l + bl * (gain - 1); var outR = r + br * (gain - 1)
        for (f in eq) { outL = f.left(outL); outR = f.right(outR) }
        // Full-wave low-band rectification supplies a missing fundamental's 2nd harmonic.
        // HP removes DC/fundamental rumble, LP confines added energy below vocal presence.
        val hl = smoothHarmonics.left(harmonics.left(abs(bl)))
        val hr = smoothHarmonics.right(harmonics.right(abs(br)))
        left = 0.79 * outL + 0.85 * hl
        right = 0.79 * outR + 0.85 * hr
    }
}

private class VocalPresence(rate: Int) {
    private val eq = arrayOf(
        Biquad.lowShelf(rate, 190.0, -3.0), Biquad.peak(rate, 340.0, 0.85, -4.5),
        Biquad.peak(rate, 1_400.0, 0.8, 1.8), Biquad.peak(rate, 2_900.0, 0.85, 5.5),
        Biquad.peak(rate, 7_800.0, 0.65, 2.0))
    private val sidePresence = Biquad.peak(rate, 2_900.0, 0.7, -3.5)
    private val attack = exp(-1.0 / (0.010 * rate)); private val release = exp(-1.0 / (0.130 * rate))
    private var envelope = 0.0
    var left = 0.0; private set
    var right = 0.0; private set
    fun process(l: Double, r: Double) {
        var a = l; var b = r
        for (f in eq) { a = f.left(a); b = f.right(b) }
        val mid = (a + b) * 0.5
        val side = sidePresence.left((a - b) * 0.5) * 0.90
        val peak = max(abs(mid + side), abs(mid - side))
        val c = if (peak > envelope) attack else release
        envelope = c * envelope + (1 - c) * peak
        val gain = if (envelope > 0.42) (0.42 / envelope).pow(0.25) else 1.0
        left = (mid + side) * 0.89 * gain
        right = (mid - side) * 0.89 * gain
    }
}

private class VinylColor(private val rate: Int) {
    private val eq = arrayOf(Biquad.cut(rate, 65.0, false), Biquad.peak(rate, 1_100.0, 0.7, 2.8), Biquad.cut(rate, 6_800.0, true))
    private val dl = DoubleArray((rate * 0.006).roundToInt() + 4)
    private val dr = DoubleArray(dl.size)
    private val noiseColor = Biquad.cut(rate, 3_000.0, true)
    private var pos = 0; private var frames = 0L
    private var rng = 0x5f3759df; private var crackle = 0.0
    var left = 0.0; private set
    var right = 0.0; private set
    fun process(l: Double, r: Double) {
        var a = l; var b = r
        for (f in eq) { a = f.left(a); b = f.right(b) }
        // Band-limited cubic soft saturation: harmonic coloration with unity small-signal gain.
        a = a.coerceIn(-1.2, 1.2); b = b.coerceIn(-1.2, 1.2)
        dl[pos] = a - 0.16 * a * a * a
        dr[pos] = b - 0.16 * b * b * b
        val t = frames.toDouble() / rate
        val delay = rate * (0.0028 + 0.0011 * sin(2 * PI * 0.63 * t) + 0.00008 * sin(2 * PI * 7.3 * t))
        val whole = delay.toInt(); val fraction = delay - whole
        val recent = (pos - whole + dl.size) % dl.size
        val older = if (recent == 0) dl.lastIndex else recent - 1
        rng = rng * 1664525 + 1013904223
        val white = rng / 2147483648.0
        // Rare softened dust ticks plus colored hiss; shared timebase avoids L/R pitch drift.
        crackle *= 0.92
        if ((rng and 0x7fffffff) < (2147483647.0 * 1.8 / rate).toInt()) crackle += white * 0.009
        val noise = noiseColor.left(white) * 0.0017 + crackle
        left = dl[recent] + (dl[older] - dl[recent]) * fraction + noise
        right = dr[recent] + (dr[older] - dr[recent]) * fraction + noise
        frames++
        if (++pos == dl.size) pos = 0
    }
}

// Normalized biquad coefficients from Robert Bristow-Johnson's Audio EQ Cookbook.
internal class Biquad(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
    private val b0 = b0 / a0
    private val b1 = b1 / a0
    private val b2 = b2 / a0
    private val a1 = a1 / a0
    private val a2 = a2 / a0
    private var left1 = 0.0
    private var left2 = 0.0
    private var right1 = 0.0
    private var right2 = 0.0

    fun left(input: Double): Double {
        val output = b0 * input + left1
        left1 = b1 * input - a1 * output + left2
        left2 = b2 * input - a2 * output
        return output
    }

    fun right(input: Double): Double {
        val output = b0 * input + right1
        right1 = b1 * input - a1 * output + right2
        right2 = b2 * input - a2 * output
        return output
    }

    companion object {
        private fun angularFrequency(rate: Int, hz: Double) =
            2 * PI * hz.coerceAtMost(rate * 0.45) / rate

        fun lowShelf(rate: Int, hz: Double, gainDb: Double): Biquad {
            val w = angularFrequency(rate, hz)
            val a = 10.0.pow(gainDb / 40.0)
            val sum = a + 1.0
            val difference = a - 1.0
            val cosine = cos(w)
            val damping = sqrt(2 * a) * sin(w)
            return Biquad(
                a * (sum - difference * cosine + damping),
                2 * a * (difference - sum * cosine),
                a * (sum - difference * cosine - damping),
                sum + difference * cosine + damping,
                -2 * (difference + sum * cosine),
                sum + difference * cosine - damping,
            )
        }

        fun peak(rate: Int, hz: Double, q: Double, gainDb: Double): Biquad {
            val w = angularFrequency(rate, hz)
            val a = 10.0.pow(gainDb / 40.0)
            val alpha = sin(w) / (2 * q)
            val middle = -2 * cos(w)
            return Biquad(
                1 + alpha * a, middle, 1 - alpha * a,
                1 + alpha / a, middle, 1 - alpha / a,
            )
        }

        fun cut(rate: Int, hz: Double, lowPass: Boolean): Biquad {
            val w = angularFrequency(rate, hz)
            val cosine = cos(w)
            val alpha = sin(w) / sqrt(2.0)
            val numerator = if (lowPass) 1 - cosine else 1 + cosine
            return Biquad(
                numerator / 2, if (lowPass) numerator else -numerator, numerator / 2,
                1 + alpha, -2 * cosine, 1 - alpha,
            )
        }
    }
}
