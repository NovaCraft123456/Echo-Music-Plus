package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A synthesized HRTF model, not a measured HRTF set.
 *
 * Every profile is generated from a spherical-head model (Woodworth ITD, one-pole head shadow)
 * plus a pinna notch for elevation. That gives believable left/right, front/back and elevation
 * cues, but it is not a measurement of any person or of any SOFA dataset.
 */
data class HrtfProfile(
    val id: String,
    val label: String,
    val headRadiusM: Float,
    val shadowStrength: Float,
    val pinnaNotchBaseHz: Float,
    val pinnaNotchSpanHz: Float,
    val pinnaDepthDb: Float,
    val nearEarBoostDb: Float,
    val description: String,
)

object HrtfProfiles {
    val all: List<HrtfProfile> =
        listOf(
            HrtfProfile(
                "neutral",
                "Neutral (estimated)",
                0.0875f,
                0.55f,
                4200f,
                5200f,
                -5.0f,
                1.5f,
                "Average adult head, mild pinna notch. Safe default.",
            ),
            HrtfProfile(
                "small_head",
                "Small head (estimated)",
                0.0775f,
                0.45f,
                5000f,
                5500f,
                -4.0f,
                1.0f,
                "Smaller head radius. Narrower ITD, brighter pinna notch.",
            ),
            HrtfProfile(
                "large_head",
                "Large head (estimated)",
                0.0975f,
                0.65f,
                3800f,
                4800f,
                -6.0f,
                2.0f,
                "Larger head radius. Wider ITD and stronger shadow.",
            ),
            HrtfProfile(
                "flat_itd",
                "ITD only (estimated)",
                0.0875f,
                0.0f,
                4200f,
                0f,
                0f,
                0.0f,
                "Time cues only. Useful for A/B tests of the shadow and pinna stages.",
            ),
            HrtfProfile(
                "strong_cues",
                "Strong cues (estimated)",
                0.0875f,
                0.75f,
                3600f,
                6000f,
                -7.5f,
                2.5f,
                "Exaggerated shadow and notch. Helps hearing front/back on some tracks.",
            ),
        )

    fun byId(id: String?): HrtfProfile = all.firstOrNull { it.id == id } ?: all.first()
}

/**
 * Per-speaker binaural parameters, recomputed when the layout, profile, distance, HRTF strength
 * or yaw changes. A strength of 0 gives a plain speaker pan (no delay, no shadow, no pinna cue).
 */
class BinauralSpeaker(
    val azimuthDeg: Float,
    val elevationDeg: Float,
    val isLfe: Boolean,
    val distanceM: Float,
) {
    var delayLeft = 0
    var delayRight = 0
    var gainLeft = 0f
    var gainRight = 0f
    var shadowLeft = 0f
    var shadowRight = 0f

    /**
     * Measured HRTF prototype for this speaker; null keeps the estimated model. Setting it
     * installs the FIR pair (native convolver when packaged, Kotlin FIR otherwise).
     */
    var measuredHrtfProfile: MeasuredHrtfProfile? = null
        set(value) {
            if (field === value) return
            field = value
            if (value != null) installMeasuredTaps(value.leftTaps, value.rightTaps)
        }

    /** FIR state of the measured model, null when the estimated model is active. */
    var measuredFilter: MeasuredHrtfFilter? = null
        private set

    private var sofaTapsL = FloatArray(0)
    private var sofaTapsR = FloatArray(0)
    private var sofaAppliedHandle: SofaHrtf.Handle? = null
    private var sofaAzimuth = Float.NaN
    private var sofaElevation = Float.NaN

    /**
     * Feeds this speaker's direction to a measured SOFA dataset and installs the
     * interpolated HRIR pair. Direction changes update taps without dropping history;
     * sub-2-degree changes are skipped because interpolation is not free.
     */
    fun setMeasuredSofa(handle: SofaHrtf.Handle, azimuthDeg: Float, elevationDeg: Float) {
        if (measuredHrtfProfile != null) measuredHrtfProfile = null
        val taps = handle.tapCount
        if (taps <= 0) return
        if (measuredFilter != null &&
            sofaAppliedHandle === handle &&
            abs(azimuthDeg - sofaAzimuth) < 2f &&
            abs(elevationDeg - sofaElevation) < 2f
        ) {
            return
        }
        if (sofaTapsL.size < taps) {
            sofaTapsL = FloatArray(taps)
            sofaTapsR = FloatArray(taps)
        }
        if (handle.filter(azimuthDeg, elevationDeg, sofaTapsL, sofaTapsR)) {
            sofaAppliedHandle = handle
            sofaAzimuth = azimuthDeg
            sofaElevation = elevationDeg
            installMeasuredTaps(sofaTapsL, sofaTapsR)
        }
    }

    private fun installMeasuredTaps(left: FloatArray, right: FloatArray) {
        // Capacity covers the longer ear; setTaps keeps each ear's own length.
        val needed = maxOf(left.size, right.size)
        if (needed <= 0) return
        var filter = measuredFilter
        if (filter == null || filter.tapCapacity < needed) {
            filter?.close()
            filter = MeasuredHrtfFilter(needed)
            measuredFilter = filter
        }
        filter.setTaps(left, right)
    }

    /** True only while a non-flat pinna filter is active; the render loop then skips the biquad. */
    var elevationActive = false
        private set
    val elevationFilterLeft = Biquad()
    val elevationFilterRight = Biquad()

    /**
     * Positional cues from the estimated model. A selected measured profile does not change
     * this: its ear filters run over the speaker feeds in the render loop, while azimuth,
     * delay, shadow and elevation still come from here.
     */
    fun update(profile: HrtfProfile, sampleRate: Int, yawDeg: Float, strength: Float) {
        val az = ((azimuthDeg - yawDeg + 540f) % 360f) - 180f
        val azRad = az * PI.toFloat() / 180f
        val elRad = elevationDeg * PI.toFloat() / 180f
        // Signed lateral position: -1 = hard left, 0 = straight ahead, +1 = hard right.
        val lateral = (sin(azRad) * cos(elRad)).coerceIn(-1f, 1f)
        val side = abs(lateral)
        val distGain = distanceGain()

        if (isLfe) {
            delayLeft = 0
            delayRight = 0
            gainLeft = 0.9f * distGain
            gainRight = 0.9f * distGain
            shadowLeft = 0f
            shadowRight = 0f
            setElevationInactive()
            return
        }

        // Continuous cue strength: 0 gives a plain constant-power pan, 1 gives the full head
        // model cues, up to 1.5 gives stronger cues. Every term scales with strength, so
        // changing it never jumps.
        val s = strength.coerceIn(0f, 1.5f)
        val panAngle = ((0.5f + 0.5f * lateral).coerceIn(0f, 1f)) * (PI / 2.0).toFloat()
        val baseL = cos(panAngle) * distGain
        val baseR = sin(panAngle) * distGain

        val shadow = (profile.shadowStrength * s * side).coerceIn(0f, 1f)
        val farGain = 1f - 0.45f * shadow
        val nearGain = 1f + (profile.nearEarBoostDb / 20f) * s * side
        if (lateral >= 0f) {
            gainLeft = baseL * farGain
            gainRight = baseR * nearGain
            shadowLeft = 0f
            shadowRight = shadow
        } else {
            gainLeft = baseL * nearGain
            gainRight = baseR * farGain
            shadowLeft = shadow
            shadowRight = 0f
        }

        // Woodworth inter-ear delay, scaled by strength so it fades in without a jump.
        val itdSeconds = (profile.headRadiusM / 343f) * (abs(azRad) + side)
        val itdSamples = (itdSeconds * sampleRate * s + 0.5f).toInt().coerceIn(0, 96)
        val isLeft = lateral < 0f
        delayLeft = if (isLeft) 0 else itdSamples
        delayRight = if (isLeft) itdSamples else 0

        val elAbs = abs(elevationDeg) / 90f
        if (profile.pinnaDepthDb != 0f && elAbs > 0.02f && s > 0.001f) {
            val notch = profile.pinnaNotchBaseHz + profile.pinnaNotchSpanHz * elAbs
            val depth = profile.pinnaDepthDb * elAbs * s
            if (!elevationActive) {
                elevationFilterLeft.reset()
                elevationFilterRight.reset()
            }
            elevationActive = true
            elevationFilterLeft.setPeaking(notch, depth, 2.2f, sampleRate)
            elevationFilterRight.setPeaking(notch * 1.03f, depth, 2.2f, sampleRate)
        } else {
            setElevationInactive()
        }
    }

    private fun setElevationInactive() {
        if (elevationActive) {
            elevationActive = false
            elevationFilterLeft.reset()
            elevationFilterRight.reset()
        }
    }

    /** Clears the FIR history after a flush; the installed taps stay in place. */
    fun resetMeasured() {
        measuredFilter?.reset()
    }

    /** Releases the FIR state (and any native handle) when this speaker is discarded. */
    fun releaseMeasured() {
        measuredFilter?.close()
        measuredFilter = null
    }

    /** Enables the pinna elevation filter with the given notch settings (measured-HRTF path). */
    fun setElevationCue(notchHz: Float, depthDb: Float, q: Float, sampleRate: Int) {
        if (!elevationActive) {
            elevationFilterLeft.reset()
            elevationFilterRight.reset()
        }
        elevationActive = true
        elevationFilterLeft.setPeaking(notchHz, depthDb, q, sampleRate)
        elevationFilterRight.setPeaking(notchHz * 1.03f, depthDb, q, sampleRate)
    }

    /** Disables the pinna elevation filter. */
    fun clearElevationCue() = setElevationInactive()

    /** Distance attenuation for the virtual speaker. */
    private fun distanceGain(): Float {
        // Nearer speakers are a little louder; the range keeps the sum out of harsh clipping.
        return (1.15f / distanceM.coerceIn(0.6f, 12f)).coerceIn(0.22f, 1.05f)
    }
}
