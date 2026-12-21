package dev.novacraft.echoplus.audio

import dev.novacraft.echoplus.data.HeadphoneProfiles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Binaural virtual loudspeaker renderer for Echo Music's ExoPlayer pipeline.
 *
 * Inserted after Echo's own processors (equalizer, duck, silence detector, stereo widener,
 * spatial reverb). Echo's DSP chain is not modified: this stage only reads the PCM that Echo has
 * already produced.
 *
 * 0.6.0 rework:
 * - The stage stays active for every supported stereo format and does a clean copy pass-through
 *   when spatial audio is off or bypassed. So the switch, bypass, layout and every slider now
 *   apply live, mid-track, without waiting for the next configure().
 * - The output buffer follows the Media3 AudioProcessor contract: the input buffer is always
 *   fully consumed, getOutput() returns a persistent buffer that is only rewritten on the next
 *   queueInput().
 * - Every option now changes the sound: HRTF enabled, bass redirect, pinna height cue and early
 *   reflection level were read from the settings but ignored before.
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

    /** True while the host format is usable and the stage takes part in the chain. */
    @Volatile private var active = false

    private var inputEnded = false

    private var outputBuffer: ByteBuffer = allocateBuffer(32768)

    private var decoder = SpeakerDecoder(SpeakerLayout.SURROUND_514)
    private var binaural: Array<BinauralSpeaker> = emptyArray()
    private var delayLines: Array<FloatArray> = emptyArray()
    private var writeIndex = 0
    private var shadowStateL: FloatArray = FloatArray(0)
    private var shadowStateR: FloatArray = FloatArray(0)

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
    private var bassLp = 0f
    private var bassCoef = 0.02f

    /** True while the host format is supported; the stage answers audio in the chain. */
    fun isActive(): Boolean = active

    /** True when spatial rendering is on and not bypassed. */
    fun isProcessing(): Boolean {
        val p = params
        return active && p.enabled && !p.bypass
    }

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
            preparedLayout = null
            preparedHrtf = null
            return intArrayOf(sampleRate, inputChannels, encoding)
        }
        active = true
        // The stage always outputs stereo. It stays active even when spatial is off, so the
        // switch, bypass and every slider work live without a new configure().
        prepare(params)
        return intArrayOf(sampleRate, 2, encoding)
    }

    private fun prepare(p: SpatialParams) {
        rebuild(p)
        room.prepare(sampleRate, p.roomSize, p.roomAbsorption, p.diffusion, p.earlyLevel)
        limiter.prepare(sampleRate, p.limiterCeilingDb)
        applyHeadphoneEq(p)
        bassCoef = (1f - exp(-2.0 * Math.PI * 120.0 / sampleRate)).toFloat()
        bassLp = 0f
        lastParams = p
    }

    /** Builds the per-layout speaker state. Called on configure and when layout/profile changes. */
    private fun rebuild(p: SpatialParams) {
        preparedLayout = p.layout
        preparedHrtf = p.hrtfId
        preparedSampleRate = sampleRate
        decoder = SpeakerDecoder(p.layout)
        val profile = HrtfProfiles.byId(p.hrtfId)
        val strength = if (p.hrtfEnabled) p.hrtfStrength else 0f
        appliedYaw = headYawDeg
        binaural =
            Array(p.layout.speakers.size) { i ->
                val sp = p.layout.speakers[i]
                BinauralSpeaker(sp.azimuthDeg, sp.elevationDeg, sp.isLfe, p.distanceM)
                    .also { it.update(profile, sampleRate, appliedYaw, strength) }
            }
        delayLines = Array(binaural.size) { FloatArray(DELAY_LENGTH) }
        shadowStateL = FloatArray(binaural.size)
        shadowStateR = FloatArray(binaural.size)
        writeIndex = 0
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

    /** Applies changed parameters. Allocation-free except a rare layout/profile rebuild. */
    private fun applyParams(p: SpatialParams) {
        val strength = if (p.hrtfEnabled) p.hrtfStrength else 0f
        if (preparedLayout != p.layout || preparedHrtf != p.hrtfId || preparedSampleRate != sampleRate) {
            rebuild(p)
        } else {
            val profile = HrtfProfiles.byId(p.hrtfId)
            appliedYaw = headYawDeg
            binaural.forEach { it.update(profile, sampleRate, appliedYaw, strength) }
        }
        applyHeadphoneEq(p)
        limiter.prepare(sampleRate, p.limiterCeilingDb)
        room.retune(p.roomSize, p.roomAbsorption, p.diffusion, p.earlyLevel)
    }

    fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerSample = if (encoding == ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = bytesPerSample * inputChannels
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) {
            outputBuffer.position(0).limit(0)
            return
        }
        if (!active) {
            // Unsupported format: hand the bytes back unchanged when the channel count matches.
            if (inputChannels == 2) {
                copyRaw(inputBuffer, remaining)
            } else {
                inputBuffer.position(inputBuffer.limit())
                outputBuffer.position(0).limit(0)
            }
            return
        }
        if (remaining < frameBytes) {
            // An incomplete frame cannot be processed. Drop it, keep the contract.
            inputBuffer.position(inputBuffer.limit())
            outputBuffer.position(0).limit(0)
            return
        }
        val frames = remaining / frameBytes
        val p = params
        if (!p.enabled || p.bypass) {
            renderPassthrough(inputBuffer, frames, bytesPerSample)
            return
        }
        ensureCapacity(frames, bytesPerSample)
        readFrameChannels(inputBuffer, frames, bytesPerSample)
        render(frames, p)
        writeOutput(frames, bytesPerSample)
    }

    private fun render(frames: Int, p: SpatialParams) {
        if (p != lastParams) {
            applyParams(p)
            lastParams = p
        } else if (abs(headYawDeg - appliedYaw) > 0.5f) {
            val profile = HrtfProfiles.byId(p.hrtfId)
            appliedYaw = headYawDeg
            val strength = if (p.hrtfEnabled) p.hrtfStrength else 0f
            binaural.forEach { it.update(profile, sampleRate, appliedYaw, strength) }
        }
        if (binaural.isEmpty() || delayLines.isEmpty()) return
        if (speakerScratch.size < binaural.size) speakerScratch = FloatArray(binaural.size)

        val wet = if (p.roomEnabled) p.roomWet else 0f
        val trim = RoomSimulator.dbToLinear(p.outputTrimDb)
        val mask = DELAY_LENGTH - 1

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
                    fr = fl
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

            // Low frequency split for the bass redirect option.
            val monoIn = (fl + fr) * 0.5f
            bassLp += (monoIn - bassLp) * bassCoef
            if (p.bassRedirect && !hasLfe) {
                lfe = bassLp * 2.6f
                hasLfe = true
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
                var xl = line[posL]
                var xr = line[posR]

                shadowStateL[s] += (xl - shadowStateL[s]) * 0.35f
                shadowStateR[s] += (xr - shadowStateR[s]) * 0.35f
                xl = xl * (1f - spk.shadowLeft) + shadowStateL[s] * spk.shadowLeft
                xr = xr * (1f - spk.shadowRight) + shadowStateR[s] * spk.shadowRight
                // Pinna elevation cue and speaker gain.
                val yl = spk.elevationFilterLeft.process(xl) * spk.gainLeft
                val yr = spk.elevationFilterRight.process(xr) * spk.gainRight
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

    private fun readFrameChannels(buffer: ByteBuffer, frames: Int, bytesPerSample: Int) {
        val needed = frames * inputChannels
        if (bedScratch.size < needed) bedScratch = FloatArray(needed)
        if (encoding == ENCODING_PCM_FLOAT) {
            val fb = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
            val offset = buffer.position() / 4
            fb.position(offset)
            fb.get(bedScratch, 0, needed)
        } else {
            val sb = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            val offset = buffer.position() / 2
            for (i in 0 until needed) bedScratch[i] = sb.get(offset + i) / 32768f
        }
        buffer.position(buffer.limit())
    }

    private fun writeOutput(frames: Int, bytesPerSample: Int) {
        val bytes = frames * 2 * bytesPerSample
        ensureOutput(bytes)
        outputBuffer.clear()
        if (encoding == ENCODING_PCM_FLOAT) {
            outputBuffer.order(ByteOrder.nativeOrder()).asFloatBuffer().put(frameScratch, 0, frames * 2)
        } else {
            val shortBuffer = outputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until frames * 2) {
                val v = (frameScratch[i] * 32767f).coerceIn(-32768f, 32767f)
                shortBuffer.put(v.toInt().toShort())
            }
        }
        outputBuffer.position(0)
        outputBuffer.limit(bytes)
    }

    /** Copies the input to the output as stereo without any processing. Consumes the input. */
    private fun renderPassthrough(inputBuffer: ByteBuffer, frames: Int, bytesPerSample: Int) {
        val bytes = frames * 2 * bytesPerSample
        ensureOutput(bytes)
        outputBuffer.clear()
        val inOrder = inputBuffer.order(ByteOrder.nativeOrder())
        if (encoding == ENCODING_PCM_FLOAT) {
            val inF = inOrder.asFloatBuffer()
            val inOffset = inputBuffer.position() / 4
            val outF = outputBuffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until frames) {
                val base = inOffset + i * inputChannels
                val l: Float
                val r: Float
                if (inputChannels == 1) {
                    l = inF.get(base)
                    r = l
                } else {
                    l = inF.get(base)
                    r = inF.get(base + 1)
                }
                outF.put(l.coerceIn(-1f, 1f))
                outF.put(r.coerceIn(-1f, 1f))
            }
        } else {
            val inS = inOrder.asShortBuffer()
            val inOffset = inputBuffer.position() / 2
            val outS = outputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until frames) {
                val base = inOffset + i * inputChannels
                val l: Short
                val r: Short
                if (inputChannels == 1) {
                    l = inS.get(base)
                    r = l
                } else {
                    l = inS.get(base)
                    r = inS.get(base + 1)
                }
                outS.put(l)
                outS.put(r)
            }
        }
        inputBuffer.position(inputBuffer.limit())
        outputBuffer.position(0)
        outputBuffer.limit(bytes)
    }

    private fun copyRaw(inputBuffer: ByteBuffer, remaining: Int) {
        ensureOutput(remaining)
        outputBuffer.clear()
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
    }

    private fun ensureOutput(bytes: Int) {
        if (outputBuffer.capacity() < bytes) {
            outputBuffer = allocateBuffer(max(bytes, 32768))
        }
    }

    private fun ensureCapacity(frames: Int, bytesPerSample: Int) {
        val neededSamples = frames * 2
        if (frameScratch.size < neededSamples) frameScratch = FloatArray(neededSamples)
        val bedNeeded = frames * inputChannels
        if (bedScratch.size < bedNeeded) bedScratch = FloatArray(bedNeeded)
        ensureOutput(frames * 2 * bytesPerSample)
    }

    fun queueEndOfStream() {
        inputEnded = true
    }

    fun getOutput(): ByteBuffer = outputBuffer

    fun flush() {
        inputEnded = false
        writeIndex = 0
        delayLines.forEach { it.fill(0f) }
        shadowStateL.fill(0f)
        shadowStateR.fill(0f)
        binaural.forEach {
            it.elevationFilterLeft.reset()
            it.elevationFilterRight.reset()
        }
        room.reset()
        limiter.reset()
        hpBands.forEach { it.reset() }
        hpBandsR.forEach { it.reset() }
        bassLp = 0f
        outputBuffer.position(0).limit(0)
    }

    fun reset() {
        active = false
        inputEnded = false
        outputBuffer.position(0).limit(0)
        preparedLayout = null
        preparedHrtf = null
        lastParams = null
        delayLines = emptyArray()
        binaural = emptyArray()
    }

    companion object {
        // Values of androidx.media3.common.C. Kept local so this class never links Media3.
        const val ENCODING_PCM_16BIT = 2
        const val ENCODING_PCM_FLOAT = 4
        private const val MAX_HP_BANDS = 8
        private const val DELAY_LENGTH = 512

        private fun allocateBuffer(bytes: Int): ByteBuffer {
            val buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            buffer.position(0).limit(0)
            return buffer
        }
    }
}
