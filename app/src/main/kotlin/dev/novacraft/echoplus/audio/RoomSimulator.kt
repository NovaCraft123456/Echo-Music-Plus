package dev.novacraft.echoplus.audio

import kotlin.math.exp

/**
 * Small stereo room: three early reflection taps per ear plus a Schroeder late tail
 * (4 damped combs + 2 all-pass diffusers per channel).
 *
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
    private var combL = Array(4) { FloatArray(0) }
    private var combR = Array(4) { FloatArray(0) }
    private var combIdxL = IntArray(4)
    private var combIdxR = IntArray(4)
    private var combStateL = FloatArray(4)
    private var combStateR = FloatArray(4)
    private var allpassL = Array(2) { FloatArray(0) }
    private var allpassR = Array(2) { FloatArray(0) }
    private var allpassIdxL = IntArray(2)
    private var allpassIdxR = IntArray(2)

    private var size = 0.5f
    private var damping = 0.4f
    private var diffusion = 0.5f
    private var earlyLevel = 1f

    fun prepare(
        sampleRate: Int,
        roomSize: Float,
        dampingAmount: Float,
        diffusionAmount: Float,
        earlyLevelAmount: Float = 1f,
    ) {
        this.sampleRate = sampleRate
        size = roomSize.coerceIn(0f, 1f)
        damping = dampingAmount.coerceIn(0f, 1f)
        diffusion = diffusionAmount.coerceIn(0f, 1f)
        earlyLevel = earlyLevelAmount.coerceIn(0f, 2f)

        val scale = 0.65f + 0.7f * size
        earlyLineL = FloatArray(4096)
        earlyLineR = FloatArray(4096)
        earlyWrite = 0
        for (i in 0 until 3) {
            earlyDelay[i] = ((sampleRate * (0.011f + 0.009f * i) * scale).toInt()).coerceIn(64, 4000)
        }
        for (c in 0 until 4) {
            val len = ((combBase[c] * sampleRate / 44100f) * scale).toInt().coerceAtLeast(64)
            combL[c] = FloatArray(len)
            combR[c] = FloatArray(len)
            combIdxL[c] = 0
            combIdxR[c] = 0
            combStateL[c] = 0f
            combStateR[c] = 0f
        }
        for (a in 0 until 2) {
            val len = ((allpassBase[a] * sampleRate / 44100f) * (0.8f + 0.4f * size)).toInt().coerceAtLeast(32)
            allpassL[a] = FloatArray(len)
            allpassR[a] = FloatArray(len)
            allpassIdxL[a] = 0
            allpassIdxR[a] = 0
        }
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
        val scale = 0.65f + 0.7f * size
        for (i in 0 until 3) {
            earlyDelay[i] = ((sampleRate * (0.011f + 0.009f * i) * scale).toInt()).coerceIn(64, 4000)
        }
    }

    fun reset() {
        earlyLineL.fill(0f)
        earlyLineR.fill(0f)
        earlyWrite = 0
        for (c in 0 until 4) {
            combL[c].fill(0f)
            combR[c].fill(0f)
            combStateL[c] = 0f
            combStateR[c] = 0f
        }
        for (a in 0 until 2) {
            allpassL[a].fill(0f)
            allpassR[a].fill(0f)
        }
    }

    /**
     * Mixes the room signal into [outL]/[outR] with an equal-power dry/wet crossfade.
     * [wetMix] is 0 (dry only) to 1 (wet only). The dry level falls as the wet level rises, so
     * the total power stays smooth when the wet level changes.
     */
    fun processFrame(mono: Float, wetMix: Float, outL: FloatArray, outR: FloatArray, frame: Int) {
        val mix = wetMix.coerceIn(0f, 1f)
        if (mix <= 0.0001f || earlyLineL.isEmpty()) return
        val mask = earlyLineL.size - 1
        earlyLineL[earlyWrite] = mono
        earlyLineR[earlyWrite] = mono
        earlyWrite = (earlyWrite + 1) and mask

        var earlyL = 0f
        var earlyR = 0f
        for (t in earlyDelay.indices) {
            val posL = (earlyWrite - earlyDelay[t] + earlyLineL.size) and mask
            val posR = (earlyWrite - earlyDelay[t] - 7 + earlyLineR.size) and mask
            val sign = if (t % 2 == 0) 1f else -1f
            val level = (0.6f - t * 0.12f) * diffusion * earlyLevel
            earlyL += earlyLineL[posL] * level * sign
            earlyR += earlyLineR[posR] * level
        }

        val feedback = (0.68f + 0.27f * size).coerceAtMost(0.95f)
        var lateL = 0f
        var lateR = 0f
        for (c in 0 until 4) {
            if (combL[c].isEmpty()) continue
            val iL = combIdxL[c]
            val iR = combIdxR[c]
            val outLc = combL[c][iL]
            val outRc = combR[c][iR]
            combStateL[c] += (outLc - combStateL[c]) * (0.2f + 0.6f * (1f - damping))
            combStateR[c] += (outRc - combStateR[c]) * (0.2f + 0.6f * (1f - damping))
            combL[c][iL] = mono + combStateL[c] * feedback
            combR[c][iR] = mono * (1f + 0.02f * c) + combStateR[c] * feedback
            combIdxL[c] = (iL + 1) % combL[c].size
            combIdxR[c] = (iR + 1) % combR[c].size
            lateL += outLc
            lateR += outRc
        }
        for (a in 0 until 2) {
            if (allpassL[a].isEmpty()) continue
            val iL = allpassIdxL[a]
            val iR = allpassIdxR[a]
            val delayedL = allpassL[a][iL]
            val delayedR = allpassR[a][iR]
            val g = 0.5f
            allpassL[a][iL] = lateL + delayedL * g
            allpassR[a][iR] = lateR + delayedR * g
            lateL = delayedL - lateL * g
            lateR = delayedR - lateR * g
            allpassIdxL[a] = (iL + 1) % allpassL[a].size
            allpassIdxR[a] = (iR + 1) % allpassR[a].size
        }

        val angle = mix * (Math.PI * 0.5).toFloat()
        val dryGain = kotlin.math.cos(angle)
        val wetGain = kotlin.math.sin(angle)
        outL[frame] = outL[frame] * dryGain + (earlyL * 0.5f + lateL * 0.22f) * wetGain
        outR[frame] = outR[frame] * dryGain + (earlyR * 0.5f + lateR * 0.22f) * wetGain
    }

    companion object {
        fun dbToLinear(db: Float): Float = exp(db * 0.11512925f)
    }
}
