package dev.novacraft.echoplus.audio

import dev.novacraft.echoplus.data.HeadphoneProfiles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Binaural virtual loudspeaker renderer for Echo Music's ExoPlayer pipeline.
 *
 * Inserted after Echo's own processors (equalizer, duck, silence detector, stereo widener,
 * spatial reverb). Echo's DSP chain is not modified: this stage only reads the PCM that Echo has
 * already produced. If anything is unsupported, [isActive] is false and the bytes pass through.
 *
 * IMPORTANT: this class must not reference Media3 types. It runs inside Echo's process under the
 * framework's module class loader, which cannot see Echo's classes. The hook layer talks to the
 * host `AudioProcessor` interface through a dynamic proxy and passes plain values in and out.
 */
class EchoPlusSpatialProcessor {

    @Volatile var params: SpatialParams = SpatialParams()

    /** Head yaw in degrees, set by the tracking backends. */
    @Volatile var headYawDeg: Float = 0f

    private var sampleRate = 48000
    private var inputChannels = 2
    private var encoding = ENCODING_PCM_16BIT
    private var active = false
    private var inputEnded = false

    private var outputBuffer: ByteBuffer = EMPTY

    private var decoder = SpeakerDecoder(SpeakerLayout.SURROUND_514)
    private var binaural: Array<BinauralSpeaker> = emptyArray()
    private var delayLines: Array<FloatArray> = emptyArray()
    private var writeIndex = 0
    private var shadowStateL: FloatArray = FloatArray(0)
    private var shadowStateR: FloatArray = FloatArray(0)
    private var elevateL: Array<Biquad> = emptyArray()
    private var elevateR: Array<Biquad> = emptyArray()

    private val room = RoomSimulator()
    private val limiter = OutputLimiter()
    private var hpBands: Array<Biquad> = emptyArray()
    private var hpBandsR: Array<Biquad> = emptyArray()

    private var frameScratch = FloatArray(0)
    private var bedScratch = FloatArray(0)
    private var speakerScratch = FloatArray(0)
    private val outL = FloatArray(1)
    private val outR = FloatArray(1)
    private var lastParams: SpatialParams? = null
    private var appliedYaw = Float.NaN
    private var preparedLayout: SpeakerLayout? = null
    private var preparedHrtf: String? = null
    private var preparedSampleRate = 0

    fun isActive(): Boolean = active

    fun isEnded(): Boolean = inputEnded

    /** Turns the stage off until the next configure. Used when the host format is unusable. */
    fun disable() {
        active = false
    }

    /**
     * Configures the stage from plain values read off the host AudioFormat by reflection.
     * Returns {sampleRate, channelCount, encoding} for the output format.
     */
    fun configure(sampleRateHz: Int, channels: Int, pcmEncoding: Int): IntArray {
        sampleRate = sampleRateHz
        inputChannels = channels
        encoding = pcmEncoding
        inputEnded = false

        val supportedEncoding =
            encoding == ENCODING_PCM_16BIT || encoding == ENCODING_PCM_FLOAT
        val supportedChannels = inputChannels in 1..8
        if (!supportedEncoding || !supportedChannels || sampleRate <= 0) {
            active = false
            return intArrayOf(sampleRate, inputChannels, encoding)
        }
        active = params.enabled && !params.bypass
        if (!active) return intArrayOf(sampleRate, inputChannels, encoding)

        prepare(params)
        return intArrayOf(sampleRate, 2, encoding)
    }

    private fun prepare(p: SpatialParams) {
        if (preparedLayout != p.layout || preparedHrtf != p.hrtfId || preparedSampleRate != sampleRate) {
            decoder = SpeakerDecoder(p.layout)
            val profile = HrtfProfiles.byId(p.hrtfId)
            binaural =
                Array(p.layout.speakers.size) { i ->
                    val sp = p.layout.speakers[i]
                    BinauralSpeaker(sp.azimuthDeg, sp.elevationDeg, sp.isLfe, p.distanceM)
                        .also { it.update(profile, sampleRate, headYawDeg, p.hrtfStrength) }
                }
            delayLines = Array(binaural.size) { FloatArray(512) }
            shadowStateL = FloatArray(binaural.size)
            shadowStateR = FloatArray(binaural.size)
            elevateL = Array(binaural.size) { Biquad() }
            elevateR = Array(binaural.size) { Biquad() }
            writeIndex = 0
            preparedLayout = p.layout
            preparedHrtf = p.hrtfId
            preparedSampleRate = sampleRate
        }
        room.prepare(sampleRate, p.roomSize, p.roomAbsorption, p.diffusion)
        limiter.prepare(sampleRate, p.limiterCeilingDb)
        applyHeadphoneEq(p)
        lastParams = p
    }

    private fun applyHeadphoneEq(p: SpatialParams) {
        val bands = if (p.hpEnabled) HeadphoneProfiles.byId(p.hpProfileId).bands else emptyList()
        if (hpBands.size != MAX_HP_BANDS) {
            hpBands = Array(MAX_HP_BANDS) { Biquad() }
            hpBandsR = Array(MAX_HP_BANDS) { Biquad() }
        }
        for (i in 0 until MAX_HP_BANDS) {
            val band = bands.getOrNull(i)
            val gain = band?.let { it.gainDb * p.hpStrength } ?: 0f
            hpBands[i].setPeaking(band?.freqHz ?: 1000f, gain, band?.q ?: 1f, sampleRate)
            hpBandsR[i].setPeaking(band?.freqHz ?: 1000f, gain, band?.q ?: 1f, sampleRate)
        }
    }

    /** Applies changed parameters without allocating, safe to call on the audio thread. */
    private fun applyParams(p: SpatialParams) {
        val profile = HrtfProfiles.byId(p.hrtfId)
        appliedYaw = headYawDeg
        binaural.forEach { it.update(profile, sampleRate, appliedYaw, p.hrtfStrength) }
        applyHeadphoneEq(p)
        limiter.prepare(sampleRate, p.limiterCeilingDb)
        room.retune(p.roomSize, p.roomAbsorption, p.diffusion)
    }

    fun queueInput(inputBuffer: ByteBuffer) {
        if (!active || inputEnded) {
            passThrough(inputBuffer)
            return
        }
        val bytesPerSample = if (encoding == ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = bytesPerSample * inputChannels
        val remaining = inputBuffer.remaining()
        if (remaining < frameBytes) {
            passThrough(inputBuffer)
            return
        }
        val frames = remaining / frameBytes
        val p = params
        if (p.bypass || !p.enabled) {
            if (inputChannels <= 2) {
                passThrough(inputBuffer)
            } else {
                passMultichannelAsStereo(inputBuffer, frames, bytesPerSample)
            }
            return
        }
        ensureCapacity(frames, bytesPerSample)
        readFrameChannels(inputBuffer, frames, bytesPerSample)
        render(frames, p)

        outputBuffer.clear()
        if (encoding == ENCODING_PCM_FLOAT) {
            outputBuffer.order(ByteOrder.nativeOrder()).asFloatBuffer().put(frameScratch, 0, frames * 2)
            outputBuffer.limit(frames * 2 * 4)
        } else {
            val shortBuffer = outputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until frames * 2) {
                val v = (frameScratch[i] * 32767f).coerceIn(-32768f, 32767f)
                shortBuffer.put(v.toInt().toShort())
            }
            outputBuffer.limit(frames * 2 * 2)
        }
        outputBuffer.flip()
    }

    private fun readFrameChannels(buffer: ByteBuffer, frames: Int, bytesPerSample: Int) {
        val needed = frames * inputChannels
        if (bedScratch.size < needed) bedScratch = FloatArray(needed)
        if (encoding == ENCODING_PCM_FLOAT) {
            buffer.order(ByteOrder.nativeOrder()).asFloatBuffer().get(bedScratch, 0, needed)
        } else {
            val sb = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until needed) bedScratch[i] = sb.get(i) / 32768f
        }
        buffer.position(buffer.limit())
    }

    private fun render(frames: Int, p: SpatialParams) {
        if (p != lastParams) {
            applyParams(p)
            lastParams = p
        } else if (kotlin.math.abs(headYawDeg - appliedYaw) > 0.5f) {
            val profile = HrtfProfiles.byId(p.hrtfId)
            appliedYaw = headYawDeg
            binaural.forEach { it.update(profile, sampleRate, appliedYaw, p.hrtfStrength) }
        }
        if (binaural.isEmpty() || delayLines.isEmpty()) return
        if (speakerScratch.size < binaural.size) speakerScratch = FloatArray(binaural.size)

        val wet = if (p.roomEnabled) p.roomWet else 0f
        val trim = RoomSimulator.dbToLinear(p.outputTrimDb)
        val mask = 511

        for (i in 0 until frames) {
            val base = i * inputChannels
            var fl = 0f
            var fr = 0f
            var fc = 0f
            var lfe = 0f
            var sl = 0f
            var sr = 0f
            var hasCenter = false
            var hasLfe = false
            var hasSurround = false
            when (inputChannels) {
                1 -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base]
                }
                2 -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                }
                3 -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    hasCenter = true
                }
                4 -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    sl = bedScratch[base + 2]
                    sr = bedScratch[base + 3]
                    hasSurround = true
                }
                5 -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    sl = bedScratch[base + 3]
                    sr = bedScratch[base + 4]
                    hasCenter = true
                    hasSurround = true
                }
                else -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    lfe = bedScratch[base + 3]
                    sl = bedScratch[base + 4]
                    sr = bedScratch[base + 5]
                    hasCenter = true
                    hasLfe = true
                    hasSurround = true
                    if (inputChannels >= 8) {
                        sl = sl * 0.6f + bedScratch[base + 6] * 0.4f
                        sr = sr * 0.6f + bedScratch[base + 7] * 0.4f
                    }
                }
            }

            decoder.decode(
                inputL = fl,
                inputR = fr,
                inputCenter = fc,
                inputLfe = lfe,
                inputSurroundL = sl,
                inputSurroundR = sr,
                hasCenter = hasCenter,
                hasLfe = hasLfe,
                hasSurround = hasSurround,
                upmix = p.upmix,
                centerGain = p.centerGain,
                lfeGain = p.lfeGain,
                heightGain = p.heightGain,
                out = speakerScratch,
            )

            var mono = 0f
            var accL = 0f
            var accR = 0f
            for (s in binaural.indices) {
                val spk = binaural[s]
                val line = delayLines[s]
                val v = speakerScratch[s]
                line[writeIndex] = v
                mono += v

                val posL = (writeIndex - spk.delayLeft) and mask
                val posR = (writeIndex - spk.delayRight) and mask
                val xl = line[posL]
                val xr = line[posR]

                shadowStateL[s] += (xl - shadowStateL[s]) * 0.35f
                shadowStateR[s] += (xr - shadowStateR[s]) * 0.35f
                var yl = xl * (1f - spk.shadowLeft) + shadowStateL[s] * spk.shadowLeft
                var yr = xr * (1f - spk.shadowRight) + shadowStateR[s] * spk.shadowRight
                yl = elevateL[s].process(yl) * spk.gainLeft
                yr = elevateR[s].process(yr) * spk.gainRight
                accL += yl
                accR += yr
            }
            writeIndex = (writeIndex + 1) and mask
            mono /= binaural.size.toFloat()

            outL[0] = accL
            outR[0] = accR
            room.processFrame(mono, wet, outL, outR, 0)
            var yl = outL[0] * trim
            var yr = outR[0] * trim
            for (b in hpBands.indices) {
                yl = hpBands[b].process(yl)
                yr = hpBandsR[b].process(yr)
            }
            if (p.limiterEnabled) {
                limiter.limit(yl, yr, frameScratch, i * 2)
            } else {
                frameScratch[i * 2] = yl.coerceIn(-1f, 1f)
                frameScratch[i * 2 + 1] = yr.coerceIn(-1f, 1f)
            }
        }
    }

    private fun ensureCapacity(frames: Int, bytesPerSample: Int) {
        val neededSamples = frames * 2
        if (frameScratch.size < neededSamples) frameScratch = FloatArray(neededSamples)
        val bytes = frames * 2 * bytesPerSample
        if (outputBuffer.capacity() < bytes) {
            outputBuffer = ByteBuffer.allocateDirect(max(bytes, 16384)).order(ByteOrder.nativeOrder())
        }
    }

    private fun passThrough(buffer: ByteBuffer) {
        outputBuffer = buffer
    }

    private fun passMultichannelAsStereo(buffer: ByteBuffer, frames: Int, bytesPerSample: Int) {
        ensureCapacity(frames, bytesPerSample)
        outputBuffer.clear()
        if (encoding == ENCODING_PCM_FLOAT) {
            val fb = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
            val sb = outputBuffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until frames) {
                val base = i * inputChannels
                sb.put(fb.get(base))
                sb.put(fb.get(base + 1))
            }
            outputBuffer.limit(frames * 8)
        } else {
            val sbIn = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            val sbOut = outputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until frames) {
                val base = i * inputChannels
                sbOut.put(sbIn.get(base))
                sbOut.put(sbIn.get(base + 1))
            }
            outputBuffer.limit(frames * 4)
        }
        outputBuffer.flip()
    }

    fun queueEndOfStream() {
        inputEnded = true
    }

    fun getOutput(): ByteBuffer {
        val buffer = outputBuffer
        outputBuffer = EMPTY
        return buffer
    }

    fun flush() {
        inputEnded = false
        writeIndex = 0
        delayLines.forEach { it.fill(0f) }
        shadowStateL.fill(0f)
        shadowStateR.fill(0f)
        elevateL.forEach { it.reset() }
        elevateR.forEach { it.reset() }
        room.reset()
        limiter.reset()
        hpBands.forEach { it.reset() }
        hpBandsR.forEach { it.reset() }
        outputBuffer = EMPTY
    }

    fun reset() {
        active = false
        inputEnded = false
        outputBuffer = EMPTY
        preparedLayout = null
        preparedHrtf = null
        delayLines = emptyArray()
    }

    companion object {
        // Values of androidx.media3.common.C. Kept local so this class never links Media3.
        const val ENCODING_PCM_16BIT = 2
        const val ENCODING_PCM_FLOAT = 4
        private const val MAX_HP_BANDS = 8
        private val EMPTY: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }
}
