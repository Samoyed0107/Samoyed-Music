package com.wenking.samoyedmusic.playback

import kotlin.math.*

/** Complete measured FIRs, prepared once per stream format, never in queueInput. */
internal class HrtfBank(val rate: Int) {
    val taps = ceil(128.0 * rate / 44_100).toInt()
    val block = Integer.highestOneBit((taps - 1).coerceAtLeast(1)) * 2
    val fft = DspFft(block * 2)
    // 0..180 degrees; 180..360 mirrors ears, as documented by the MIT compact set.
    val spectra = Array(37) { angle -> Array(2) { ear ->
        DoubleArray(fft.size * 2).also { spectrum ->
            for (i in 0 until taps) {
                val t = i * 44_100.0 / rate
                val cutoff = min(1.0, rate / 44_100.0)
                var sample = 0.0
                val center = t.toInt()
                // Windowed-sinc conversion preserves the complete 128-tap response.
                for (j in max(0, center - 20)..min(127, center + 20)) {
                    val distance = t - j
                    if (abs(distance) < 20) {
                        val w = 0.5 + 0.5 * cos(PI * distance / 20)
                        val z = PI * distance * cutoff
                        val sinc = if (abs(z) < 1e-12) 1.0 else sin(z) / z
                        sample += KemarData.samples[(angle * 128 + j) * 2 + ear] * cutoff * sinc * w
                    }
                }
                spectrum[i * 2] = sample * (44_100.0 / rate) / 32768.0
            }
            fft.transform(spectrum, inverse = false)
        }
    } }
}

/** Two original stereo channels orbit together as virtual speakers, 50 degrees apart.
 * Overlap-add has one block of latency (2.9-5.8ms at 44.1-192k). Output frame count
 * stays unchanged; flush/EOS discard queued spatial/reverb history by contract.
 */
internal class RotatingHrtf(private val bank: HrtfBank) {
    private val b = bank.block
    private val n = bank.fft.size
    private val inputs = Array(2) { DoubleArray(2 * n) }
    private val work = DoubleArray(2 * n)
    private val output = Array(2) { DoubleArray(b) }
    private val overlap = Array(2) { DoubleArray(b) }
    private var position = 0
    private var frames = 0L
    var left = 0.0; private set
    var right = 0.0; private set

    fun process(l: Double, r: Double) {
        left = output[0][position]
        right = output[1][position]
        inputs[0][2 * position] = l
        inputs[1][2 * position] = r
        position++
        if (position == b) {
            renderBlock()
            frames += b
            position = 0
        }
    }

    private fun renderBlock() {
        for (source in 0..1) {
            val input = inputs[source]
            // Clear imaginary values and the zero-padding, not the just-collected input.
            for (i in 0 until b) input[i * 2 + 1] = 0.0
            input.fill(0.0, b * 2)
            bank.fft.transform(input, inverse = false)
        }
        for (ear in 0..1) {
            work.fill(0.0)
            for (source in 0..1) {
                var degrees = ((frames + b * 0.5) * 360.0 / (bank.rate * 12.0) +
                    if (source == 0) -25.0 else 25.0) % 360.0
                if (degrees < 0) degrees += 360.0
                val mirrored = degrees > 180
                if (mirrored) degrees = 360 - degrees
                val angle = degrees / 5
                val lo = angle.toInt().coerceAtMost(36)
                val hi = (lo + 1).coerceAtMost(36)
                val fraction = angle - lo
                val e = if (mirrored) 1 - ear else ear
                val a = bank.spectra[lo][e]
                val z = bank.spectra[hi][e]
                val x = inputs[source]
                for (i in 0 until n) {
                    val k = i * 2
                    val hr = a[k] + fraction * (z[k] - a[k])
                    val hiPart = a[k + 1] + fraction * (z[k + 1] - a[k + 1])
                    work[k] += 0.5 * (x[k] * hr - x[k + 1] * hiPart)
                    work[k + 1] += 0.5 * (x[k] * hiPart + x[k + 1] * hr)
                }
            }
            bank.fft.transform(work, inverse = true)
            for (i in 0 until b) {
                output[ear][i] = work[i * 2] + overlap[ear][i]
                overlap[ear][i] = work[(i + b) * 2]
            }
        }
    }
}

/** Iterative radix-2 complex FFT; all scratch/twiddle storage is stream-owned. */
internal class DspFft(val size: Int) {
    private val reverse = IntArray(size) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(size)) }
    private val cosine = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val sine = DoubleArray(size / 2) { sin(2 * PI * it / size) }
    fun transform(x: DoubleArray, inverse: Boolean) {
        for (i in 0 until size) {
            val j = reverse[i]
            if (j > i) {
                val re = x[2 * i]; val im = x[2 * i + 1]
                x[2 * i] = x[2 * j]; x[2 * i + 1] = x[2 * j + 1]
                x[2 * j] = re; x[2 * j + 1] = im
            }
        }
        var length = 2
        while (length <= size) {
            val half = length / 2; val stride = size / length
            var start = 0
            while (start < size) {
                for (j in 0 until half) {
                    val a = (start + j) * 2; val b = (start + j + half) * 2
                    val wr = cosine[j * stride]; val wi = sine[j * stride] * if (inverse) 1 else -1
                    val re = x[b] * wr - x[b + 1] * wi; val im = x[b] * wi + x[b + 1] * wr
                    x[b] = x[a] - re; x[b + 1] = x[a + 1] - im
                    x[a] += re; x[a + 1] += im
                }
                start += length
            }
            length *= 2
        }
        if (inverse) for (i in x.indices) x[i] /= size
    }
}
