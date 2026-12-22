package dev.novacraft.echoplus.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The runtime status must never report "processing" merely because the module
 * is loaded, and must mirror the actual telemetry of the DSP path.
 */
class AudioRuntimeStatusTest {

    private fun processor(params: SpatialParams = SpatialParams(enabled = false)): EchoPlusSpatialProcessor {
        val p = EchoPlusSpatialProcessor()
        p.params = params
        p.configure(48000, 2, EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT)
        return p
    }

    private fun queue(p: EchoPlusSpatialProcessor, frames: Int) {
        val samples = FloatArray(frames * 2) { 0.05f }
        val buf = ByteBuffer.allocateDirect(samples.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(samples)
        buf.position(0)
        buf.limit(samples.size * 4)
        p.queueInput(buf)
        p.getOutput()
    }

    @Test
    fun loadedButIdleIsNotProcessing() {
        val p = processor()
        val status = p.runtimeStatus()
        assertTrue("module is loaded", status.moduleLoaded)
        assertTrue("configure was called", status.processorDiscovered)
        assertFalse("no buffer yet -> not attached", status.processorAttached)
        assertFalse("no render yet -> not processing", status.processingActive)
    }

    @Test
    fun passthroughIsAttachedButNotProcessing() {
        val p = processor(SpatialParams(enabled = false))
        queue(p, 128)
        val status = p.runtimeStatus()
        assertTrue("buffers flowed", status.processorAttached)
        assertFalse("passthrough is not processing", status.processingActive)
        assertFalse("spatial is off", status.spatialEnabled)
        assertEquals(48000, status.sampleRate)
        assertEquals(2, status.channels)
        assertTrue(status.summary().contains("attached=true"))
    }

    @Test
    fun spatialPathReportsProcessing() {
        val p = processor(SpatialParams(enabled = true))
        queue(p, 512)
        val status = p.runtimeStatus()
        assertTrue(status.processorAttached)
        assertTrue("spatial render must report processing", status.processingActive)
        assertTrue(status.spatialEnabled)
        assertFalse(status.bypassed)
        assertTrue(status.latencyFrames > 0)
    }

    @Test
    fun bypassIsReportedAsBypassNotProcessing() {
        val p = processor(SpatialParams(enabled = false, bypass = true))
        queue(p, 128)
        val status = p.runtimeStatus()
        assertTrue(status.bypassed)
        assertFalse(status.processingActive)
        assertFalse(status.spatialEnabled)
    }
}
