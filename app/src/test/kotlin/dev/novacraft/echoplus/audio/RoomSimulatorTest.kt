package dev.novacraft.echoplus.audio

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomSimulatorTest {

    @Test
    fun dryMixZeroLeavesOutputUntouched() {
        val room = RoomSimulator()
        room.prepare(48000, 0.5f, 0.4f, 0.5f, 1f)
        val outL = FloatArray(1) { 0.25f }
        val outR = FloatArray(1) { -0.125f }
        for (i in 0 until 500) {
            outL[0] = 0.25f
            outR[0] = -0.125f
            room.processFrame(0.3f, 0f, true, outL, outR, 0)
            assertEquals(0.25f, outL[0], 0f)
            assertEquals(-0.125f, outR[0], 0f)
        }
    }

    @Test
    fun wetOutputIsFiniteAndBounded() {
        val room = RoomSimulator()
        room.prepare(48000, 0.6f, 0.3f, 0.6f, 1f)
        val outL = FloatArray(1)
        val outR = FloatArray(1)
        var energy = 0f
        for (i in 0 until 9600) {
            outL[0] = 0f
            outR[0] = 0f
            val x = if (i < 200) 0.5f else 0f
            room.processFrame(x, 1f, true, outL, outR, 0)
            assertFalse(outL[0].isNaN())
            assertFalse(outR[0].isNaN())
            assertTrue(abs(outL[0]) < 4f)
            assertTrue(abs(outR[0]) < 4f)
            energy += outL[0] * outL[0]
        }
        assertTrue("wet output should carry energy", energy > 1e-4f)
    }

    @Test
    fun retuneWithoutReallocationChangesTailAndStaysFinite() {
        val room = RoomSimulator()
        room.prepare(48000, 0.2f, 0.4f, 0.5f, 1f)
        val outL = FloatArray(1)
        val outR = FloatArray(1)
        // Excitation impulse.
        room.processFrame(1f, 1f, true, outL, outR, 0)
        for (i in 0 until 24000) {
            outL[0] = 0f
            outR[0] = 0f
            if (i == 5000) room.retune(0.9f, 0.8f, 0.9f, 1.5f)
            room.processFrame(0f, 1f, true, outL, outR, 0)
            assertFalse(outL[0].isNaN())
            assertFalse(outL[0].isInfinite())
        }
    }

    @Test
    fun disabledRoomClearsTailAndDoesNotResumeStaleAudio() {
        val room = RoomSimulator()
        room.prepare(48000, 0.5f, 0.4f, 0.5f, 1f)
        val outL = FloatArray(1)
        val outR = FloatArray(1)
        for (i in 0 until 400) room.processFrame(1f, 1f, true, outL, outR, 0)
        // Bypass: output stays dry and the tail is cleared.
        outL[0] = 0.1f
        outR[0] = 0.2f
        room.processFrame(0f, 1f, false, outL, outR, 0)
        assertEquals(0.1f, outL[0], 0f)
        assertEquals(0.2f, outR[0], 0f)
        // Re-enable with silence: no stale energy from before the bypass.
        var peak = 0f
        for (i in 0 until 200) {
            outL[0] = 0f
            outR[0] = 0f
            room.processFrame(0f, 1f, true, outL, outR, 0)
            peak = maxOf(peak, abs(outL[0]), abs(outR[0]))
        }
        assertEquals(0f, peak, 1e-6f)
    }

    @Test
    fun equalPowerCrossfadeAtHalfMix() {
        // With a fresh room (no tail yet) and silence input the wet path contributes zero, so
        // any dry signal is scaled by cos(pi/4) at wet mix 0.5.
        val room = RoomSimulator()
        room.prepare(48000, 0.5f, 0.4f, 0.5f, 0f)
        val outL = FloatArray(1) { 1f }
        val outR = FloatArray(1) { 1f }
        room.processFrame(0f, 0.5f, true, outL, outR, 0)
        assertEquals(0.70710677f, outL[0], 1e-3f)
        assertEquals(0.70710677f, outR[0], 1e-3f)
    }

    @Test
    fun dbToLinearIsCorrect() {
        assertEquals(1f, RoomSimulator.dbToLinear(0f), 1e-5f)
        assertEquals(2f, RoomSimulator.dbToLinear(6.0206f), 1e-3f)
        assertEquals(0.5f, RoomSimulator.dbToLinear(-6.0206f), 1e-3f)
    }
}
