package dev.novacraft.echoplus.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

/**
 * Stereo-linked look-ahead limiter.
 *
 * Audio that enters this stage leaves [lookaheadFrames] later (about 3 ms at 48 kHz). The short
 * delay lets the gain start to fall before a peak reaches the output. Attack is about 1 ms,
 * release is 120 ms, and a hard ceiling is the last step, so the output never passes the ceiling.
 * The delay is the same when [enabled] is false, so switching the limiter never jumps the time
 * line.
 */
class OutputLimiter {

    @Volatile var enabled: Boolean = true

    /** Gain reduction of the last finished block. Positive means the gain went down. */
    var gainReductionDb: Float = 0f
        private set

    /** Fixed delay of the stage in frames. */
    var lookaheadFrames: Int = 144
        private set

    private var ceiling = 0.89f
    private var attack = 0.02f
    private var release = 0.0002f
    private var gain = 1f
    private var minGain = 1f
    private var delayL = FloatArray(0)
    private var delayR = FloatArray(0)
    private var delayIdx = 0

    /** Sets the sample rate, ceiling and delay length. Clears the delay line. */
    fun prepare(sampleRate: Int, ceilingDb: Float) {
        val sr = sampleRate.coerceAtLeast(8000)
        val len = (sr * 0.003f).toInt().coerceIn(16, 1024)
        if (len != lookaheadFrames || delayL.size != len) {
            lookaheadFrames = len
            delayL = FloatArray(len)
            delayR = FloatArray(len)
        }
        attack = 1f - exp(-1f / (0.001f * sr))
        release = 1f - exp(-1f / (0.120f * sr))
        setCeiling(ceilingDb)
        reset()
    }

    /** Sets a new ceiling without a reset. Safe while audio plays. */
    fun setCeiling(ceilingDb: Float) {
        ceiling = Math.pow(10.0, ceilingDb / 20.0).toFloat().coerceIn(0.05f, 0.99f)
    }

    fun reset() {
        delayL.fill(0f)
        delayR.fill(0f)
        delayIdx = 0
        gain = 1f
        minGain = 1f
        gainReductionDb = 0f
    }

    /** Marks the start of a block for the gain reduction meter. */
    fun beginBlock() {
        minGain = gain
    }

    /** Stores the lowest gain of the block as dB of gain reduction. */
    fun endBlock() {
        gainReductionDb =
            if (minGain >= 0.9999f) 0f
            else (-20f * log10(minGain.coerceAtLeast(1e-5f))).coerceAtLeast(0f)
    }

    /** Pushes dry samples into the delay line without limiting. Used while bypassed. */
    fun prime(l: Float, r: Float) {
        delayL[delayIdx] = l
        delayR[delayIdx] = r
        delayIdx++
        if (delayIdx >= lookaheadFrames) delayIdx = 0
    }

    /** Limits one frame and writes the delayed result to [out] at [index]. */
    fun process(l: Float, r: Float, out: FloatArray, index: Int) {
        val dl = delayL[delayIdx]
        val dr = delayR[delayIdx]
        delayL[delayIdx] = l
        delayR[delayIdx] = r
        delayIdx++
        if (delayIdx >= lookaheadFrames) delayIdx = 0

        if (!enabled) {
            gain = 1f
            minGain = 1f
            out[index] = dl.coerceIn(-1f, 1f)
            out[index + 1] = dr.coerceIn(-1f, 1f)
            return
        }

        val peak = max(abs(l), abs(r))
        val target = if (peak > ceiling) ceiling / peak else 1f
        if (target < gain) gain += (target - gain) * attack else gain += (target - gain) * release
        if (gain < minGain) minGain = gain

        var outL = dl * gain
        var outR = dr * gain
        if (outL > ceiling) outL = ceiling
        if (outL < -ceiling) outL = -ceiling
        if (outR > ceiling) outR = ceiling
        if (outR < -ceiling) outR = -ceiling
        out[index] = outL
        out[index + 1] = outR
    }
}
