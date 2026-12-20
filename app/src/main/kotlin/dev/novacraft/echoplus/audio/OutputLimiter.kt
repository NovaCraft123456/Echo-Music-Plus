package dev.novacraft.echoplus.audio

import kotlin.math.abs
import kotlin.math.max

/** Peak limiter with a soft ceiling: fast attack, 120 ms release, hard ceiling at the end. */
class OutputLimiter {

    private var ceiling = 0.89f
    private var env = 0f
    private var attack = 0f
    private var release = 0f
    private var gain = 1f

    fun prepare(sampleRate: Int, ceilingDb: Float) {
        ceiling = (Math.pow(10.0, ceilingDb / 20.0)).toFloat().coerceIn(0.05f, 0.99f)
        attack = (1f - kotlin.math.exp(-1f / (0.0025f * sampleRate)))
        release = (1f - kotlin.math.exp(-1f / (0.120f * sampleRate)))
        env = 0f
        gain = 1f
    }

    fun reset() {
        env = 0f
        gain = 1f
    }

    fun limit(l: Float, r: Float, out: FloatArray, index: Int) {
        val peak = max(abs(l), abs(r))
        if (peak > env) env += (peak - env) * attack else env += (peak - env) * release
        val target = if (env > ceiling) ceiling / env else 1f
        gain += (target - gain) * (if (target < gain) 0.35f else 0.01f)
        var outL = l * gain
        var outR = r * gain
        if (outL > ceiling) outL = ceiling
        if (outL < -ceiling) outL = -ceiling
        if (outR > ceiling) outR = ceiling
        if (outR < -ceiling) outR = -ceiling
        out[index] = outL
        out[index + 1] = outR
    }
}
