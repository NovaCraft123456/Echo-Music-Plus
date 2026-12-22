package dev.novacraft.echoplus.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialProcessorTest {

    private fun processor(
        params: SpatialParams,
        rate: Int = 48000,
        channels: Int = 2,
        encoding: Int = EchoPlusSpatialProcessor.ENCODING_PCM_16BIT,
    ): EchoPlusSpatialProcessor {
        val p = EchoPlusSpatialProcessor()
        p.params = params
        val out = p.configure(rate, channels, encoding)
        assertEquals(rate, out[0])
        return p
    }

    private fun directBuffer(bytes: Int): ByteBuffer =
        ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    private fun queueShorts(p: EchoPlusSpatialProcessor, samples: ShortArray): ShortArray {
        val buf = directBuffer(samples.size * 2)
        buf.asShortBuffer().put(samples)
        buf.position(0)
        buf.limit(samples.size * 2)
        p.queueInput(buf)
        assertEquals(0, buf.remaining())
        val outBuf = p.getOutput()
        val n = outBuf.remaining() / 2
        val out = ShortArray(n)
        outBuf.order(ByteOrder.nativeOrder()).asShortBuffer().get(out)
        return out
    }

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

    @Test
    fun passthroughPcm16StereoIsBitExact() {
        val p = processor(SpatialParams(enabled = false))
        val input = shortArrayOf(-32768, 32767, -1, 1, 0, 12345, -23456, 32767)
        val out = queueShorts(p, input)
        assertTrue(input.contentEquals(out))
        assertEquals(4, p.telemetry.bufferFrames)
        assertFalse(p.telemetry.processing)
        assertEquals(0, p.telemetry.latencyFrames)
        assertEquals(144, p.telemetry.limiterLookaheadFrames)
        assertEquals(1L, p.telemetry.blocks)
        assertEquals(1L, p.hookQueueInputCalls)
        assertEquals(1L, p.hookGetOutputCalls)
    }

    @Test
    fun passthroughFloatStereoIsBitExactAndUnclamped() {
        val p = processor(SpatialParams(enabled = false), encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT)
        val input = floatArrayOf(1.5f, -2.0f, 0.0f, -0.25f, 0.999999f, 1.000001f)
        val out = queueFloats(p, input)
        assertTrue(input.contentEquals(out))
    }

    @Test
    fun passthroughMonoIsDuplicated() {
        val p = processor(
            SpatialParams(enabled = false),
            channels = 1,
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val out = queueFloats(p, floatArrayOf(0.25f, -0.5f))
        assertTrue(floatArrayOf(0.25f, 0.25f, -0.5f, -0.5f).contentEquals(out))
    }

    @Test
    fun passthroughFoldsDiscreteChannelsByCanonicalMap() {
        // 5.1: FL, FR, FC, LFE, SL, SR
        val p6 = processor(
            SpatialParams(enabled = false),
            channels = 6,
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val out6 = queueFloats(p6, floatArrayOf(0f, 0f, 0f, 0.9f, 1f, 0f))
        assertEquals(0.70710677f, out6[0], 1e-4f)
        assertEquals(0f, out6[1], 1e-6f)

        // 7.1: FL, FR, FC, LFE, BL, BR, SL, SR
        val p8 = processor(
            SpatialParams(enabled = false),
            channels = 8,
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val onlyBackLeft = queueFloats(p8, floatArrayOf(0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f))
        assertEquals(0.5f, onlyBackLeft[0], 1e-4f)
        assertEquals(0f, onlyBackLeft[1], 1e-6f)
        val onlySideRight = queueFloats(p8, floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f))
        assertEquals(0f, onlySideRight[0], 1e-6f)
        assertEquals(0.70710677f, onlySideRight[1], 1e-4f)

        // 6.1: FL, FR, FC, LFE, BC, SL, SR -> BC goes to both ears at 0.5
        val p7 = processor(
            SpatialParams(enabled = false),
            channels = 7,
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val onlyBackCenter = queueFloats(p7, floatArrayOf(0f, 0f, 0f, 0.9f, 1f, 0f, 0f))
        assertEquals(0.5f, onlyBackCenter[0], 1e-4f)
        assertEquals(0.5f, onlyBackCenter[1], 1e-4f)
    }

    @Test
    fun outputBufferContractForAllChannelCounts() {
        for (channels in 1..8) {
            val p = processor(
                SpatialParams(enabled = false),
                channels = channels,
                encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
            )
            val frames = 5
            val input = FloatArray(frames * channels) { 0.01f * it }
            val buf = directBuffer(input.size * 4)
            buf.asFloatBuffer().put(input)
            buf.position(0)
            buf.limit(input.size * 4)
            p.queueInput(buf)
            assertEquals("input consumed for ${channels}ch", 0, buf.remaining())
            val out = p.getOutput()
            assertEquals("output bytes for ${channels}ch", frames * 2 * 4, out.remaining())
            assertEquals(0, out.position())
            assertTrue(p.isActive())
        }
    }

    @Test
    fun incompleteFrameIsDroppedAndCounted() {
        val p = processor(SpatialParams(enabled = false))
        val buf = directBuffer(4)
        buf.put(byteArrayOf(0, 1, 0))
        buf.position(0)
        buf.limit(3) // one and a half PCM16 stereo frames
        p.queueInput(buf)
        assertEquals(3, buf.position())
        assertEquals(0, p.getOutput().remaining())
        assertEquals(1L, p.telemetry.droppedFrames)
    }

    @Test
    fun unsupportedEncodingAndChannelCountAreCopiedRaw() {
        for (channels in listOf(2, 9)) {
            val p = EchoPlusSpatialProcessor()
            p.params = SpatialParams(enabled = true)
            val encoding = if (channels == 9) EchoPlusSpatialProcessor.ENCODING_PCM_16BIT else 21
            val out = p.configure(48000, channels, encoding)
            assertEquals(48000, out[0])
            assertEquals(channels, out[1])
            assertEquals(encoding, out[2])
            assertFalse(p.isActive())
            val raw = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val buf = directBuffer(raw.size)
            buf.put(raw)
            buf.position(0)
            p.queueInput(buf)
            val outBuf = p.getOutput()
            val got = ByteArray(outBuf.remaining())
            outBuf.get(got)
            assertTrue(raw.contentEquals(got))
        }
    }

    @Test
    fun spatialProcessingIsFiniteAndReportsTelemetry() {
        val p = processor(
            SpatialParams(enabled = true, layout = SpeakerLayout.SURROUND_514),
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val frames = 512
        val input = FloatArray(frames * 2) { i ->
            if (i % 2 == 0) 0.25f * kotlin.math.sin(i * 0.05).toFloat() else 0.25f
        }
        val out = queueFloats(p, input)
        assertEquals(frames * 2, out.size)
        for (v in out) {
            assertFalse("NaN in output", v.isNaN())
            assertFalse("Inf in output", v.isInfinite())
            assertTrue("output range", abs(v) <= 1.0f)
        }
        assertTrue(p.telemetry.processing)
        assertFalse(p.telemetry.bypassActive)
        assertEquals(144, p.telemetry.latencyFrames)
        assertEquals(144, p.telemetry.limiterLookaheadFrames)
        assertEquals(512, p.telemetry.bufferFrames)
        assertTrue(p.telemetry.line().contains("limiter_lookahead=144"))
    }

    @Test
    fun limiterOffStillKeepsLookaheadLatency() {
        val p = processor(
            SpatialParams(enabled = true, limiterEnabled = false),
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        queueFloats(p, FloatArray(128 * 2) { 0.1f })
        assertTrue(p.telemetry.processing)
        assertEquals(144, p.telemetry.latencyFrames)
        assertFalse(p.telemetry.limiterEnabled)
    }

    @Test
    fun yawAndSliderUpdatesDoNotRebuildOrAllocateDecoders() {
        val p = processor(
            SpatialParams(enabled = true, layout = SpeakerLayout.SURROUND_514, hrtfId = "neutral"),
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val frames = 64
        val input = FloatArray(frames * 2) { 0.1f }
        queueFloats(p, input)
        val creations = SpeakerDecoder.creations
        // Move the head enough to trigger many binaural updates; norm probe must be reused.
        for (i in 0 until 40) {
            p.headYawDeg = (i + 1) * 3f
            val out = queueFloats(p, input)
            assertEquals(frames * 2, out.size)
        }
        assertEquals(creations, SpeakerDecoder.creations)
        // Sliders that only affect ramped controls do not rebuild the decoder either.
        p.params = p.params.copy(upmix = 0.3f, centerGain = 0.5f, lfeGain = 0.4f, outputTrimDb = 2f)
        queueFloats(p, input)
        assertEquals(creations, SpeakerDecoder.creations)
        // Changing layout is a discrete rebuild and is allowed to allocate a new decoder.
        p.params = p.params.copy(layout = SpeakerLayout.SURROUND_714)
        queueFloats(p, input)
        assertTrue(SpeakerDecoder.creations > creations)
    }

    @Test
    fun outputTrimRampsOverTenMilliseconds() {
        val p = processor(
            SpatialParams(
                enabled = true,
                limiterEnabled = false,
                outputTrimDb = 0f,
                hrtfEnabled = false,
            ),
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val block = 512
        var steady = 0f
        repeat(6) {
            val out = queueFloats(p, FloatArray(block * 2) { 0.05f })
            steady = out[(block - 1) * 2]
        }
        assertTrue("steady output should be non-zero", abs(steady) > 1e-4f)
        // +6.02 dB is a factor of two in linear gain.
        p.params = p.params.copy(outputTrimDb = 6.0206f)
        val first = queueFloats(p, FloatArray(block * 2) { 0.05f })
        val ratioFirst = abs(first[0]) / abs(steady)
        assertTrue("first sample must not jump (ratio $ratioFirst)", ratioFirst < 1.1f)
        // After the 480-sample ramp the new gain is in place.
        val later = queueFloats(p, FloatArray(block * 2) { 0.05f })
        val ratioLater = abs(later[(block - 1) * 2]) / abs(steady)
        assertEquals(2.0f, ratioLater, 0.05f)
    }

    @Test
    fun headphoneEqStrengthZeroLeavesDryPath() {
        // With strength 0 the HP blend target is 0, so the output equals the profile-off run.
        val base = SpatialParams(
            enabled = true,
            limiterEnabled = false,
            hpProfileId = "soft_warm",
            hpEnabled = false,
            hrtfEnabled = false,
        )
        val p0 = processor(base, encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT)
        val p1 = processor(
            base.copy(hpEnabled = true, hpStrength = 0f),
            encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT,
        )
        val input = FloatArray(1024 * 2) { i -> 0.2f * kotlin.math.sin(i * 0.03).toFloat() }
        val a0 = queueFloats(p0, input)
        val a1 = queueFloats(p1, input)
        for (i in a0.indices) assertEquals(a0[i], a1[i], 1e-5f)
    }

    @Test
    fun configureAndFlushCountersAreVisible() {
        val p = processor(SpatialParams(enabled = true), encoding = EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT)
        assertEquals(1L, p.hookConfigureCalls)
        assertTrue(p.hookLastInputFormat.contains("48000Hz/2ch/enc4"))
        p.flush()
        assertEquals(1L, p.hookFlushCalls)
        assertEquals(0, p.getOutput().remaining())
        assertTrue(p.hookActivity().contains("configure=1"))
    }
}
