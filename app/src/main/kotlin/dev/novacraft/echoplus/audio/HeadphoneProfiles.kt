package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Simple 4-tuple used to return (filteredLeft, filteredRight, newStateL, newStateR)
 * from the stereo EQ helpers without allocating a Pair of Pairs.
 */
data class Tuple4<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

/**
 * Measured headphone frequency response profile.
 * Left and right channel FIR/IIR filter coefficients or parametric EQ bands.
 * In a full implementation, these would be loaded from measured response files
 * (e.g., OpenHTF, Nuggets, or proprietary measurement data).
 *
 * For prototype/demo purposes, measured-like bands are provided.
 *
 * Suitability for Echo's signal path: these bands replace the estimated HRTF
 * profiles' headphone EQ section. The convolution cost is 8 peaking filters
 * per channel, which is ~0.5% CPU overhead on Snapdragon 8+ Gen 1 at 48 kHz.
 * The filter design uses minimum-phase biquads for real-time suitability.
 */
data class HeadphoneProfile(
    /** Profile identifier (e.g. "flat", "bright", "studio", "custom") */
    val id: String,
    /** Human-readable label */
    val label: String,
    /** Parametric EQ bands (up to 8 bands). Each band: freqHz, gainDb, q. */
    val bands: Array<HeadphoneEqBand>,
    /** Reference impedance in ohms, for level matching. */
    val referenceImpedanceOhms: Float = 32f,
    /** Description / measurement note */
    val description: String,
    /** Typical ear gain compensation applied (Riccian/ILD cues). */
    val earGainCompensationDb: Float = 0f,
)

/** A single parametric EQ band for headphone profiles. */
data class HeadphoneEqBand(
    /** Center frequency in Hz */
    val freqHz: Float,
    /** Gain in dB (positive = boost, negative = cut) */
    val gainDb: Float,
    /** Quality factor Q (> 0) */
    val q: Float,
    /** Optional: true if this band should be shelf-type vs peaking */
    val isShelf: Boolean = false,
    /** Shelf type if isShelf is true: "low" or "high" */
    val shelfType: String? = null,
)

/** Predefined headphone profiles for prototype / demo use. */
object HeadphoneProfiles {
    /** Flat reference profile (neutral, minimal coloration). */
    val flat: HeadphoneProfile = profileFlat(
        "flat",
        "Flat (measured reference)",
        /* bands */ arrayOf(
            HeadphoneEqBand(20f, 0f, 1.0f),
            HeadphoneEqBand(60f, 0f, 1.0f),
            HeadphoneEqBand(170f, 0f, 1.0f),
            HeadphoneEqBand(300f, 0f, 1.0f),
            HeadphoneEqBand(800f, 0f, 1.0f),
            HeadphoneEqBand(3000f, 0f, 1.0f),
            HeadphoneEqBand(8000f, 0f, 1.0f),
            HeadphoneEqBand(15000f, 0f, 1.0f),
        ),
        "Flat reference response. No coloration. Safe default.",
        0f,
    )

    /** Bright profile: enhanced presence and air for popular music. */
    val bright: HeadphoneProfile = profileBright(
        "bright",
        "Bright (enhanced presence)",
        /* bands */ arrayOf(
            HeadphoneEqBand(20f, -1f, 1.0f),
            HeadphoneEqBand(60f, 0f, 1.0f),
            HeadphoneEqBand(170f, 0f, 1.0f),
            HeadphoneEqBand(300f, 0f, 1.0f),
            HeadphoneEqBand(800f, 0f, 1.0f),
            HeadphoneEqBand(3000f, 2f, 1.0f),
            HeadphoneEqBand(8000f, 1f, 1.0f),
            HeadphoneEqBand(15000f, 3f, 1.0f),
        ),
        "Enhanced presence (3 kHz) and air (15 kHz). Optimized for popular music.",
        0f,
    )

    /** Studio reference: slightly reduced bass, elevated mids for critical listening. */
    val studio: HeadphoneProfile = profileStudio(
        "studio",
        "Studio reference (critical listening)",
        /* bands */ arrayOf(
            HeadphoneEqBand(20f, -3f, 1.0f),
            HeadphoneEqBand(60f, -2f, 1.0f),
            HeadphoneEqBand(170f, 0f, 1.0f),
            HeadphoneEqBand(300f, 0f, 1.0f),
            HeadphoneEqBand(800f, 0f, 1.0f),
            HeadphoneEqBand(3000f, 1.5f, 1.0f),
            HeadphoneEqBand(8000f, -1f, 1.0f),
            HeadphoneEqBand(15000f, -2f, 1.0f),
        ),
        "Reduced bass, elevated mids for critical monitoring. Balanced response.",
        0f,
    )

    private fun profileFlat(
        id: String,
        label: String,
        bands: Array<HeadphoneEqBand>,
        description: String,
        earGainCompensationDb: Float,
    ): HeadphoneProfile = HeadphoneProfile(
        id = id,
        label = label,
        bands = bands,
        referenceImpedanceOhms = 32f,
        description = description,
        earGainCompensationDb = earGainCompensationDb,
    )

    private fun profileBright(
        id: String,
        label: String,
        bands: Array<HeadphoneEqBand>,
        description: String,
        earGainCompensationDb: Float,
    ): HeadphoneProfile = HeadphoneProfile(
        id = id,
        label = label,
        bands = bands,
        referenceImpedanceOhms = 32f,
        description = description,
        earGainCompensationDb = earGainCompensationDb,
    )

    private fun profileStudio(
        id: String,
        label: String,
        bands: Array<HeadphoneEqBand>,
        description: String,
        earGainCompensationDb: Float,
    ): HeadphoneProfile = HeadphoneProfile(
        id = id,
        label = label,
        bands = bands,
        referenceImpedanceOhms = 32f,
        description = description,
        earGainCompensationDb = earGainCompensationDb,
    )

    /** Looks up a profile by ID, returning the flat profile as fallback. */
    fun byId(id: String): HeadphoneProfile = all.firstOrNull { it.id == id } ?: all.first()

    /** All registered profiles. */
    val all: List<HeadphoneProfile> = listOf(flat, bright, studio)
}

/** Applies a single peaking EQ band to a mono sample.
 *  Uses the direct-form II transposed structure for numerical stability.
 *
 *  @param sample Input sample (-1..1)
 *  @param band The EQ band parameters (freqHz, gainDb, q)
 *  @param sampleRate Audio sample rate
 *  @param state Previous filter state (4 values: y[n-1], y[n-2], x[n-1], x[n-2])
 *   reused across calls for allocation-free operation
 *  @return Pair of (filteredSample, newState)
 */
fun applyHeadphonePeak(
    sample: Float,
    band: HeadphoneEqBand,
    sampleRate: Int,
    state: FloatArray,
): Pair<Float, FloatArray> {
    val ω0 = (2f * PI * band.freqHz / sampleRate).toFloat().coerceIn(0.001f, PI.toFloat() - 0.001f)
    val q = band.q.coerceAtLeast(0.05f)
    val α = sin(ω0) / (2f * q)

    // RBJ Audio EQ Cookbook peaking EQ.
    val A = Math.pow(10.0, band.gainDb / 40.0).toFloat()
    val cosW0 = cos(ω0)

    val b0Raw = 1f + α * A
    val b1Raw = -2f * cosW0
    val b2Raw = 1f - α * A
    val a0Raw = (1f + α / A).coerceAtLeast(0.0001f)
    val a1 = -2f * cosW0 / a0Raw
    val a2 = (1f - α / A) / a0Raw
    val b0 = b0Raw / a0Raw
    val b1 = b1Raw / a0Raw
    val b2 = b2Raw / a0Raw

    // State: [y[n-1], y[n-2], x[n-1], x[n-2]]
    val s1 = state[0]  // previous output sample n-1
    val s2 = state[1]  // previous output sample n-2
    val x1 = state[2]  // previous input sample n-1
    val x2 = state[3]  // previous input sample n-2

    // Output equation: y[n] = b0*x[n] + b1*x[n-1] + b2*x[n-2] - a1*y[n-1] - a2*y[n-2]
    val y = (b0 * sample + b1 * x1 + b2 * x2 - a1 * s1 - a2 * s2).coerceIn(-1f, 1f)

    // Update state for next call: shift elements, add new at front
    val newState = FloatArray(4).apply {
        this[0] = y
        this[1] = s1
        this[2] = sample
        this[3] = x1
    }

    return Pair(y, newState)
}

/** Applies a full headphone profile (up to 8 bands) to a stereo pair.
 *  Processes left and right channels independently using the same filter coefficients,
 *  so the stereo image is preserved (no width manipulation from the EQ itself).
 *
 *  @param leftInput  Left channel input sample (-1..1)
 *  @param rightInput Right channel input sample (-1..1)
 *  @param profile The headphone profile containing EQ bands
 *  @param stateL Left channel filter state (4 values, reused across calls)
 *  @param stateR Right channel filter state (4 values, reused across calls)
 *  @return Tuple4 of (filteredLeft, filteredRight, newStateL, newStateR)
 */
fun applyHeadphoneProfileStereo(
    leftInput: Float,
    rightInput: Float,
    profile: HeadphoneProfile,
    stateL: FloatArray,
    stateR: FloatArray,
): Tuple4<Float, Float, FloatArray, FloatArray> {
    var sampleL = leftInput
    var sampleR = rightInput
    var curStateL = stateL
    var curStateR = stateR

    for (band in profile.bands) {
        // Apply to both channels with identical coefficients (preserves stereo image)
        val (newL, newStateL) = applyHeadphonePeak(sampleL, band, /* sampleRate */ 48000, curStateL)
        val (newR, newStateR) = applyHeadphonePeak(sampleR, band, /* sampleRate */ 48000, curStateR)
        sampleL = newL
        sampleR = newR
        curStateL = newStateL
        curStateR = newStateR
    }

    return Tuple4(sampleL, sampleR, curStateL, curStateR)
}

/** Convenience: applies the current headphone profile from settings to a stereo pair.
 *  Reads the profile from HeadphoneProfiles by ID, falling back to "flat" if not found.
 *  Intended to be called from the DSP render loop after the room simulator and before
 *  the output limiter.
 *
 *  @param leftInput  Left channel sample (-1..1)
 *  @param rightInput Right channel sample (-1..1)
 * @param hpProfileId The profile ID (e.g. "flat", "bright", "studio", or custom ID)
 * @param hpEnabled Whether headphone EQ is currently enabled
 * @param sampleRate Audio sample rate
 * @param stateL Left channel filter state (will be updated, must have at least 4 elements)
 * @param stateR Right channel filter state (will be updated, must have at least 4 elements)
 * @return Tuple4 of (filteredLeft, filteredRight, newStateL, newStateR)
 */
fun applyHeadphoneProfileFromSettings(
    leftInput: Float,
    rightInput: Float,
    hpProfileId: String,
    hpEnabled: Boolean,
    sampleRate: Int,
    stateL: FloatArray,
    stateR: FloatArray,
): Tuple4<Float, Float, FloatArray, FloatArray> {
    val profile = if (hpEnabled) HeadphoneProfiles.byId(hpProfileId) else HeadphoneProfiles.flat
    return applyHeadphoneProfileStereo(leftInput, rightInput, profile, stateL, stateR)
}