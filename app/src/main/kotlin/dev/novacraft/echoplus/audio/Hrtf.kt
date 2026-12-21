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
    val elevationFilterLeft = Biquad()
    val elevationFilterRight = Biquad()

    fun update(profile: HrtfProfile, sampleRate: Int, yawDeg: Float, strength: Float) {
        val az = ((azimuthDeg - yawDeg + 540f) % 360f) - 180f
        val azRad = az * PI.toFloat() / 180f
        val elRad = elevationDeg * PI.toFloat() / 180f
        val lateral = abs(sin(azRad)) * cos(elRad)
        val pan = (lateral * 0.85f).coerceIn(0f, 1f)
        val distGain = distanceGain(distanceM)

        if (isLfe) {
            delayLeft = 0
            delayRight = 0
            gainLeft = 0.9f * distGain
            gainRight = 0.9f * distGain
            shadowLeft = 0f
            shadowRight = 0f
            elevationFilterLeft.setPeaking(1000f, 0f, 1f, sampleRate)
            elevationFilterRight.setPeaking(1000f, 0f, 1f, sampleRate)
            return
        }

        if (strength <= 0.001f) {
            // HRTF off or cue strength 0: plain amplitude panning only.
            delayLeft = 0
            delayRight = 0
            gainLeft = (1f - pan) * distGain
            gainRight = (0.15f + pan * 0.85f) * distGain
            shadowLeft = 0f
            shadowRight = 0f
            elevationFilterLeft.setPeaking(1000f, 0f, 1f, sampleRate)
            elevationFilterRight.setPeaking(1000f, 0f, 1f, sampleRate)
            return
        }

        val head = profile.headRadiusM
        val speed = 343f
        val itdSeconds = (head / speed) * (abs(azRad) * 0.5f + lateral)
        val itdSamples = (itdSeconds * sampleRate).toInt().coerceIn(0, 96)

        val isLeft = az < 0f
        delayLeft = if (isLeft) 0 else itdSamples
        delayRight = if (isLeft) itdSamples else 0

        val near = 1f + profile.nearEarBoostDb / 20f
        val far = 1f - (0.45f * strength * profile.shadowStrength)
        val effectivePan = (lateral * 0.8f * strength.coerceAtMost(1.2f)).coerceIn(0f, 1f)
        gainLeft = ((1f - effectivePan) * near + effectivePan * far) * distGain
        gainRight = (effectivePan * near + (1f - effectivePan) * far) * distGain

        val shadow = (profile.shadowStrength * strength * (0.25f + 0.75f * pan)).coerceIn(0f, 1f)
        shadowLeft = if (isLeft) shadow * 0.15f else shadow
        shadowRight = if (isLeft) shadow else shadow * 0.15f

        val elAbs = abs(elevationDeg) / 90f
        if (profile.pinnaDepthDb != 0f && elAbs > 0.02f) {
            val notch = profile.pinnaNotchBaseHz + profile.pinnaNotchSpanHz * elAbs
            val depth = profile.pinnaDepthDb * elAbs * strength
            elevationFilterLeft.setPeaking(notch, depth, 2.2f, sampleRate)
            elevationFilterRight.setPeaking(notch * 1.03f, depth, 2.2f, sampleRate)
        } else {
            elevationFilterLeft.setPeaking(1000f, 0f, 1f, sampleRate)
            elevationFilterRight.setPeaking(1000f, 0f, 1f, sampleRate)
        }
    }

    private fun distanceGain(distanceM: Float): Float {
        // Nearer speakers are a little louder; the range keeps the sum out of harsh clipping.
        return (1.15f / distanceM.coerceIn(0.6f, 12f)).coerceIn(0.22f, 1.05f)
    }
}
