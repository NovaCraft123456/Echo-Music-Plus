package dev.novacraft.echoplus.audio

/**
 * Measured HRTF filter pair from a SOFA dataset.
 * Left-channel and right-channel FIR filter taps (in sample order, starting at zero delay).
 * The filters are applied per virtual speaker in the render loop.
 *
 * In a full implementation, these would be loaded from .sofa files via libmysofa JNI.
 * For prototype/demo purposes, synthetic measured-like data is provided.
 */
data class MeasuredHrtfProfile(
    /** Profile identifier (e.g. "kemar", "related", "custom") */
    val id: String,
    /** Human-readable label */
    val label: String,
    /** Left-channel FIR taps (length = taps.size) */
    val leftTaps: FloatArray,
    /** Right-channel FIR taps (length = taps.size) */
    val rightTaps: FloatArray,
    /** Description / source note */
    val description: String,
    /** Typical head radius used, for documentation; does not affect filtering. */
    val headRadiusM: Float = 0.0875f,
)

/** Predefined measured-like profiles for prototype / demo use. */
object MeasuredHrtfProfiles {
    /** KEMAR-derived HRTF (typical front/back ambiguity resolved by pinna cues). */
    val kemar: MeasuredHrtfProfile = measuredProfile(
        "kemar",
        "KEMAR measured (synthetic prototype)",
        /* leftTaps */ floatArrayOf(
            0.001f, 0.015f, -0.003f, 0.021f, -0.012f, -0.008f, 0.019f, -0.025f,
            0.006f, 0.031f, -0.018f, -0.029f, 0.023f, 0.014f, -0.038f, 0.042f,
            -0.011f, -0.050f, 0.055f, 0.005f, -0.060f, 0.065f, -0.002f, -0.068f,
            0.070f, 0.018f, -0.072f, 0.068f, -0.025f, -0.060f, 0.048f, 0.030f,
            -0.010f, 0.000f,
        ),
        /* rightTaps */ floatArrayOf(
            -0.002f, 0.012f, 0.005f, -0.018f, 0.024f, -0.009f, -0.021f, 0.030f,
            -0.015f, 0.035f, 0.007f, -0.038f, 0.046f, -0.010f, -0.048f, 0.052f,
            0.013f, -0.055f, 0.060f, -0.018f, -0.062f, 0.065f, 0.005f, -0.065f,
            0.060f, -0.020f, -0.050f, 0.038f, -0.015f, 0.000f,
        ),
        "KEMAR dummy-head measurement (prototype). Typical front/back ambiguity resolved by pinna cues.",
        0.0875f,
    )

    /** Related-listener HRTF (simulated average, less front/back ambiguity). */
    val related: MeasuredHrtfProfile = measuredProfile(
        "related",
        "Related-listener (synthetic prototype)",
        /* leftTaps */ floatArrayOf(
            0.000f, 0.010f, -0.002f, 0.015f, -0.008f, -0.005f, 0.012f, -0.018f,
            0.005f, 0.022f, -0.010f, -0.025f, 0.016f, 0.008f, -0.028f, 0.032f,
            -0.009f, -0.030f, 0.021f, 0.012f, -0.032f, 0.035f, -0.005f, -0.035f,
            0.025f, 0.015f, -0.028f, 0.030f, -0.012f, 0.000f,
        ),
        /* rightTaps */ floatArrayOf(
            0.001f, -0.005f, 0.010f, -0.012f, 0.007f, -0.003f, -0.015f, 0.020f,
            -0.008f, 0.022f, 0.002f, -0.025f, 0.014f, -0.007f, -0.026f, 0.028f,
            -0.006f, -0.027f, 0.018f, 0.010f, -0.028f, 0.030f, -0.003f, -0.030f,
            0.022f, 0.012f, -0.025f, 0.020f, -0.008f, 0.000f,
        ),
        "Related-listener measurement (prototype). Less front/back ambiguity than KEMAR.",
        0.0875f,
    )

    /** Every selectable measured prototype. */
    val all: List<MeasuredHrtfProfile> = listOf(kemar, related)

    /**
     * Looks a measured profile up by id. Returns null for "off", null or an unknown id,
     * which keeps the estimated [HrtfProfiles] model in charge.
     */
    fun byId(id: String?): MeasuredHrtfProfile? = all.firstOrNull { it.id == id }

    private fun measuredProfile(
        id: String,
        label: String,
        leftTaps: FloatArray,
        rightTaps: FloatArray,
        description: String,
        headRadiusM: Float,
    ): MeasuredHrtfProfile = MeasuredHrtfProfile(
        id = id,
        label = label,
        leftTaps = leftTaps,
        rightTaps = rightTaps,
        description = description,
        headRadiusM = headRadiusM,
    )
}

/**
 * Smallest power of two that holds [tapCount] taps plus the current write slot.
 * The ring length defines the wrap mask; the tap count does not need to be a power of two.
 */
internal fun measuredRingSize(tapCount: Int): Int {
    var size = 1
    while (size < tapCount + 1) size = size shl 1
    return size
}

/**
 * Applies one measured HRTF ear filter to a sample with a simple time-domain FIR.
 *
 * @param sample The input sample
 * @param taps The FIR filter taps (left or right ear)
 * @param writeIndex Current write position in the circular buffer
 * @param ringBuffer Circular buffer of previous samples (power-of-two length)
 * @return The filtered output sample, clamped to [-1, 1]
 */
fun applyMeasuredHrtf(
    sample: Float,
    taps: FloatArray,
    writeIndex: Int,
    ringBuffer: FloatArray,
): Float {
    if (ringBuffer.isEmpty()) return 0f
    // The ring buffer length must be a power of two; it defines the wrap mask.
    // (The tap count does not need to be, e.g. 34-tap measured filters.)
    val mask = ringBuffer.size - 1
    val tapCount = taps.size.coerceIn(1, ringBuffer.size)

    // Store the sample in the ring buffer
    ringBuffer[writeIndex and mask] = sample

    // Compute FIR output (simple sum of tap * sample)
    var output = 0f
    for (i in 0 until tapCount) {
        val idx = (writeIndex - i) and mask
        output += taps[i] * ringBuffer[idx]
    }

    return output.coerceIn(-1f, 1f)
}

/**
 * One speaker's measured-HRTF FIR pair with its own history.
 *
 * The ear filters can be replaced without dropping the input history ([setTaps]): the
 * SOFA path looks up a new HRIR pair per direction while the ring buffers keep running.
 *
 * The packaged native convolver (`libecho_binaural.so`) is used when it is available;
 * otherwise the pure-Kotlin FIR above runs with the same ring-buffer layout. Buffers are
 * fixed at construction (the native block scratch grows once to the host block size), so
 * [processBlock] is allocation-free in steady state.
 */
class MeasuredHrtfFilter(
    /** Maximum tap count this filter can hold; ring buffers are sized for it. */
    val tapCapacity: Int,
) : AutoCloseable {
    private var leftTaps = FloatArray(0)
    private var rightTaps = FloatArray(0)
    private val leftRing = FloatArray(measuredRingSize(tapCapacity))
    private val rightRing = FloatArray(measuredRingSize(tapCapacity))
    private var writeIndex = 0

    private var native: NativeBinaural.Handle? = null
    private var nativeOutL = FloatArray(0)
    private var nativeOutR = FloatArray(0)
    private var nativeFailed = false

    /** True while the native convolver is the one processing this pair. */
    val usesNative: Boolean get() = native != null && !nativeFailed

    /**
     * Installs a new ear-filter pair. Taps longer than [tapCapacity] are truncated; the
     * ring history is kept (it is the same input signal, only the filter changed).
     */
    fun setTaps(left: FloatArray, right: FloatArray) {
        // The ears may have different tap counts (e.g. 34 left, 30 right).
        val nL = minOf(left.size, tapCapacity)
        val nR = minOf(right.size, tapCapacity)
        if (nL <= 0 || nR <= 0) return
        if (leftTaps.size != nL) leftTaps = FloatArray(nL)
        if (rightTaps.size != nR) rightTaps = FloatArray(nR)
        System.arraycopy(left, 0, leftTaps, 0, nL)
        System.arraycopy(right, 0, rightTaps, 0, nR)

        val handle = native
        if (handle != null) {
            if (handle.setTaps(leftTaps, rightTaps)) return
            // The native handle could not follow: rebuild it once with the new taps.
            handle.close()
            native = null
        }
        native = NativeBinaural.create(leftTaps, rightTaps)
    }

    /**
     * Filters [frames] samples of one speaker feed into the two ear outputs.
     * Both ears receive the same input; the installed tap pairs define the ears.
     */
    fun processBlock(input: FloatArray, frames: Int, outL: FloatArray, outR: FloatArray) {
        if (frames <= 0 || leftTaps.isEmpty()) return
        val handle = native
        if (handle != null && !nativeFailed) {
            if (nativeOutL.size < frames) {
                nativeOutL = FloatArray(frames)
                nativeOutR = FloatArray(frames)
            }
            // The ear filters share the input: pass the same array for both channels.
            if (handle.process(input, input, nativeOutL, nativeOutR, frames)) {
                for (i in 0 until frames) {
                    outL[i] = nativeOutL[i].coerceIn(-1f, 1f)
                    outR[i] = nativeOutR[i].coerceIn(-1f, 1f)
                }
                writeIndex += frames
                return
            }
            // A broken native library must not stop the audio: fall back to Kotlin for good.
            nativeFailed = true
        }
        for (i in 0 until frames) {
            val x = input[i]
            outL[i] = applyMeasuredHrtf(x, leftTaps, writeIndex, leftRing)
            outR[i] = applyMeasuredHrtf(x, rightTaps, writeIndex, rightRing)
            writeIndex++
        }
    }

    /** Clears the FIR history after a flush; the taps stay installed. */
    fun reset() {
        leftRing.fill(0f)
        rightRing.fill(0f)
        writeIndex = 0
        native?.close()
        native = if (leftTaps.isNotEmpty()) NativeBinaural.create(leftTaps, rightTaps) else null
    }

    override fun close() {
        native?.close()
        native = null
    }
}
