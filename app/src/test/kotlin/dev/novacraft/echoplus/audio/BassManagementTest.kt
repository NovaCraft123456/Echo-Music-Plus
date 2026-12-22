package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Linkwitz-Riley crossover tests: band selection, complementary energy split and
 * stability. Deterministic signals only, no device needed.
 */
class BassManagementTest {

    private fun rms(values: List<Float>): Float {
        var sum = 0.0
        for (v in values) sum += v.toDouble() * v
        return sqrt((sum / values.size.coerceAtLeast(1)).toFloat())
    }

    private fun runSine(freqHz: Float, frames: Int = 96000, crossover: Float = 120f,
                       collectFrom: Int = 24000): Triple<Float, Float, Float> {
        val fs = 48000
        val xo = LinkwitzRileyCrossover(fs, crossover)
        val low = ArrayList<Float>()
        val high = ArrayList<Float>()
        val input = ArrayList<Float>()
        for (i in 0 until frames) {
            val x = sin(2.0 * PI * freqHz * i / fs).toFloat()
            xo.process(x)
            if (i >= collectFrom) {
                low.add(xo.low)
                high.add(xo.high)
                input.add(x)
            }
        }
        return Triple(rms(low), rms(high), rms(input))
    }

    @Test
    fun lowBandPassesBassAndRejectsTreble() {
        val (low, high, _) = runSine(60f)
        assertTrue("60 Hz should be mostly low: low=$low high=$high", low > 10f * high)
    }

    @Test
    fun highBandPassesTrebleAndRejectsBass() {
        val (low, high, _) = runSine(4000f)
        assertTrue("4 kHz should be mostly high: low=$low high=$high", high > 10f * low)
    }

    @Test
    fun complementarySplitConservesEnergy() {
        // For a Linkwitz-Riley crossover LP + HP is all-pass: the summed signal has
        // the same magnitude as the input at every frequency.
        val fs = 48000
        val xo = LinkwitzRileyCrossover(fs, 120f)
        var sumSq = 0.0
        var inSq = 0.0
        var n = 0
        for (i in 0 until 96000) {
            val x = sin(2.0 * PI * 120.0 * i / fs).toFloat() // at the crossover frequency
            xo.process(x)
            if (i >= 24000) {
                val s = xo.low + xo.high
                sumSq += s.toDouble() * s
                inSq += x.toDouble() * x
                n++
            }
        }
        val out = sqrt((sumSq / n).toFloat())
        val inp = sqrt((inSq / n).toFloat())
        assertTrue(
            "all-pass sum should match input: in=$inp out=$out",
            kotlin.math.abs(out - inp) < inp * 0.05f,
        )
    }

    @Test
    fun crossoverIsStableForImpulses() {
        val xo = LinkwitzRileyCrossover(48000, 120f)
        var tail = 0f
        for (i in 0 until 48000) {
            xo.process(if (i % 4800 == 0) 1f else 0f)
            assertTrue("low finite", xo.low.isFinite())
            assertTrue("high finite", xo.high.isFinite())
            if (i > 40000) tail = maxOf(tail, kotlin.math.abs(xo.low))
        }
        assertTrue("impulse response must decay, tail=$tail", tail < 0.05f)
    }
}
