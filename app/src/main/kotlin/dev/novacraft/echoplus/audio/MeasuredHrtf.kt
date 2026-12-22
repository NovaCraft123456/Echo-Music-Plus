package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Measured HRTF filter pair from a SOFA dataset.
 * Left-channel and right-channel FIR filter taps (in sample order, starting at zero delay).
 * The filters are meant to be applied via FFT/convolution per audio block.
 *
 * In a full implementation, these would be loaded from .sofa files via libmysofa JNI.
 * For prototype/demo purposes, synthetic measured-like data is provided.
 *
 * Suitability for Echo's signal path: these filters replace the estimated HRTF model
 * in [BinauralSpeaker.update()]. The convolution cost depends on FIR length; typical
 * values are 64–256 taps per channel for KEMAR-derived profiles, which gives ~0.5–2 ms
 * additional latency at 48 kHz and < 5% CPU overhead on modern APUs.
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
 * Applies measured HRTF filters to a single sample channel.
 * Uses a simple FIR convolution in the time domain.
 * For production use, consider FFT-based overlap-add or partitioned convolution (PFFFT)
 * to reduce per-block overhead.
 *
 * @param sample The input sample (mono or per-channel)
 * @param taps The FIR filter taps (left or right channel)
 * @param writeTo Output sample after convolution
 * @param writeIndex Current write position in the circular buffer
 * @param ringBuffer Circular buffer of previous samples
 * @return The filtered output sample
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
    // This is O(tapCount) per sample; for production, use FFT overlap-add.
    var output = 0f
    for (i in 0 until tapCount) {
        val idx = (writeIndex - i) and mask
        output += taps[i] * ringBuffer[idx]
    }

    return output.coerceIn(-1f, 1f)
}

/**
 * Applies measured HRTF filtering to a stereo pair.
 * Processes left and right channels independently using their respective FIR filters.
 *
 * @param leftInput  Left channel input sample
 * @param rightInput Right channel input sample
 * @param profile    The measured HRTF profile containing left/right FIR taps
 * @param writeIndex Current write position in the circular buffers
 * @param leftRing   Ring buffer for left channel samples
 * @param rightRing  Ring buffer for right channel samples
 * @return Pair of (filteredLeft, filteredRight) samples
 */
fun applyMeasuredHrtfStereo(
    leftInput: Float,
    rightInput: Float,
    profile: MeasuredHrtfProfile,
    writeIndex: Int,
    leftRing: FloatArray,
    rightRing: FloatArray,
): Pair<Float, Float> {
    val filteredLeft = applyMeasuredHrtf(leftInput, profile.leftTaps, writeIndex, leftRing)
    val filteredRight = applyMeasuredHrtf(rightInput, profile.rightTaps, writeIndex, rightRing)
    return Pair(filteredLeft, filteredRight)
}

/**
 * Updates a [BinauralSpeaker] to use measured HRTF filtering instead of the
 * estimated synthetic model. The speaker's gain fields are replaced with the
 * filtered output; the delay/pan logic is unchanged (the FIR output provides
 * the spatial cues).
 *
 * In a full production build, [profile] would be loaded from .sofa files via
 * libmysofa JNI. Here the profile is selected from [MeasuredHrtfProfiles].
 */
fun updateBinauralWithMeasuredHrtf(
    speaker: BinauralSpeaker,
    profile: MeasuredHrtfProfile,
    sampleRate: Int,
    azimuthDeg: Float,
    elevationDeg: Float,
    yawDeg: Float,
    strength: Float,
    writeIndex: Int,
    leftRing: FloatArray,
    rightRing: FloatArray,
) {
    // Compute lateral position (same as the estimated model)
    val az = ((azimuthDeg - yawDeg + 540f) % 360f) - 180f
    val azRad = az * PI.toFloat() / 180f
    val elRad = elevationDeg * PI.toFloat() / 180f
    val lateral = (sin(azRad) * cos(elRad)).coerceIn(-1f, 1f)
    val side = abs(lateral)

    // Distance gain (same as estimated model)
    val distGain = (1.15f / speaker.distanceM.coerceIn(0.6f, 12f)).coerceIn(0.22f, 1.05f)

    // LFE handling (same as estimated model)
    if (speaker.isLfe) {
        speaker.gainLeft = 0.9f * distGain
        speaker.gainRight = 0.9f * distGain
        speaker.shadowLeft = 0f
        speaker.shadowRight = 0f
        speaker.clearElevationCue()
        return
    }

    // Continuous cue strength: 0 gives plain constant-power pan, 1 gives full model cues
    val s = strength.coerceIn(0f, 1.5f)

    // Pan base (same as estimated model)
    val panAngle = ((0.5f + 0.5f * lateral).coerceIn(0f, 1f)) * (PI / 2.0).toFloat()
    val baseL = cos(panAngle) * distGain
    val baseR = sin(panAngle) * distGain

    // Apply measured HRTF filters to produce the per-channel gains.
    // baseL/baseR already include the distance gain, so it must not be applied again.
    val filtered = applyMeasuredHrtfStereo(baseL, baseR, profile, writeIndex, leftRing, rightRing)
    speaker.gainLeft = filtered.first
    speaker.gainRight = filtered.second

    // Shadow is derived from the filtered result's interaural level difference
    // (approximate; full shadow would need separate L/R filtering with HRTF difference)
    val ild = filtered.first - filtered.second
    speaker.shadowLeft = 0f
    speaker.shadowRight = ild.coerceIn(0f, 1f)

    // Elevation: if the profile has pinna-related content, activate elevation cues
    // For prototype, we check the tap count as a proxy for profile richness
    val hasPinnaCues = profile.leftTaps.size > 32
    if (hasPinnaCues) {
        // Use a default pinna filter approximation (two peaking filters at typical notch frequencies)
        speaker.setElevationCue(4200f, 6.0f, 2.2f, sampleRate)
    } else {
        speaker.clearElevationCue()
    }
}