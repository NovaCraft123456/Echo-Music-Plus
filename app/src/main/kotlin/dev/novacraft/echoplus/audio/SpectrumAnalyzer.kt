package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Small real-time spectrum analyzer for the Sound tab visualizer.
 * 1024-point radix-2 FFT, Hann window, log-spaced bands from 30 Hz to 16 kHz.
 */
class SpectrumAnalyzer(
    private val fftSize: Int = 1024,
    val bands: Int = BANDS,
    private val sampleRate: Int = TestSignals.SAMPLE_RATE,
) {
    private val re = FloatArray(fftSize)
    private val im = FloatArray(fftSize)
    private val window = FloatArray(fftSize) { 0.5f - 0.5f * cos(2.0 * PI * it / (fftSize - 1)).toFloat() }
    private val bandStart = IntArray(bands)
    private val bandEnd = IntArray(bands)

    init {
        val minHz = 30.0
        val maxHz = 16000.0
        val binHz = sampleRate.toDouble() / fftSize
        for (b in 0 until bands) {
            val f0 = minHz * (maxHz / minHz).pow(b.toDouble() / bands)
            val f1 = minHz * (maxHz / minHz).pow((b + 1).toDouble() / bands)
            val s = (f0 / binHz).toInt().coerceIn(1, fftSize / 2 - 1)
            val e = (f1 / binHz).toInt().coerceIn(s + 1, fftSize / 2)
            bandStart[b] = s
            bandEnd[b] = e
        }
    }

    /**
     * Analyzes [frames] stereo PCM16 frames from [samples] (interleaved L, R) and writes
     * [bands] values in 0..1 into [out].
     */
    fun analyze(samples: ShortArray, frames: Int, out: FloatArray) {
        val n = minOf(frames, fftSize)
        for (i in 0 until fftSize) {
            val v = if (i < n) {
                val mono = (samples[i * 2].toFloat() + samples[i * 2 + 1].toFloat()) * 0.5f / 32768f
                mono * window[i]
            } else {
                0f
            }
            re[i] = v
            im[i] = 0f
        }
        fft()

        for (b in 0 until bands) {
            val s = bandStart[b]
            val e = bandEnd[b]
            var sum = 0f
            for (k in s until e) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k]) / (fftSize * 0.5f)
                sum += mag
            }
            val avg = sum / (e - s).coerceAtLeast(1)
            val db = 20f * log10(avg + 1e-6f)
            val norm = ((db + 68f) / 62f).coerceIn(0f, 1f)
            // A gentle curve so quiet high bands stay visible.
            out[b] = sqrt(norm)
        }
    }

    private fun fft() {
        val n = fftSize
        // Bit-reversal permutation.
        var j = 0
        for (i in 0 until n) {
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
            var bit = n shr 1
            while (bit > 0 && (j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wRe = cos(ang).toFloat()
            val wIm = kotlin.math.sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var curRe = 1f
                var curIm = 0f
                val half = len shr 1
                for (k in 0 until half) {
                    val a = i + k
                    val b = a + half
                    val tr = re[b] * curRe - im[b] * curIm
                    val ti = re[b] * curIm + im[b] * curRe
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    companion object {
        const val BANDS = 32
    }
}
