package dev.novacraft.echoplus.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Stereo-capable biquad, transposed direct form II. Coefficients are set off the audio thread. */
class Biquad {
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var z1 = 0f
    private var z2 = 0f

    fun setPeaking(freqHz: Float, gainDb: Float, q: Float, sampleRate: Int) {
        val f = freqHz.coerceIn(20f, sampleRate / 2f - 100f)
        val a = Math.pow(10.0, gainDb / 40.0).toFloat()
        val w0 = (2.0 * PI * f / sampleRate).toFloat()
        val alpha = sin(w0) / (2f * q.coerceAtLeast(0.05f))
        val cosw = cos(w0)
        val a0 = 1f + alpha / a
        b0 = (1f + alpha * a) / a0
        b1 = (-2f * cosw) / a0
        b2 = (1f - alpha * a) / a0
        a1 = (-2f * cosw) / a0
        a2 = (1f - alpha / a) / a0
    }

    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() {
        z1 = 0f
        z2 = 0f
    }
}
