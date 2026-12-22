package dev.novacraft.echoplus.audio

/**
 * Optional native binaural FIR convolver (`libecho_binaural.so`, arm64-v8a).
 *
 * The library is loaded defensively: on the JVM (unit tests) or on an ABI
 * without the native build, [available] is false and callers must keep using
 * the pure-Kotlin path. Every native call is guarded, so a missing or broken
 * library can never crash the host.
 *
 * Thread-safety: one [Handle] must be used from a single thread at a time
 * (the audio thread); [available] and loading are safe everywhere.
 */
object NativeBinaural {

    /** True when the native library was loaded successfully. */
    val available: Boolean =
        runCatching { System.loadLibrary("echo_binaural") }.isSuccess

    private external fun nativeCreate(tapsL: FloatArray, tapsR: FloatArray): Long
    private external fun nativeSetTaps(handle: Long, tapsL: FloatArray, tapsR: FloatArray): Boolean
    private external fun nativeProcess(
        handle: Long,
        inL: FloatArray,
        inR: FloatArray,
        outL: FloatArray,
        outR: FloatArray,
        frames: Int,
    )
    private external fun nativeDestroy(handle: Long)

    /** Owns one native convolution state. Close it when the filter no longer applies. */
    class Handle internal constructor(internal val ptr: Long) : AutoCloseable {
        private var closed = false

        /**
         * Filters [frames] samples in place from the input arrays into the output arrays.
         * Returns false when the native call was not possible (handle closed/unavailable).
         */
        fun process(
            inL: FloatArray,
            inR: FloatArray,
            outL: FloatArray,
            outR: FloatArray,
            frames: Int,
        ): Boolean {
            if (closed || !available || ptr == 0L) return false
            val n = frames.coerceAtMost(minOf(inL.size, inR.size, outL.size, outR.size))
            if (n <= 0) return false
            return runCatching {
                nativeProcess(ptr, inL, inR, outL, outR, n)
            }.isSuccess
        }

        /**
         * Replaces the ear filters without dropping the history. Returns false when the
         * native call was not possible (handle closed/unavailable).
         */
        fun setTaps(tapsL: FloatArray, tapsR: FloatArray): Boolean {
            if (closed || !available || ptr == 0L) return false
            if (tapsL.isEmpty() || tapsR.isEmpty()) return false
            return runCatching { nativeSetTaps(ptr, tapsL, tapsR) }.getOrDefault(false)
        }

        override fun close() {
            if (closed) return
            closed = true
            if (ptr != 0L) runCatching { nativeDestroy(ptr) }
        }
    }

    /**
     * Creates a convolution state for the given ear filters, or null when the
     * native library is unavailable (JVM tests, unsupported ABI).
     */
    fun create(tapsL: FloatArray, tapsR: FloatArray): Handle? {
        if (!available || tapsL.isEmpty() || tapsR.isEmpty()) return null
        val ptr = runCatching { nativeCreate(tapsL, tapsR) }.getOrDefault(0L)
        return if (ptr != 0L) Handle(ptr) else null
    }
}
