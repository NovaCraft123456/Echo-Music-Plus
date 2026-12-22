package dev.novacraft.echoplus.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The native convolver is optional: on the JVM it must simply be unavailable,
 * and every entry point must degrade gracefully instead of throwing.
 */
class NativeBinauralTest {

    @Test
    fun nativeLibraryIsOptionalOnJvm() {
        // The .so only exists for Android ABIs; the JVM run must not crash.
        assertFalse(NativeBinaural.available)
        assertNull(NativeBinaural.create(floatArrayOf(0.5f, 0.2f), floatArrayOf(0.5f, 0.2f)))
    }
}
