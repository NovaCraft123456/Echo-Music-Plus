package dev.novacraft.echoplus.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end contract of the measured-HRTF path: profile lookup, FIR correctness with
 * non-power-of-two tap counts, speaker integration and the processor wiring
 * (params -> binaural -> render loop -> telemetry). The native library is unavailable on
 * the JVM, so these tests exercise the Kotlin fallback; the native branch is build-tested.
 */
class MeasuredHrtfIntegrationTest {

    @Test
    fun `profile lookup is opt-in and never falls back silently`() {
        assertNull(MeasuredHrtfProfiles.byId("off"))
        assertNull(MeasuredHrtfProfiles.byId(null))
        assertNull(MeasuredHrtfProfiles.byId("does-not-exist"))
        assertEquals("kemar", MeasuredHrtfProfiles.byId("kemar")?.id)
        assertEquals("related", MeasuredHrtfProfiles.byId("related")?.id)
        assertEquals(2, MeasuredHrtfProfiles.all.size)
        // Defaults keep the estimated model in charge.
        assertEquals("off", SpatialParams().measuredHrtfId)
    }

    @Test
    fun `ring size is a power of two large enough for every tap`() {
        for (taps in listOf(1, 3, 30, 34, 64, 65)) {
            val size = measuredRingSize(taps)
            assertTrue("size $size for $taps taps", size >= taps + 1)
            assertEquals("size $size must be a power of two", 0, size and (size - 1))
        }
    }

    @Test
    fun `FIR matches a naive convolution for non-power-of-two taps`() {
        val profile = MeasuredHrtfProfiles.kemar // 34 left taps, 30 right taps
        val filter = MeasuredHrtfFilter(profile.leftTaps.size)
        filter.setTaps(profile.leftTaps, profile.rightTaps)
        assertFalse("JVM build has no native library", filter.usesNative)

        val frames = 96
        val input = FloatArray(frames) { i -> 0.2f * kotlin.math.sin(i * 0.07).toFloat() }
        val outL = FloatArray(frames)
        val outR = FloatArray(frames)
        filter.processBlock(input, frames, outL, outR)
        for (n in 0 until frames) {
            assertEquals(naive(input, n, profile.leftTaps), outL[n], 1e-6f)
            assertEquals(naive(input, n, profile.rightTaps), outR[n], 1e-6f)
        }

        // A second block continues the same history across calls.
        val second = FloatArray(16) { 0.1f }
        val out2L = FloatArray(16)
        val out2R = FloatArray(16)
        filter.processBlock(second, 16, out2L, out2R)
        val all = input + second
        for (n in 0 until 16) {
            assertEquals(naive(all, frames + n, profile.leftTaps), out2L[n], 1e-6f)
            assertEquals(naive(all, frames + n, profile.rightTaps), out2R[n], 1e-6f)
        }
        filter.close()
    }

    @Test
    fun `reset clears FIR history but keeps the installed taps`() {
        val tapsL = floatArrayOf(0.5f, 0.25f)
        val tapsR = floatArrayOf(0.4f, -0.1f)
        val filter = MeasuredHrtfFilter(8)
        filter.setTaps(tapsL, tapsR)
        val input = FloatArray(4) { 0.2f }
        val outL = FloatArray(4)
        val outR = FloatArray(4)
        filter.processBlock(input, 4, outL, outR)

        filter.reset()
        val afterL = FloatArray(4)
        val afterR = FloatArray(4)
        filter.processBlock(input, 4, afterL, afterR)

        val fresh = MeasuredHrtfFilter(8)
        fresh.setTaps(tapsL, tapsR)
        val freshL = FloatArray(4)
        val freshR = FloatArray(4)
        fresh.processBlock(input, 4, freshL, freshR)
        org.junit.Assert.assertArrayEquals(freshL, afterL, 1e-6f)
        org.junit.Assert.assertArrayEquals(freshR, afterR, 1e-6f)
        filter.close()
        fresh.close()
    }

    @Test
    fun `speaker switches between measured and estimated models`() {
        val speaker = BinauralSpeaker(azimuthDeg = 30f, elevationDeg = 0f, isLfe = false, distanceM = 2.4f)
        val neutral = HrtfProfiles.byId("neutral")

        speaker.measuredHrtfProfile = MeasuredHrtfProfiles.kemar
        speaker.update(neutral, 48000, 0f, 1f)
        assertNotNull(speaker.measuredFilter)
        assertTrue(speaker.gainLeft.isFinite() && speaker.gainRight.isFinite())
        assertTrue(speaker.delayLeft in 0..96 && speaker.delayRight in 0..96)

        // Back to the estimated model: the profile is cleared (the FIR may stay allocated
        // for a later SOFA selection) and the estimated gains are finite.
        speaker.measuredHrtfProfile = null
        speaker.update(neutral, 48000, 0f, 1f)
        assertNull(speaker.measuredHrtfProfile)
        assertTrue(speaker.gainLeft.isFinite() && speaker.gainRight.isFinite())
        speaker.releaseMeasured()
        assertNull(speaker.measuredFilter)
    }

    @Test
    fun `LFE measured path stays finite`() {
        val lfe = BinauralSpeaker(azimuthDeg = 0f, elevationDeg = -20f, isLfe = true, distanceM = 2.4f)
        lfe.measuredHrtfProfile = MeasuredHrtfProfiles.related
        lfe.update(HrtfProfiles.byId("neutral"), 48000, 15f, 1.2f)
        assertEquals(0, lfe.delayLeft)
        assertEquals(0, lfe.delayRight)
        assertTrue(lfe.gainLeft.isFinite() && lfe.gainRight.isFinite())
        assertFalse(lfe.elevationActive)
        lfe.releaseMeasured()
    }

    @Test
    fun `processor connects measured profile and renders through it`() {
        val base = SpatialParams(
            enabled = true,
            layout = SpeakerLayout.SURROUND_514,
            hrtfEnabled = true,
        )
        val measured = processor(base.copy(measuredHrtfId = "kemar"))
        assertEquals("kemar", measured.telemetry.measuredHrtf)
        assertFalse("no native library on the JVM", measured.telemetry.measuredHrtfNative)

        val estimated = processor(base)
        assertEquals("off", estimated.telemetry.measuredHrtf)

        val frames = 1024
        val input = FloatArray(frames * 2) { i -> 0.2f * kotlin.math.sin(i * 0.05).toFloat() }
        val outMeasured = queueFloats(measured, input)
        val outEstimated = queueFloats(estimated, input)
        assertEquals(frames * 2, outMeasured.size)
        for (v in outMeasured) {
            assertFalse(v.isNaN())
            assertFalse(v.isInfinite())
            assertTrue(abs(v) <= 1f)
        }
        // The measured ear filters run in the render loop, so the wet output differs.
        var differs = false
        for (i in outMeasured.indices) {
            if (abs(outMeasured[i] - outEstimated[i]) > 1e-6f) {
                differs = true
                break
            }
        }
        assertTrue("measured render must differ from the estimated one", differs)
        assertTrue(measured.telemetry.line().contains("measured_hrtf=kemar"))

        // Selecting "off" goes back to the estimated model on the next block.
        measured.params = measured.params.copy(measuredHrtfId = "off")
        queueFloats(measured, input)
        assertEquals("off", measured.telemetry.measuredHrtf)
        assertTrue(measured.telemetry.line().contains("measured_hrtf=off"))
    }

    @Test
    fun `measured render keeps the output buffer contract for every channel count`() {
        for (channels in 1..8) {
            val p = processor(
                SpatialParams(enabled = true, measuredHrtfId = "kemar"),
                channels = channels,
            )
            val frames = 64
            val input = FloatArray(frames * channels) { 0.01f * it }
            val buf = directBuffer(input.size * 4)
            buf.asFloatBuffer().put(input)
            buf.position(0)
            buf.limit(input.size * 4)
            p.queueInput(buf)
            assertEquals("input consumed for ${channels}ch", 0, buf.remaining())
            val out = p.getOutput()
            assertEquals("output bytes for ${channels}ch", frames * 2 * 4, out.remaining())
            val samples = FloatArray(out.remaining() / 4)
            out.order(ByteOrder.nativeOrder()).asFloatBuffer().get(samples)
            for (v in samples) {
                assertFalse("NaN for ${channels}ch", v.isNaN())
                assertFalse("Inf for ${channels}ch", v.isInfinite())
            }
            assertNotEquals("off", p.telemetry.measuredHrtf)
        }
    }

    private fun naive(input: FloatArray, n: Int, taps: FloatArray): Float {
        var acc = 0f
        for (t in taps.indices) {
            val idx = n - t
            if (idx >= 0) acc += taps[t] * input[idx]
        }
        return acc.coerceIn(-1f, 1f)
    }

    private fun processor(
        params: SpatialParams,
        channels: Int = 2,
    ): EchoPlusSpatialProcessor {
        val p = EchoPlusSpatialProcessor()
        p.params = params
        p.configure(48000, channels, EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT)
        return p
    }

    private fun directBuffer(bytes: Int): ByteBuffer =
        ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    private fun queueFloats(p: EchoPlusSpatialProcessor, samples: FloatArray): FloatArray {
        val buf = directBuffer(samples.size * 4)
        buf.asFloatBuffer().put(samples)
        buf.position(0)
        buf.limit(samples.size * 4)
        p.queueInput(buf)
        assertEquals(0, buf.remaining())
        val outBuf = p.getOutput()
        val n = outBuf.remaining() / 4
        val out = FloatArray(n)
        outBuf.order(ByteOrder.nativeOrder()).asFloatBuffer().get(out)
        return out
    }
}
