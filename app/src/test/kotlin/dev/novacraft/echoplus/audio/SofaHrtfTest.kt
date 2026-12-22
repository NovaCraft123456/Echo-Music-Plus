package dev.novacraft.echoplus.audio

import dev.novacraft.echoplus.core.SofaFiles
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SOFA plumbing that can run on the JVM: id encoding, the file registry, the bundled
 * resource and graceful fallback when the native reader is unavailable. Actual HRIR
 * interpolation is native and unverified on device.
 */
class SofaHrtfTest {

    @Test
    fun `sofa ids round trip and reject other values`() {
        val id = SofaHrtf.idOf("kemar.sofa")
        assertEquals("sofa:kemar.sofa", id)
        assertEquals("kemar.sofa", SofaHrtf.fileOf(id))
        assertNull(SofaHrtf.fileOf("off"))
        assertNull(SofaHrtf.fileOf(null))
        assertNull(SofaHrtf.fileOf("sofa:"))
        assertNull(SofaHrtf.fileOf("kemar"))
        // A measured prototype id is not a SOFA id.
        assertNull(SofaHrtf.fileOf(MeasuredHrtfProfiles.kemar.id))
    }

    @Test
    fun `registry stores immutable entries by id`() {
        SofaRegistry.clear()
        SofaRegistry.put("a.sofa", byteArrayOf(1, 2, 3))
        SofaRegistry.put("b.sofa", byteArrayOf(4))
        assertArrayEquals(byteArrayOf(1, 2, 3), SofaRegistry.get("a.sofa"))
        assertEquals(listOf("a.sofa", "b.sofa"), SofaRegistry.ids())
        assertNull(SofaRegistry.get("missing.sofa"))
        SofaRegistry.clear()
        assertTrue(SofaRegistry.ids().isEmpty())
    }

    @Test
    fun `bundled SOFA resource loads from the module resources`() {
        SofaFiles.loadBundled()
        val bytes = SofaRegistry.get(SofaFiles.BUNDLED_ID)
        assertNotNull("bundled SOFA resource must be packaged", bytes)
        requireNotNull(bytes)
        // HDF5 container signature plus SOFA attributes: this is a real dataset, not a stub.
        assertEquals(0x89.toByte(), bytes[0])
        assertEquals('H'.code.toByte(), bytes[1])
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue("SOFA conventions missing", text.contains("SOFA"))
        assertTrue("Data.IR missing", text.contains("Data.IR"))
    }

    @Test
    fun `directory import picks only sofa files`() {
        val dir = Files.createTempDirectory("echoplus-sofa").toFile()
        try {
            File(dir, "first.sofa").writeBytes(byteArrayOf(9, 8, 7))
            File(dir, "second.SOFA").writeBytes(byteArrayOf(6))
            File(dir, "notes.txt").writeText("not a sofa file")
            SofaFiles.loadDirectory(dir)
            assertArrayEquals(byteArrayOf(9, 8, 7), SofaRegistry.get("first.sofa"))
            assertArrayEquals(byteArrayOf(6), SofaRegistry.get("second.SOFA"))
            assertNull(SofaRegistry.get("notes.txt"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `native reader is unavailable on the JVM and fails closed`() {
        assertFalse(SofaHrtf.available)
        assertNull(SofaHrtf.open("echo-test-hrtf.sofa", 48000))
    }

    @Test
    fun `processor falls back to the estimated model when SOFA cannot open`() {
        val p = EchoPlusSpatialProcessor()
        p.params =
            SpatialParams(
                enabled = true,
                hrtfEnabled = true,
                measuredHrtfId = SofaHrtf.idOf(SofaFiles.BUNDLED_ID),
            )
        p.configure(48000, 2, EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT)
        assertEquals("off", p.telemetry.measuredHrtf)

        val samples = FloatArray(256 * 2) { 0.1f * kotlin.math.sin(it * 0.04).toFloat() }
        val buf = ByteBuffer.allocateDirect(samples.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(samples)
        buf.position(0)
        buf.limit(samples.size * 4)
        p.queueInput(buf)
        assertEquals(0, buf.remaining())
        val out = p.getOutput()
        val got = FloatArray(out.remaining() / 4)
        out.order(ByteOrder.nativeOrder()).asFloatBuffer().get(got)
        assertEquals(samples.size, got.size)
        for (v in got) {
            assertFalse(v.isNaN())
            assertFalse(v.isInfinite())
        }
        assertFalse(p.telemetry.measuredHrtfNative)
    }
}
