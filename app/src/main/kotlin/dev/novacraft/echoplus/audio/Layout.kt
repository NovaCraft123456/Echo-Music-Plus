package dev.novacraft.echoplus.audio

import kotlin.math.abs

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
        "5.1.4 (11 channels + LFE)",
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
        "7.1.4 (13 channels + LFE)",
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

/**
 * Maps an interleaved input frame to the virtual speakers.
 *
 * Channel order follows the Android/WAV convention that media3 produces:
 * mono = [M]; stereo = [L, R]; 5.1 = [FL, FR, FC, LFE, BL, BR];
 * 7.1 = [FL, FR, FC, LFE, BL, BR, SL, SR].
 *
 * Height information never exists in these formats. Heights are derived from the front and
 * surround beds and are clearly not discrete height channels.
 */
class SpeakerDecoder(private val layout: SpeakerLayout) {

    private val speakers = layout.speakers

    fun decode(
        inputL: Float,
        inputR: Float,
        inputCenter: Float,
        inputLfe: Float,
        inputSurroundL: Float,
        inputSurroundR: Float,
        hasCenter: Boolean,
        hasLfe: Boolean,
        hasSurround: Boolean,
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
        val lfe = if (hasLfe) inputLfe else mono * 0.35f * upmix

        for (i in speakers.indices) {
            val sp = speakers[i]
            out[i] =
                when {
                    sp.isLfe -> lfe * lfeGain
                    sp.isHeight -> {
                        val base =
                            when {
                                sp.azimuthDeg < -90f -> (inputL * 0.4f + surroundL * 0.6f)
                                sp.azimuthDeg > 90f -> (inputR * 0.4f + surroundR * 0.6f)
                                sp.azimuthDeg < 0f -> (inputL * 0.7f + center * 0.3f)
                                else -> (inputR * 0.7f + center * 0.3f)
                            }
                        base * heightGain
                    }
                    abs(sp.azimuthDeg) <= 5f -> center * centerGain
                    sp.azimuthDeg < 0f -> {
                        val w = if (sp.azimuthDeg > -60f) 0.85f else 0.55f
                        (inputL * w + (if (sp.azimuthDeg < -120f) surroundL * 0.7f else 0f) +
                            center * (1f - w) * 0.4f)
                    }
                    else -> {
                        val w = if (sp.azimuthDeg < 60f) 0.85f else 0.55f
                        (inputR * w + (if (sp.azimuthDeg > 120f) surroundR * 0.7f else 0f) +
                            center * (1f - w) * 0.4f)
                    }
                }
        }
    }

    val speakerCount: Int get() = speakers.size
    fun speaker(index: Int): VirtualSpeaker = speakers[index]
}
