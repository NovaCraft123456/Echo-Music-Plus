package dev.novacraft.echoplus.audio

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * SOFA HRTF files available to this process, by id (file name).
 *
 * The dashboard registers the bundled file and imported files in its own process for the
 * preview; the injected module registers the bundled file and the module's shared data
 * directory for Echo's process. Entries are immutable byte arrays, replaced as a whole.
 */
object SofaRegistry {
    private val files = ConcurrentHashMap<String, ByteArray>()

    fun put(id: String, bytes: ByteArray) {
        if (id.isNotEmpty() && bytes.isNotEmpty()) files[id] = bytes
    }

    fun get(id: String): ByteArray? = files[id]

    fun ids(): List<String> = files.keys.sorted()

    fun clear() = files.clear()
}

/**
 * SOFA HRIR lookups through the vendored libmysofa (see `cpp/libmysofa`).
 *
 * Like [NativeBinaural], the library is loaded defensively: on the JVM (unit tests) or an
 * ABI without the native build, [available] is false and callers keep the estimated or
 * prototype measured model. Handles are cached per (id, sample rate, byte array) because
 * opening a file parses the whole HDF5 container.
 */
object SofaHrtf {

    /** Preference values look like "sofa:&lt;file name&gt;". */
    const val ID_PREFIX = "sofa:"

    /** Preference id for a SOFA file name. */
    fun idOf(fileName: String): String = ID_PREFIX + fileName

    /** File name of a "sofa:&lt;name&gt;" preference value, or null for anything else. */
    fun fileOf(id: String?): String? {
        if (id == null || !id.startsWith(ID_PREFIX)) return null
        return id.removePrefix(ID_PREFIX).takeIf { it.isNotEmpty() }
    }

    private val loaded: Boolean =
        runCatching { System.loadLibrary("echo_binaural") }.isSuccess

    /** True when the SOFA reader is part of the loaded native library. */
    val available: Boolean get() = loaded

    private external fun nativeOpen(bytes: ByteArray, sampleRate: Int): Long
    private external fun nativeTapCount(handle: Long): Int
    private external fun nativeFilter(
        handle: Long,
        x: Float,
        y: Float,
        z: Float,
        outL: FloatArray,
        outR: FloatArray,
    ): Boolean
    private external fun nativeClose(handle: Long)

    private var cachedId: String? = null
    private var cachedRate = 0
    private var cachedBytes: ByteArray? = null
    private var cached: Handle? = null

    /**
     * Opens (or returns the cached) SOFA handle for [id] at [sampleRate].
     * Returns null when the file is not registered or cannot be parsed.
     */
    @Synchronized
    fun open(id: String, sampleRate: Int): Handle? {
        if (!loaded || sampleRate <= 0) return null
        val bytes = SofaRegistry.get(id) ?: return null
        val existing = cached
        if (existing != null && cachedId == id && cachedRate == sampleRate && cachedBytes === bytes) {
            return existing
        }
        val ptr = runCatching { nativeOpen(bytes, sampleRate) }.getOrDefault(0L)
        if (ptr == 0L) return null
        existing?.close()
        val handle = Handle(ptr)
        cachedId = id
        cachedRate = sampleRate
        cachedBytes = bytes
        cached = handle
        return handle
    }

    /** One parsed SOFA dataset. Owned and cached by [SofaHrtf]; do not close per block. */
    class Handle internal constructor(private val ptr: Long) : AutoCloseable {
        val tapCount: Int = if (ptr != 0L) nativeTapCount(ptr) else 0
        private var closed = false

        /**
         * Writes the interpolated left/right HRIR for a direction into [outL]/[outR]
         * (each must hold at least [tapCount] samples). Allocation-free.
         */
        fun filter(azimuthDeg: Float, elevationDeg: Float, outL: FloatArray, outR: FloatArray): Boolean {
            if (ptr == 0L || tapCount <= 0) return false
            if (outL.size < tapCount || outR.size < tapCount) return false
            // SOFA coordinates: +x front, +y left, +z up. Our azimuth is positive right.
            val azRad = azimuthDeg * PI.toFloat() / 180f
            val elRad = elevationDeg * PI.toFloat() / 180f
            val cosEl = cos(elRad)
            val x = cos(azRad) * cosEl
            val y = -sin(azRad) * cosEl
            val z = sin(elRad)
            return nativeFilter(ptr, x, y, z, outL, outR)
        }

        override fun close() {
            if (closed) return
            closed = true
            if (ptr != 0L) runCatching { nativeClose(ptr) }
        }
    }
}
