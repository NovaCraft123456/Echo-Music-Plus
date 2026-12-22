package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 4th-order Linkwitz-Riley crossover (two cascaded 2nd-order Butterworth sections).
 *
 * The low and high outputs are complementary in magnitude, so the bass can be
 * *moved* to the LFE channel without duplicating low-frequency energy in both
 * paths (the previous implementation added a low-passed copy on top of the full
 * range signal). Direct-form II transposed biquads, allocation-free per sample.
 */
class LinkwitzRileyCrossover(sampleRate: Int, frequencyHz: Float = 120f) {

    private val low1: Butterworth2
    private val low2: Butterworth2
    private val high1: Butterworth2
    private val high2: Butterworth2

    /** Low-band output of the last [process] call. */
    var low: Float = 0f
        private set

    /** High-band output of the last [process] call. */
    var high: Float = 0f
        private set

    init {
        val fs = sampleRate.coerceAtLeast(8000).toFloat()
        val f = frequencyHz.coerceIn(20f, fs / 8f)
        val w0 = (2.0 * PI * f / fs).toFloat()
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        // Butterworth Q for a single 2nd-order section.
        val alpha = sinW0 / (2f * 0.70710678f)

        val lpB0 = (1f - cosW0) / 2f
        val lpB1 = 1f - cosW0
        val lpB2 = lpB0
        val hpB0 = (1f + cosW0) / 2f
        val hpB1 = -(1f + cosW0)
        val hpB2 = hpB0
        val a0 = 1f + alpha
        val a1 = -2f * cosW0 / a0
        val a2 = (1f - alpha) / a0

        low1 = Butterworth2(lpB0 / a0, lpB1 / a0, lpB2 / a0, a1, a2)
        low2 = Butterworth2(lpB0 / a0, lpB1 / a0, lpB2 / a0, a1, a2)
        high1 = Butterworth2(hpB0 / a0, hpB1 / a0, hpB2 / a0, a1, a2)
        high2 = Butterworth2(hpB0 / a0, hpB1 / a0, hpB2 / a0, a1, a2)
    }

    /** Splits one sample into [low] and [high]. */
    fun process(x: Float) {
        low = low2.process(low1.process(x))
        high = high2.process(high1.process(x))
    }

    fun reset() {
        low1.reset(); low2.reset(); high1.reset(); high2.reset()
        low = 0f; high = 0f
    }

    /** One 2nd-order section, direct-form II transposed. */
    private class Butterworth2(
        private val b0: Float,
        private val b1: Float,
        private val b2: Float,
        private val a1: Float,
        private val a2: Float,
    ) {
        private var z1 = 0f
        private var z2 = 0f

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun reset() {
            z1 = 0f
            z2 = 0f
        }
    }
}
