package dev.novacraft.echoplus.audio

/** Immutable snapshot of every DSP parameter the renderer needs. */
data class SpatialParams(
    val enabled: Boolean = false,
    val bypass: Boolean = false,
    val layout: SpeakerLayout = SpeakerLayout.SURROUND_514,
    val hrtfId: String = "neutral",
    /** Measured-HRTF prototype id; "off" (or unknown) keeps the estimated model. */
    val measuredHrtfId: String = "off",
    val hrtfEnabled: Boolean = true,
    val hrtfStrength: Float = 1f,
    val distanceM: Float = 2.4f,
    val upmix: Float = 0.6f,
    val centerGain: Float = 0.7f,
    val lfeGain: Float = 0.6f,
    val heightGain: Float = 0.45f,
    val bassRedirect: Boolean = false,
    val roomEnabled: Boolean = false,
    val roomSize: Float = 0.5f,
    val roomAbsorption: Float = 0.4f,
    val roomWet: Float = 0.18f,
    val diffusion: Float = 0.5f,
    val earlyLevel: Float = 1f,
    val hpProfileId: String = "none",
    val hpStrength: Float = 0.5f,
    val hpEnabled: Boolean = false,
    val limiterEnabled: Boolean = true,
    val limiterCeilingDb: Float = -1f,
    val outputTrimDb: Float = 0f,
    val tracking: String = "off",
    val trackingMode: String = "world", // world | head
    val processingMode: String = "room", // native | enhanced | room
)
