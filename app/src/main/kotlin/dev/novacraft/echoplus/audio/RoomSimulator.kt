package dev.novacraft.echoplus.audio

import kotlin.math.exp

/**
 * Small stereo room: three early reflection taps per ear plus a Schroeder late tail
 * (4 damped combs + 2 all-pass diffusers per channel).
 *
 * Buffers are allocated once in [prepare] for the largest tuning. [retune] changes the active
 * delay lengths without allocating, so room size retunes the late-tail modes on the audio thread.
 * Cost is bounded and allocation-free after [prepare]. There is no ray tracing.
 */
class RoomSimulator {

    private var sampleRate = 48000

    private val earlyDelay = intArrayOf(613, 857, 1231)
    private var earlyLineL = FloatArray(0)
    private var earlyLineR = FloatArray(0)
    private var earlyWrite = 0

    private val combBase = intArrayOf(1557, 1617, 1491, 1422)
    private val allpassBase = intArrayOf(556, 441)
    private val combLen = IntArray(4)
    private val allpassLen = IntArray(2)
    private var combL = Array(4) { FloatArray(0) }
    private var combR = Array(4) { FloatArray(0) }
    private var combWriteL = IntArray(4)
    private var combWriteR = IntArray(4)
    private var combStateL = FloatArray(4)
    private var combStateR = FloatArray(4)
    private var allpassL = Array(2) { FloatArray(0) }
    private var allpassR = Array(2) { FloatArray(0) }
    private var allpassWriteL = IntArray(2)
    private var allpassWriteR = IntArray(2)

    private var size = 0.5f
    private var damping = 0.4f
    private var diffusion = 0.5f
    private var earlyLevel = 1f
    private var running = false

    fun prepare(
        sampleRate: Int,
        roomSize: Float,
        dampingAmount: Float,
        diffusionAmount: Float,
        earlyLevelAmount: Float = 1f,
    ) {
        this.sampleRate = sampleRate
        earlyLineL = FloatArray(EARLY_LINE)
        earlyLineR = FloatArray(EARLY_LINE)
        for (c in 0 until 4) {
            val maxLen = (combBase[c] * sampleRate / 44100f * MAX_COMB_SCALE).toInt().coerceAtLeast(64) + 2
            combL[c] = FloatArray(maxLen)
            combR[c] = FloatArray(maxLen)
        }
        for (a in 0 until 2) {
            val maxLen = (allpassBase[a] * sampleRate / 44100f * MAX_ALLPASS_SCALE).toInt().coerceAtLeast(32) + 2
            allpassL[a] = FloatArray(maxLen)
            allpassR[a] = FloatArray(maxLen)
        }
        size = roomSize.coerceIn(0f, 1f)
        damping = dampingAmount.coerceIn(0f, 1f)
        diffusion = diffusionAmount.coerceIn(0f, 1f)
        earlyLevel = earlyLevelAmount.coerceIn(0f, 2f)
        updateLengths()
        reset()
    }

    /** Updates tuning without allocating. Safe on the audio thread. */
    fun retune(
        roomSize: Float,
        dampingAmount: Float,
        diffusionAmount: Float,
        earlyLevelAmount: Float = earlyLevel,
    ) {
        size = roomSize.coerceIn(0f, 1f)
        damping = dampingAmount.coerceIn(0f, 1f)
        diffusion = diffusionAmount.coerceIn(0f, 1f)
        earlyLevel = earlyLevelAmount.coerceIn(0f, 2f)
        updateLengths()
    }

    private fun updateLengths() {
        val scale = 0.65f + 0.7f * size
        for (i in 0 until 3) {
            earlyDelay[i] =
                (sampleRate * (0.011f + 0.009f * i) * scale).toInt().coerceIn(64, 4000)
        }
        for (c in 0 until 4) {
            val len = (combBase[c] * sampleRate / 44100f * scale).toInt().coerceAtLeast(64)
            combLen[c] = len.coerceAtMost(combL[c].size)
        }
        val apScale = 0.8f + 0.4f * size
        for (a in 0 until 2) {
            val len = (allpassBase[a] * sampleRate / 44100f * apScale).toInt().coerceAtLeast(32)
            allpassLen[a] = len.coerceAtMost(allpassL[a].size)
        }
    }

    fun reset() {
        earlyLineL.fill(0f)
        earlyLineR.fill(0f)
        earlyWrite = 0
        for (c in 0 until 4) {
            combL[c].fill(0f)
            combR[c].fill(0f)
            combWriteL[c] = 0
            combWriteR[c] = 0
            combStateL[c] = 0f
            combStateR[c] = 0f
        }
        for (a in 0 until 2) {
            allpassL[a].fill(0f)
            allpassR[a].fill(0f)
            allpassWriteL[a] = 0
            allpassWriteR[a] = 0
        }
        running = false
    }

    /**
     * Mixes the room signal into [outL]/[outR] with an equal-power dry/wet crossfade.
     * [wetMix] is 0 (dry only) to 1 (wet only). When [enabled] is false the room is bypassed and
     * its buffers are cleared once, so enabling the room later never resumes a stale tail. While
     * enabled the delay lines keep being fed even at wetMix 0, so the tail has no start-up gap.
     */
    fun processFrame(
        mono: Float,
        wetMix: Float,
        enabled: Boolean,
        outL: FloatArray,
        outR: FloatArray,
        frame: Int,
    ) {
        if (!enabled) {
            if (running) reset()
            return
        }
        if (!running) {
            reset()
            running = true
        }
        if (earlyLineL.isEmpty()) return
        val mix = wetMix.coerceIn(0f, 1f)
        val mask = EARLY_LINE - 1
        earlyLineL[earlyWrite] = mono
        earlyLineR[earlyWrite] = mono
        earlyWrite = (earlyWrite + 1) and mask

        var earlyL = 0f
        var earlyR = 0f
        for (t in earlyDelay.indices) {
            val posL = (earlyWrite - earlyDelay[t] + EARLY_LINE) and mask
            val posR = (earlyWrite - earlyDelay[t] - 7 + EARLY_LINE) and mask
            val sign = if (t % 2 == 0) 1f else -1f
            val level = (0.6f - t * 0.12f) * diffusion * earlyLevel
            earlyL += earlyLineL[posL] * level * sign
            earlyR += earlyLineR[posR] * level
        }

        val feedback = (0.68f + 0.27f * size).coerceAtMost(0.95f)
        val damp = 0.2f + 0.6f * (1f - damping)
        var lateL = 0f
        var lateR = 0f
        for (c in 0 until 4) {
            val bufL = combL[c]
            val bufR = combR[c]
            if (bufL.isEmpty()) continue
            val len = combLen[c]
            val cap = bufL.size
            val wL = combWriteL[c]
            val wR = combWriteR[c]
            var rL = wL - len
            if (rL < 0) rL += cap
            var rR = wR - len
            if (rR < 0) rR += cap
            val outLc = bufL[rL]
            val outRc = bufR[rR]
            combStateL[c] += (outLc - combStateL[c]) * damp
            combStateR[c] += (outRc - combStateR[c]) * damp
            bufL[wL] = mono + combStateL[c] * feedback
            bufR[wR] = mono * (1f + 0.02f * c) + combStateR[c] * feedback
            var nL = wL + 1
            if (nL >= cap) nL = 0
            var nR = wR + 1
            if (nR >= cap) nR = 0
            combWriteL[c] = nL
            combWriteR[c] = nR
            lateL += outLc
            lateR += outRc
        }
        for (a in 0 until 2) {
            val bufL = allpassL[a]
            val bufR = allpassR[a]
            if (bufL.isEmpty()) continue
            val len = allpassLen[a]
            val cap = bufL.size
            val wL = allpassWriteL[a]
            val wR = allpassWriteR[a]
            var rL = wL - len
            if (rL < 0) rL += cap
            var rR = wR - len
            if (rR < 0) rR += cap
            val delayedL = bufL[rL]
            val delayedR = bufR[rR]
            val g = 0.5f
            bufL[wL] = lateL + delayedL * g
            bufR[wR] = lateR + delayedR * g
            lateL = delayedL - lateL * g
            lateR = delayedR - lateR * g
            var nL = wL + 1
            if (nL >= cap) nL = 0
            var nR = wR + 1
            if (nR >= cap) nR = 0
            allpassWriteL[a] = nL
            allpassWriteR[a] = nR
        }

        if (mix <= 0f) return
        val angle = mix * (Math.PI * 0.5).toFloat()
        val dryGain = kotlin.math.cos(angle)
        val wetGain = kotlin.math.sin(angle)
        outL[frame] = outL[frame] * dryGain + (earlyL * 0.5f + lateL * 0.22f) * wetGain
        outR[frame] = outR[frame] * dryGain + (earlyR * 0.5f + lateR * 0.22f) * wetGain
    }

    companion object {
        private const val EARLY_LINE = 4096
        private const val MAX_COMB_SCALE = 1.35f
        private const val MAX_ALLPASS_SCALE = 1.2f

        fun dbToLinear(db: Float): Float = exp(db * 0.11512925f)
    }
}
