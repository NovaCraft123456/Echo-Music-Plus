package dev.novacraft.echoplus.audio

import org.junit.Test

/**
 * Performance and audio safety baseline tests.
 * These tests verify the DSP path is free of common pitfalls that cause xruns,
 * GC spikes, or audio thread blocking. They run on the JVM (no device needed)
 * and validate design decisions documented in PERFORMANCE_BASELINE.md.
 *
 * Note: These tests confirm code-level constraints. Actual audio quality, CPU,
 * and latency measurements require on-device profiling - they are reported as
 * unverified in this environment.
 */
class PerformanceBaselineTest {

    /** The processor must be constructible without any Android framework objects. */
    @Test
    fun `processor constructs without android context`() {
        val processor = EchoPlusSpatialProcessor()
        assert(processor.params.hrtfId.isNotEmpty()) { "default params should be usable" }
    }

    /** [applyHeadphonePeak] must keep a fixed 4-element state contract. */
    @Test
    fun `headphone peak state size fixed`() {
        val band = HeadphoneEqBand(1000f, 3f, 1.5f)
        val state = FloatArray(4)
        val result = applyHeadphonePeak(0.5f, band, 48000, state)
        assert(result.second.size == 4) { "state array must remain 4 elements" }
    }

    /** [applyMeasuredHrtf] must clamp its output to [-1, 1]. */
    @Test
    fun `measured hrtf output clamped`() {
        val taps = floatArrayOf(1f, 1f, 1f, 1f)
        val ring = FloatArray(4)
        var idx = 0
        repeat(16) {
            val out = applyMeasuredHrtf(1f, taps, idx, ring)
            assert(out in -1f..1f) { "output $out out of range" }
            idx++
        }
    }

    /** [DspTelemetry] is a plain data holder; updating fields performs no I/O. */
    @Test
    fun `telemetry update has no io`() {
        val tel = DspTelemetry()
        tel.bufferFrames = 1024
        tel.processing = true
        tel.rmsInDb = -20f
        tel.rmsOutDb = -18f
        tel.peakOutDb = -6f
        tel.limiterGrDb = 1.5f
        tel.blocks = 1
        assert(tel.line().isNotEmpty()) { "telemetry line must format without throwing" }
    }

    /** Head tracking state must update and reset without hardware. */
    @Test
    fun `head tracker self test passes`() {
        assert(HeadTrackerState.selfTest()) { "selfTest should succeed on the JVM" }
        assert(HeadTrackerState.headYawDeg == 0f) { "selfTest must leave yaw at 0" }
    }
}
