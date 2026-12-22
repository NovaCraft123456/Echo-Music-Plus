package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** Short samples that the Sound tab plays through the same renderer Echo uses. */
enum class TestSample(val id: String, val label: String, val hint: String, val seconds: Int) {
    MUSIC("music", "Music loop", "Pad, pluck, bass and drums. 8 s loop.", 8),
    SWEEP("sweep", "L-R sweep", "A tone sweeps across your head. 6 s loop.", 6),
    PULSE("pulse", "Bass pulse", "Deep 55 Hz hits with a click.", 6),
    NOISE("noise", "Pink noise", "Soft noise that circles the room.", 6);

    val durationMs: Int get() = seconds * 1000

    companion object {
        fun from(id: String?): TestSample = entries.firstOrNull { it.id == id } ?: MUSIC
    }
}

/**
 * Synthesizes the preview samples as 48 kHz stereo PCM16. No audio files are bundled: every
 * sample is generated in code, so the APK stays small and the loop is seamless.
 */
object TestSignals {
    const val SAMPLE_RATE = 48000

    private val cache = HashMap<TestSample, ShortArray>()

    /** Renders once per sample and keeps it, so a replay starts at once. */
    fun render(sample: TestSample): ShortArray =
        synchronized(cache) {
            cache.getOrPut(sample) {
                when (sample) {
                    TestSample.MUSIC -> music()
                    TestSample.SWEEP -> sweep()
                    TestSample.PULSE -> pulse()
                    TestSample.NOISE -> noise()
                }
            }
        }

    private fun music(): ShortArray {
        val seconds = 8
        val frames = SAMPLE_RATE * seconds
        val out = ShortArray(frames * 2)
        val random = Random(20261221)
        // Four bars of 2 s: Am, F, C, G (root, third, fifth)
        val chords =
            arrayOf(
                floatArrayOf(110.00f, 130.81f, 164.81f),
                floatArrayOf(87.31f, 110.00f, 130.81f),
                floatArrayOf(130.81f, 164.81f, 196.00f),
                floatArrayOf(98.00f, 123.47f, 146.83f),
            )
        val roots = floatArrayOf(55.00f, 43.65f, 65.41f, 49.00f)
        val twoPi = (2.0 * PI).toFloat()

        for (i in 0 until frames) {
            val t = i.toFloat() / SAMPLE_RATE
            val bar = ((t / 2f).toInt()) % 4
            val tInBar = t % 2f
            val chord = chords[bar]
            val root = roots[bar]

            // Soft pad with a slow fade in and out per bar so bars cross over cleanly.
            val padEnv = smoothEdge(tInBar, 2f, 0.18f)
            var padL = 0f
            var padR = 0f
            for (n in chord.indices) {
                val f = chord[n]
                val detune = 1f + 0.003f * (n - 1)
                padL += (sin(twoPi * f * t) + 0.4f * sin(twoPi * f * 2f * t) + 0.22f * sin(twoPi * f * 3f * t))
                padR += (sin(twoPi * f * detune * t) + 0.4f * sin(twoPi * f * 2.01f * t) + 0.22f * sin(twoPi * f * 2.98f * t))
            }
            padL *= 0.085f * padEnv
            padR *= 0.085f * padEnv

            // Plucked arpeggio on eighth notes (0.25 s), panned left and right.
            val step = (t / 0.25f).toInt()
            val stepPhase = (t / 0.25f) - step
            val noteIndex = (step % 6)
            val octave = if (noteIndex >= 3) 2f else 1f
            val noteF = chord[noteIndex % 3] * octave
            val pluckEnv = exp(-stepPhase * 6.5f) * minOf(1f, stepPhase * 40f)
            val pluck = (sin(twoPi * noteF * stepPhase * 0.25f * 0f + twoPi * noteF * t) + 0.45f * sin(twoPi * noteF * 2f * t)) * 0.16f * pluckEnv
            val pluckPan = if (step % 2 == 0) 0.32f else 0.68f

            // Bass on every beat.
            val beatPhase = (t / 0.5f) % 1f
            val bassEnv = exp(-beatPhase * 2.6f) * minOf(1f, beatPhase * 60f)
            val bass = sin(twoPi * root * t) * 0.30f * bassEnv

            // Kick on beats 1 and 3 (a sine with a fast pitch drop).
            var kick = 0f
            val kickStart = if (tInBar < 1f) tInBar else if (tInBar < 2f) tInBar - 1f else -1f
            if (kickStart in 0f..0.5f) {
                val kt = kickStart
                kick = sin(twoPi * (45f * kt + (95f / 30f) * (1f - exp(-kt * 30f)))) * exp(-kt * 14f) * 0.5f
            }

            // Hi-hat on the off beats.
            val eighth = (t / 0.25f)
            val eighthPhase = eighth - eighth.toInt()
            var hat = 0f
            if ((eighth.toInt() % 2) == 1) {
                val noise = random.nextFloat() * 2f - 1f
                hat = noise * exp(-eighthPhase * 55f) * 0.07f
            }

            val left = tanh((padL + pluck * (1f - pluckPan) * 1.6f + bass + kick + hat) * 1.05f)
            val right = tanh((padR + pluck * pluckPan * 1.6f + bass + kick + hat * 0.8f) * 1.05f)
            out[i * 2] = (left * 30000f).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (right * 30000f).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun sweep(): ShortArray {
        val frames = SAMPLE_RATE * 6
        val out = ShortArray(frames * 2)
        val twoPi = (2.0 * PI).toFloat()
        var phase = 0f
        for (i in 0 until frames) {
            val t = i.toFloat() / SAMPLE_RATE
            // 200 Hz to 3.5 kHz and back in 5 s, then 1 s of quiet tail.
            val u = (t % 6f) / 5f
            val tri = if (u < 0.5f) u * 2f else (1f - u) * 2f
            val freq = 200f * (3500f / 200f).pow(tri)
            phase += twoPi * freq / SAMPLE_RATE
            if (phase > twoPi * 1000f) phase -= twoPi * 1000f
            val env = if (t >= 5f) 0f else smoothEdge(t, 5f, 0.08f)
            val pan = 0.5f + 0.5f * sin(twoPi * t / 6f)
            val amp = 0.36f * env
            val l = sin(phase) * amp * kotlin.math.sqrt(1f - pan)
            val r = sin(phase) * amp * kotlin.math.sqrt(pan)
            out[i * 2] = (l * 30000f).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (r * 30000f).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun pulse(): ShortArray {
        val frames = SAMPLE_RATE * 6
        val out = ShortArray(frames * 2)
        val random = Random(55)
        val twoPi = (2.0 * PI).toFloat()
        for (i in 0 until frames) {
            val t = i.toFloat() / SAMPLE_RATE
            val hit = t % 0.75f
            val sub = sin(twoPi * (55f * hit + (70f / 26f) * (1f - exp(-hit * 26f)))) * exp(-hit * 7f) * 0.62f
            val harmonic = sin(twoPi * 110f * hit) * exp(-hit * 16f) * 0.12f
            val click = if (hit < 0.004f) (random.nextFloat() * 2f - 1f) * (1f - hit / 0.004f) * 0.35f else 0f
            val v = tanh((sub + harmonic + click) * 1.1f)
            out[i * 2] = (v * 30000f).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = out[i * 2]
        }
        return out
    }

    private fun noise(): ShortArray {
        val frames = SAMPLE_RATE * 6
        val out = ShortArray(frames * 2)
        val random = Random(909)
        val twoPi = (2.0 * PI).toFloat()
        // Paul Kellet pink noise filter states.
        var b0 = 0f
        var b1 = 0f
        var b2 = 0f
        var b3 = 0f
        var b4 = 0f
        var b5 = 0f
        var b6 = 0f
        for (i in 0 until frames) {
            val t = i.toFloat() / SAMPLE_RATE
            val white = random.nextFloat() * 2f - 1f
            b0 = 0.99886f * b0 + white * 0.0555179f
            b1 = 0.99332f * b1 + white * 0.0750759f
            b2 = 0.96900f * b2 + white * 0.1538520f
            b3 = 0.86650f * b3 + white * 0.3104856f
            b4 = 0.55000f * b4 + white * 0.5329522f
            b5 = -0.7616f * b5 - white * 0.0168980f
            val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362f) * 0.11f
            b6 = white * 0.115926f
            val lfo = 0.75f + 0.25f * sin(twoPi * t * 0.5f)
            val pan = 0.5f + 0.5f * sin(twoPi * t / 6f)
            val mono = pink * 0.5f * lfo
            val l = mono * kotlin.math.sqrt(1f - pan) * 1.4f
            val r = mono * kotlin.math.sqrt(pan) * 1.4f
            out[i * 2] = (l.coerceIn(-1f, 1f) * 30000f).toInt().toShort()
            out[i * 2 + 1] = (r.coerceIn(-1f, 1f) * 30000f).toInt().toShort()
        }
        return out
    }

    /** Short linear fade at both ends of a bar so loop seams do not click. */
    private fun smoothEdge(t: Float, length: Float, fade: Float): Float {
        val inEdge = (t / fade).coerceIn(0f, 1f)
        val outEdge = ((length - t) / fade).coerceIn(0f, 1f)
        return minOf(inEdge, outEdge)
    }
}
