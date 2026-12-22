package dev.novacraft.echoplus.audio

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputLimiterTest {

    @Test
    fun outputIsDelayedByLookaheadFrames() {
        val limiter = OutputLimiter()
        limiter.prepare(48000, -1f)
        limiter.enabled = false
        val len = limiter.lookaheadFrames
        assertEquals(144, len)
        val out = FloatArray(2)
        var firstNonZero = -1
        for (i in 0 until len + 10) {
            val x = if (i == 0) 0.25f else 0f
            limiter.process(x, -x, out, 0)
            if (out[0] != 0f && firstNonZero < 0) firstNonZero = i
        }
        assertEquals(len, firstNonZero)
    }

    @Test
    fun disabledLimiterIsUnityGainAndReset() {
        val limiter = OutputLimiter()
        limiter.prepare(48000, -6f)
        limiter.enabled = false
        val out = FloatArray(2)
        var peak = 0f
        for (i in 0 until 2000) {
            val x = if (i % 100 == 0) 0.8f else 0f
            limiter.process(x, x, out, 0)
            peak = maxOf(peak, abs(out[0]))
        }
        // Even though the signal goes over the ceiling, bypass keeps the dry level.
        assertEquals(0.8f, peak, 1e-4f)
        assertEquals(0f, limiter.gainReductionDb, 1e-6f)
    }

    @Test
    fun outputNeverExceedsCeilingOnTransients() {
        for (ceilingDb in listOf(-0.5f, -3f, -6f)) {
            val limiter = OutputLimiter()
            limiter.prepare(48000, ceilingDb)
            val ceiling = Math.pow(10.0, ceilingDb / 20.0).toFloat()
            val out = FloatArray(2)
            // Loud sustained input, alternating impulses and a DC step.
            for (i in 0 until 4000) {
                val x =
                    when {
                        i % 250 == 0 -> 1.0f
                        i in 1000..2000 -> 0.9f
                        else -> 0.001f * (i % 17 - 8)
                    }
                limiter.process(x, -0.8f * x, out, 0)
                assertTrue("L over ceiling at $i: ${out[0]}", abs(out[0]) <= ceiling + 1e-5f)
                assertTrue("R over ceiling at $i: ${out[1]}", abs(out[1]) <= ceiling + 1e-5f)
            }
        }
    }

    @Test
    fun lookaheadStartsReducingGainBeforePeakExits() {
        val limiter = OutputLimiter()
        limiter.prepare(48000, -6f)
        val ceiling = Math.pow(10.0, -6.0 / 20.0).toFloat()
        val out = FloatArray(2)
        // Quiet lead-in fills the delay line.
        for (i in 0 until 300) limiter.process(0.01f, 0.01f, out, 0)
        limiter.beginBlock()
        // A loud peak enters the delay line; it exits lookaheadFrames later.
        limiter.process(1.0f, 1.0f, out, 0)
        limiter.process(0f, 0f, out, 0) // exiting sample here is still from the quiet lead-in
        assertTrue(abs(out[0]) < 0.05f)
        // Continue with silence until the peak has exited; its sample must be capped exactly at
        // the ceiling because the gain had lookaheadFrames to settle.
        var peakOut = 0f
        for (i in 0 until limiter.lookaheadFrames) {
            limiter.process(0f, 0f, out, 0)
            peakOut = maxOf(peakOut, abs(out[0]))
        }
        assertEquals(ceiling, peakOut, 1e-4f)
        limiter.endBlock()
        assertTrue("gain reduction should be reported", limiter.gainReductionDb > 5f)
        // After the transient, gain recovers toward unity.
        for (i in 0 until 48000) limiter.process(0f, 0f, out, 0)
        limiter.beginBlock()
        limiter.process(0f, 0f, out, 0)
        limiter.endBlock()
        assertEquals(0f, limiter.gainReductionDb, 0.5f)
    }

    @Test
    fun primeKeepsTimeLineAlignedWhenSwitchingFromBypass() {
        val limiter = OutputLimiter()
        limiter.prepare(48000, -1f)
        val out = FloatArray(2)
        // Primed with a known ramp, as the passthrough path does.
        for (i in 0 until 300) limiter.prime(i / 1000f, i / 1000f)
        limiter.process(0.5f, 0.5f, out, 0)
        // Exiting value is the sample written lookaheadFrames earlier: (300 - 144) / 1000.
        assertEquals((300 - limiter.lookaheadFrames) / 1000f, out[0], 1e-4f)
    }

    @Test
    fun ceilingChangeAppliesWithoutReset() {
        val limiter = OutputLimiter()
        limiter.prepare(48000, -1f)
        limiter.setCeiling(-6f)
        val out = FloatArray(2)
        val ceiling = Math.pow(10.0, -6.0 / 20.0).toFloat()
        var peak = 0f
        for (i in 0 until 1500) {
            limiter.process(0.8f, 0.8f, out, 0)
            assertTrue(abs(out[0]) <= ceiling + 1e-5f)
            peak = maxOf(peak, abs(out[0]))
        }
        assertEquals(ceiling, peak, 1e-4f)
    }
}
