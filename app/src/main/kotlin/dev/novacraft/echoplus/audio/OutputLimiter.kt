package dev.novacraft.echoplus.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

/**
 * Stereo-linked look-ahead limiter.
 *
 * Audio that enters this stage leaves [lookaheadFrames] later (about 3 ms at 48 kHz). The gain
 * target is derived from a sliding maximum of the input peak over the look-ahead window, so the
 * gain starts falling while a transient is still in the delay line and is already low when the
 * peak reaches the output. Attack is about 1 ms, release is 120 ms, and the gain applied to the
 * exiting sample is capped at ceiling / peak when needed, so the output never passes the ceiling
 * (a final clamp is kept as a safety net for floating-point rounding).
 *
 * The delay is the same when [enabled] is false, so switching the limiter never jumps the time
 * line. While disabled the gain is unity and the sliding maximum keeps tracking the delay line,
 * so re-enabling does not start from a stale peak window.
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

    // Monotonic deque of (frameIndex, peak) for the sliding maximum over the look-ahead window.
    private var windowIdx = LongArray(0)
    private var windowPeak = FloatArray(0)
    private var windowHead = 0
    private var windowCount = 0
    private var frameIndex = 0L

    /** Sets the sample rate, ceiling and delay length. Clears the delay line. */
    fun prepare(sampleRate: Int, ceilingDb: Float) {
        val sr = sampleRate.coerceAtLeast(8000)
        val len = (sr * 0.003f).toInt().coerceIn(16, 1024)
        if (len != lookaheadFrames || delayL.size != len) {
            lookaheadFrames = len
            delayL = FloatArray(len)
            delayR = FloatArray(len)
            // Window holds at most len + 1 entries; +1 spare avoids a full ring ambiguity.
            val cap = len + 2
            windowIdx = LongArray(cap)
            windowPeak = FloatArray(cap)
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
        windowHead = 0
        windowCount = 0
        frameIndex = 0L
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
        pushWindow(max(abs(l), abs(r)))
    }

    /** Limits one frame and writes the delayed result to [out] at [index]. */
    fun process(l: Float, r: Float, out: FloatArray, index: Int) {
        val dl = delayL[delayIdx]
        val dr = delayR[delayIdx]
        delayL[delayIdx] = l
        delayR[delayIdx] = r
        delayIdx++
        if (delayIdx >= lookaheadFrames) delayIdx = 0

        val windowMax = pushWindow(max(abs(l), abs(r)))
        val target = if (windowMax > ceiling) ceiling / windowMax else 1f

        if (!enabled) {
            gain = target
            minGain = 1f
            out[index] = dl.coerceIn(-1f, 1f)
            out[index + 1] = dr.coerceIn(-1f, 1f)
            return
        }

        if (target < gain) gain += (target - gain) * attack else gain += (target - gain) * release
        // Guarantee the exiting sample itself is under the ceiling even if the smoothed gain has
        // not quite reached the target yet (e.g. a peak that appeared one sample ago).
        val exitPeak = max(abs(dl), abs(dr))
        var applied = gain
        if (exitPeak > ceiling) {
            val needed = ceiling / exitPeak
            if (needed < applied) applied = needed
        }
        if (applied < minGain) minGain = applied

        var outL = dl * applied
        var outR = dr * applied
        if (outL > ceiling) outL = ceiling
        if (outL < -ceiling) outL = -ceiling
        if (outR > ceiling) outR = ceiling
        if (outR < -ceiling) outR = -ceiling
        out[index] = outL
        out[index + 1] = outR
    }

    /** Adds a peak to the sliding window and returns the maximum over the look-ahead window. */
    private fun pushWindow(peak: Float): Float {
        val cap = windowPeak.size
        val idx = frameIndex++
        // Drop entries no older than lookaheadFrames from the back while they are <= the new peak.
        while (windowCount > 0) {
            val back = (windowHead + windowCount - 1) % cap
            if (windowPeak[back] <= peak) windowCount-- else break
        }
        val slot = (windowHead + windowCount) % cap
        windowIdx[slot] = idx
        windowPeak[slot] = peak
        windowCount++
        // Keep indices in [idx - lookaheadFrames, idx]. The exiting sample is idx - lookaheadFrames.
        val oldest = idx - lookaheadFrames
        while (windowCount > 0 && windowIdx[windowHead] < oldest) {
            windowHead = (windowHead + 1) % cap
            windowCount--
        }
        return if (windowCount > 0) windowPeak[windowHead] else peak
    }
}
