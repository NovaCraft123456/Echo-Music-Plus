package dev.novacraft.echoplus.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic audio verification: ORIGINAL vs PROCESSED vs DIFFERENCE, computed
 * from actual output samples (never from changed settings).
 *
 * These tests prove signal-level behaviour on the JVM. They cannot prove perceptual
 * quality - that still requires device listening tests.
 */
class AudioVerificationTest {

    private fun processor(
        params: SpatialParams,
        rate: Int = 48000,
        channels: Int = 2,
    ): EchoPlusSpatialProcessor {
        val p = EchoPlusSpatialProcessor()
        p.params = params
        p.configure(rate, channels, EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT)
        return p
    }

    private fun queueFloats(p: EchoPlusSpatialProcessor, samples: FloatArray): FloatArray {
        val buf = ByteBuffer.allocateDirect(samples.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(samples)
        buf.position(0)
        buf.limit(samples.size * 4)
        p.queueInput(buf)
        val outBuf = p.getOutput()
        val out = FloatArray(outBuf.remaining() / 4)
        outBuf.order(ByteOrder.nativeOrder()).asFloatBuffer().get(out)
        return out
    }

    private fun rms(a: FloatArray): Float {
        var sum = 0.0
        for (v in a) sum += v.toDouble() * v
        return sqrt((sum / a.size.coerceAtLeast(1)).toFloat())
    }

    /** Deterministic music-like stereo input: tonal bed + transients, different per channel. */
    private fun musicLike(frames: Int): FloatArray = FloatArray(frames * 2) { i ->
        val t = (i / 2).toFloat()
        val tone = 0.20f * kotlin.math.sin(t * 0.043f) + 0.12f * kotlin.math.sin(t * 0.31f)
        val transient = if ((i / 2) % 2048 == 0) 0.35f else 0f
        val ch = if (i % 2 == 0) 1f else 0.82f
        (tone * ch + transient) * 0.9f
    }

    @Test
    fun spatialOnChangesTheSignalVersusBypass() {
        val frames = 2048
        val input = musicLike(frames)

        val bypass = processor(SpatialParams(enabled = false))
        val orig = queueFloats(bypass, input)

        val spatial = processor(SpatialParams(enabled = true, layout = SpeakerLayout.SURROUND_514))
        val proc = queueFloats(spatial, input)

        assertEquals(orig.size, proc.size)
        val diff = FloatArray(orig.size) { orig[it] - proc[it] }
        val diffRms = rms(diff)
        // The DIFFERENCE must be a real signal, not numerical dust.
        assertTrue("difference RMS too small: $diffRms", diffRms > 1e-3f)
        // And the processed output must not be a copy of the original.
        assertFalse("processed equals original", orig.contentEquals(proc))
    }

    @Test
    fun differentConfigurationsProduceDistinctOutput() {
        val input = musicLike(1024)
        val a = processor(SpatialParams(enabled = true, layout = SpeakerLayout.SURROUND_514))
        val outA = queueFloats(a, input)
        val b = processor(SpatialParams(enabled = true, layout = SpeakerLayout.SURROUND_714))
        val outB = queueFloats(b, input)
        val diff = FloatArray(outA.size) { outA[it] - outB[it] }
        assertTrue("5.1.4 and 7.1.4 must differ", rms(diff) > 1e-4f)

        val c = processor(SpatialParams(enabled = true, roomEnabled = true, roomWet = 0.6f))
        val outC = queueFloats(c, input)
        val diffRoom = FloatArray(outA.size) { outA[it] - outC[it] }
        assertTrue("room on/off must differ", rms(diffRoom) > 1e-4f)
    }

    @Test
    fun hrtfStrengthZeroMatchesHrtfDisabled() {
        val input = musicLike(1024)
        val zeroStrength = processor(SpatialParams(enabled = true, hrtfEnabled = true, hrtfStrength = 0f))
        val outZero = queueFloats(zeroStrength, input)
        val disabled = processor(SpatialParams(enabled = true, hrtfEnabled = false))
        val outDisabled = queueFloats(disabled, input)
        for (i in outZero.indices) {
            assertEquals("sample $i", outDisabled[i], outZero[i], 1e-5f)
        }
    }

    @Test
    fun monoInputStaysCentered() {
        val frames = 1024
        val p = processor(SpatialParams(enabled = true, hrtfEnabled = false), channels = 1)
        val mono = FloatArray(frames) { i -> 0.3f * kotlin.math.sin(i * 0.05f) }
        val out = queueFloats(p, mono)
        assertEquals(frames * 2, out.size)
        for (f in 0 until frames) {
            val l = out[f * 2]
            val r = out[f * 2 + 1]
            assertFalse(l.isNaN() || r.isNaN())
            assertEquals("frame $f must stay centered", l, r, 1e-5f)
        }
    }

    @Test
    fun limiterPreventsClippingWithoutMassiveLoudnessBoost() {
        val frames = 2048
        // Hot input near full scale.
        val input = FloatArray(frames * 2) { i -> 0.95f * kotlin.math.sin((i / 2) * 0.07f) }
        val p = processor(SpatialParams(enabled = true, limiterEnabled = true, limiterCeilingDb = -1f))
        val out = queueFloats(p, input)
        var peak = 0f
        for (v in out) {
            assertFalse(v.isNaN() || v.isInfinite())
            peak = maxOf(peak, abs(v))
        }
        assertTrue("peak $peak must respect the ceiling", peak <= 1.0f)
        // No loudness cheat: the output must not be significantly louder than the input.
        val inRms = rms(input)
        val outRms = rms(out)
        assertTrue("output RMS $outRms vs input $inRms", outRms <= inRms * 1.5f)
    }
}
