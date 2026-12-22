package dev.novacraft.echoplus.audio

import kotlin.math.abs
import kotlin.math.exp

/**
 * A virtual loudspeaker. Angles follow the common convention:
 * azimuth 0 = front, positive = right, negative = left, +-180 = behind.
 * elevation 0 = ear height, positive = above.
 */
data class VirtualSpeaker(
    val name: String,
    val azimuthDeg: Float,
    val elevationDeg: Float,
    val isLfe: Boolean = false,
    val isHeight: Boolean = false,
)

enum class SpeakerLayout(val id: String, val label: String, val speakers: List<VirtualSpeaker>) {
    STEREO(
        "stereo",
        "Stereo (2.0, controlled upmix)",
        listOf(
            VirtualSpeaker("L", -30f, 0f),
            VirtualSpeaker("R", 30f, 0f),
        ),
    ),
    SURROUND_514(
        "5.1.4",
        "5.1.4 (10 speakers + LFE)",
        listOf(
            VirtualSpeaker("FL", -30f, 0f),
            VirtualSpeaker("FR", 30f, 0f),
            VirtualSpeaker("C", 0f, 0f),
            VirtualSpeaker("LFE", 0f, -20f, isLfe = true),
            VirtualSpeaker("SL", -110f, 0f),
            VirtualSpeaker("SR", 110f, 0f),
            VirtualSpeaker("TFL", -45f, 45f, isHeight = true),
            VirtualSpeaker("TFR", 45f, 45f, isHeight = true),
            VirtualSpeaker("TRL", -135f, 45f, isHeight = true),
            VirtualSpeaker("TRR", 135f, 45f, isHeight = true),
        ),
    ),
    SURROUND_714(
        "7.1.4",
        "7.1.4 (12 speakers + LFE)",
        listOf(
            VirtualSpeaker("FL", -30f, 0f),
            VirtualSpeaker("FR", 30f, 0f),
            VirtualSpeaker("C", 0f, 0f),
            VirtualSpeaker("LFE", 0f, -20f, isLfe = true),
            VirtualSpeaker("SL", -90f, 0f),
            VirtualSpeaker("SR", 90f, 0f),
            VirtualSpeaker("BL", -150f, 0f),
            VirtualSpeaker("BR", 150f, 0f),
            VirtualSpeaker("TFL", -45f, 45f, isHeight = true),
            VirtualSpeaker("TFR", 45f, 45f, isHeight = true),
            VirtualSpeaker("TRL", -135f, 45f, isHeight = true),
            VirtualSpeaker("TRR", 135f, 45f, isHeight = true),
        ),
    );

    companion object {
        fun from(id: String?): SpeakerLayout = entries.firstOrNull { it.id == id } ?: SURROUND_514
    }
}

/** Canonical role of an interleaved input channel. */
enum class InputChannel { MONO, FL, FR, FC, LFE, SL, SR, BL, BR, BC }

/**
 * Canonical interleaved channel orders used by the renderer and the passthrough fold-down.
 * The order follows Android/WAV channel masks:
 *
 * mono = [M]
 * stereo = [FL, FR]
 * 3.0 = [FL, FR, FC]
 * quad = [FL, FR, SL, SR]
 * 5.0 = [FL, FR, FC, SL, SR]
 * 5.1 = [FL, FR, FC, LFE, SL, SR]
 * 6.1 = [FL, FR, FC, LFE, BC, SL, SR]
 * 7.1 = [FL, FR, FC, LFE, BL, BR, SL, SR]
 */
object ChannelMaps {
    fun order(channels: Int): List<InputChannel>? =
        when (channels) {
            1 -> listOf(InputChannel.MONO)
            2 -> listOf(InputChannel.FL, InputChannel.FR)
            3 -> listOf(InputChannel.FL, InputChannel.FR, InputChannel.FC)
            4 -> listOf(InputChannel.FL, InputChannel.FR, InputChannel.SL, InputChannel.SR)
            5 -> listOf(InputChannel.FL, InputChannel.FR, InputChannel.FC, InputChannel.SL, InputChannel.SR)
            6 ->
                listOf(
                    InputChannel.FL,
                    InputChannel.FR,
                    InputChannel.FC,
                    InputChannel.LFE,
                    InputChannel.SL,
                    InputChannel.SR,
                )
            7 ->
                listOf(
                    InputChannel.FL,
                    InputChannel.FR,
                    InputChannel.FC,
                    InputChannel.LFE,
                    InputChannel.BC,
                    InputChannel.SL,
                    InputChannel.SR,
                )
            8 ->
                listOf(
                    InputChannel.FL,
                    InputChannel.FR,
                    InputChannel.FC,
                    InputChannel.LFE,
                    InputChannel.BL,
                    InputChannel.BR,
                    InputChannel.SL,
                    InputChannel.SR,
                )
            else -> null
        }
}

/**
 * Maps an interleaved input frame to the virtual speakers.
 *
 * Channel order is defined by [ChannelMaps]. Height information never exists in these formats:
 * heights are derived from the front, side and back beds (high-passed above 280 Hz) and are clearly
 * not discrete height channels.
 *
 * Discrete surround channels are routed to their matching virtual speakers: the side surround
 * feed reaches SL/SR (and only lightly BL/BR) while the back surround feed reaches BL/BR and only
 * lightly SL/SR. When no discrete surround is present (stereo/3.0/5.0-less formats), an upmixed
 * L-R surround pair is derived from `upmix`.
 */
class SpeakerDecoder(
    private val layout: SpeakerLayout,
    private val sampleRate: Int = 48000,
) {

    private val speakers = layout.speakers
    private val heightCoef =
        (1f - exp(-2.0 * Math.PI * 280.0 / sampleRate.coerceAtLeast(8000))).toFloat()
    private val hpIn = FloatArray(7)
    private val hpOut = FloatArray(7)
    private val hpLp1 = FloatArray(7)
    private val hpLp2 = FloatArray(7)
    private val hpLp3 = FloatArray(7)
    private val hpLp4 = FloatArray(7)

    fun reset() {
        hpLp1.fill(0f)
        hpLp2.fill(0f)
        hpLp3.fill(0f)
        hpLp4.fill(0f)
    }

    fun decode(
        inputL: Float,
        inputR: Float,
        inputCenter: Float,
        inputLfe: Float,
        inputSurroundL: Float,
        inputSurroundR: Float,
        inputBackL: Float,
        inputBackR: Float,
        hasCenter: Boolean,
        hasLfe: Boolean,
        hasSurround: Boolean,
        hasBack: Boolean,
        upmix: Float,
        centerGain: Float,
        lfeGain: Float,
        heightGain: Float,
        out: FloatArray,
    ) {
        val mono = (inputL + inputR) * 0.5f
        val side = (inputL - inputR) * 0.5f
        val center = if (hasCenter) inputCenter else mono * upmix
        val surroundL = if (hasSurround) inputSurroundL else (side * -upmix)
        val surroundR = if (hasSurround) inputSurroundR else (side * upmix)
        val backL = if (hasBack) inputBackL else 0f
        val backR = if (hasBack) inputBackR else 0f
        val lfe = if (hasLfe) inputLfe else mono * 0.35f * upmix

        // Derived heights get no sub-bass. They use a 4-pole high-passed (280 Hz), lightly
        // cross-fed copy of the bed. The steep slope keeps the bass mono-safe.
        hpIn[0] = inputL
        hpIn[1] = inputR
        hpIn[2] = center
        hpIn[3] = surroundL
        hpIn[4] = surroundR
        hpIn[5] = backL
        hpIn[6] = backR
        for (k in 0 until 7) {
            hpLp1[k] += (hpIn[k] - hpLp1[k]) * heightCoef
            val stage1 = hpIn[k] - hpLp1[k]
            hpLp2[k] += (stage1 - hpLp2[k]) * heightCoef
            val stage2 = stage1 - hpLp2[k]
            hpLp3[k] += (stage2 - hpLp3[k]) * heightCoef
            val stage3 = stage2 - hpLp3[k]
            hpLp4[k] += (stage3 - hpLp4[k]) * heightCoef
            hpOut[k] = stage3 - hpLp4[k]
        }
        val hpL = hpOut[0]
        val hpR = hpOut[1]
        val hpC = hpOut[2]
        val hpSL = hpOut[3]
        val hpSR = hpOut[4]
        val hpBL = hpOut[5]
        val hpBR = hpOut[6]

        for (i in speakers.indices) {
            val sp = speakers[i]
            val az = sp.azimuthDeg
            out[i] =
                when {
                    sp.isLfe -> lfe * lfeGain
                    sp.isHeight -> {
                        val base =
                            when {
                                az < -110f ->
                                    if (hasBack) {
                                        hpBL * 0.50f + hpSL * 0.28f + hpL * 0.14f + hpC * 0.08f + hpR * 0.04f
                                    } else {
                                        hpSL * 0.62f + hpL * 0.22f + hpC * 0.12f + hpR * 0.06f
                                    }
                                az > 110f ->
                                    if (hasBack) {
                                        hpBR * 0.50f + hpSR * 0.28f + hpR * 0.14f + hpC * 0.08f + hpL * 0.04f
                                    } else {
                                        hpSR * 0.62f + hpR * 0.22f + hpC * 0.12f + hpL * 0.06f
                                    }
                                az < 0f -> hpL * 0.65f + hpC * 0.20f + hpSL * 0.12f + hpR * 0.06f
                                else -> hpR * 0.65f + hpC * 0.20f + hpSR * 0.12f + hpL * 0.06f
                            }
                        base * heightGain
                    }
                    abs(az) <= 5f -> center * centerGain
                    az < 0f -> {
                        val w = if (az > -60f) 0.85f else 0.55f
                        val surround =
                            when {
                                az <= -120f ->
                                    if (hasBack) backL * 0.70f + surroundL * 0.25f else surroundL * 0.70f
                                az <= -60f -> surroundL * 0.70f + (if (hasBack) backL * 0.20f else 0f)
                                else -> 0f
                            }
                        inputL * w + surround + center * (1f - w) * 0.4f
                    }
                    else -> {
                        val w = if (az < 60f) 0.85f else 0.55f
                        val surround =
                            when {
                                az >= 120f ->
                                    if (hasBack) backR * 0.70f + surroundR * 0.25f else surroundR * 0.70f
                                az >= 60f -> surroundR * 0.70f + (if (hasBack) backR * 0.20f else 0f)
                                else -> 0f
                            }
                        inputR * w + surround + center * (1f - w) * 0.4f
                    }
                }
        }
    }

    val speakerCount: Int get() = speakers.size
    fun speaker(index: Int): VirtualSpeaker = speakers[index]

    init {
        creations++
    }

    companion object {
        /** Diagnostic counter: how many decoders were constructed (regression guard for D-1). */
        @Volatile var creations: Long = 0L
            private set
    }
}
