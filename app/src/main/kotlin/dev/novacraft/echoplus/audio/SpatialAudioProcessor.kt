package dev.novacraft.echoplus.audio

import dev.novacraft.echoplus.data.HeadphoneProfiles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Live signal statistics, one snapshot per audio block. The hook layer logs this as structured
 * telemetry, so the Log tab shows what the stage really does: level before and after, peak,
 * limiter gain reduction, bypass state, latency and dropped frames.
 */
class DspTelemetry {
    @Volatile var sampleRate: Int = 0
    @Volatile var inputChannels: Int = 0
    @Volatile var outputChannels: Int = 0
    @Volatile var encoding: Int = 0
    @Volatile var bufferFrames: Int = 0
    @Volatile var active: Boolean = false
    @Volatile var processing: Boolean = false
    @Volatile var bypassActive: Boolean = false
    @Volatile var limiterEnabled: Boolean = true
    @Volatile var latencyFrames: Int = 0
    @Volatile var limiterLookaheadFrames: Int = 0
    @Volatile var rmsInDb: Float = -120f
    @Volatile var rmsOutDb: Float = -120f
    @Volatile var peakOutDb: Float = -120f
    @Volatile var limiterGrDb: Float = 0f
    @Volatile var blocks: Long = 0L
    @Volatile var droppedFrames: Long = 0L
    /** Measured-HRTF prototype in use ("off" keeps the estimated model). */
    @Volatile var measuredHrtf: String = "off"
    /** True when the packaged native convolver processes the measured FIR. */
    @Volatile var measuredHrtfNative: Boolean = false

    fun line(): String =
        "DSP sr=" + sampleRate + " ch=" + inputChannels + "->" + outputChannels +
            " enc=" + encoding + " frames=" + bufferFrames +
            " active=" + active + " processing=" + processing + " bypass=" + bypassActive +
            " limiter=" + limiterEnabled + " latency=" + latencyFrames +
            " limiter_lookahead=" + limiterLookaheadFrames +
            " measured_hrtf=" + measuredHrtf + " measured_native=" + measuredHrtfNative +
            " rms_in=" + fmt(rmsInDb) + "dBFS rms_out=" + fmt(rmsOutDb) + "dBFS" +
            " peak_out=" + fmt(peakOutDb) + "dBFS limiter_gr=" + fmt(limiterGrDb) + "dB" +
            " xruns=" + droppedFrames + " blocks=" + blocks

    private fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v)
}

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
 * 0.7.0 DSP pass:
 * - Look-ahead limiter (3 ms delay, sliding-maximum look-ahead, 1 ms attack, 120 ms release).
 * - The scalar user gains (upmix, center, LFE, height, bass redirect, output trim, room wet,
 *   headphone blend, output norm) ramp over 10 ms per sample. HRTF profile/strength/distance and
 *   room dimensions are applied at block boundaries.
 * - Turning spatial on crossfades from the dry input to the wet output with an equal-power fade.
 * - The speaker sum is normalized, so 10 virtual speakers no longer drive the limiter all the
 *   time.
 * - The room wet/dry mix is equal-power. Bypass stays a hard gate with no wet math.
 * - Pass-through keeps stereo bit-exact and folds 5.1 / 7.1 down to stereo using the canonical
 *   channel map in [ChannelMaps].
 * - The bass redirect split is a 2-pole 120 Hz low-pass and is added to a discrete LFE channel.
 * - Height speakers are band-limited above 280 Hz and lightly cross-fed.
 * - Structured telemetry in [telemetry]. Latency reports the actual output delay of the current
 *   mode (0 in passthrough, limiter look-ahead while processing).
 *
 * IMPORTANT: this class must not reference Media3 types. It runs inside Echo's process under the
 * framework's module class loader, which cannot see Echo's classes. The hook layer talks to the
 * host `AudioProcessor` interface through a dynamic proxy and passes plain values in and out.
 */
class EchoPlusSpatialProcessor {

    @Volatile var params: SpatialParams = SpatialParams()

    /** Head yaw in degrees, set by the tracking backends. */
    @Volatile var headYawDeg: Float = 0f

    /** Live block statistics for the Log tab. */
    val telemetry = DspTelemetry()

    /** Proxy activity counters so the self-test can prove the stage is called in Echo. */
    @Volatile var hookConfigureCalls: Long = 0L
        private set
    @Volatile var hookQueueInputCalls: Long = 0L
        private set
    @Volatile var hookGetOutputCalls: Long = 0L
        private set
    @Volatile var hookFlushCalls: Long = 0L
        private set
    @Volatile var hookLastInputFormat: String = "none"
        private set

    fun hookActivity(): String =
        "configure=$hookConfigureCalls queueInput=$hookQueueInputCalls getOutput=$hookGetOutputCalls " +
            "flush=$hookFlushCalls lastFormat=$hookLastInputFormat | " + runtimeStatus().summary()

    /**
     * One structured snapshot separating hook health from DSP health. The Home screen and
     * diagnostics must use this instead of inferring "working" from a loaded module.
     */
    fun runtimeStatus(): AudioRuntimeStatus =
        AudioRuntimeStatus.from(
            telemetry = telemetry,
            configureCalls = hookConfigureCalls,
            queueInputCalls = hookQueueInputCalls,
            outputCalls = hookGetOutputCalls,
            spatialEnabled = params.enabled && !params.bypass,
        )

    private var sampleRate = 48000
    private var inputChannels = 2
    private var encoding = ENCODING_PCM_16BIT

    /** True while the host format is usable and the stage takes part in the chain. */
    @Volatile private var active = false

    private var inputEnded = false

    private var outputBuffer: ByteBuffer = allocateBuffer(32768)

    private var decoder = SpeakerDecoder(SpeakerLayout.SURROUND_514, sampleRate)
    private var normDecoder: SpeakerDecoder? = null
    private var binaural: Array<BinauralSpeaker> = emptyArray()
    private var delayLines: Array<FloatArray> = emptyArray()

    /** Right-ear delay lines for the measured-HRTF path (the estimated path shares one line). */
    private var delayLinesR: Array<FloatArray> = emptyArray()
    private var writeIndex = 0

    // Block buffers for the measured-HRTF renderer: per-speaker feed and convolved ear signals.
    private var blockCapacity = 0
    private var speakerBlock: Array<FloatArray> = emptyArray()
    private var earBlockL: Array<FloatArray> = emptyArray()
    private var earBlockR: Array<FloatArray> = emptyArray()

    /** True while at least one speaker renders through a measured-HRTF profile. */
    private var measuredActive = false
    private var shadowStateL: FloatArray = FloatArray(0)
    private var shadowStateR: FloatArray = FloatArray(0)
    private var outputNorm = 1f

    private val room = RoomSimulator()
    private val limiter = OutputLimiter()
    private var hpBands: Array<Biquad> = emptyArray()
    private var hpBandsR: Array<Biquad> = emptyArray()
    private var hpBandCount = 0

    private var frameScratch = FloatArray(0)
    private var bedScratch = FloatArray(0)
    private var speakerScratch = FloatArray(0)
    private var shortScratch = ShortArray(0)
    private val outL = FloatArray(1)
    private val outR = FloatArray(1)
    private var lastParams: SpatialParams? = null
    private var appliedYaw = Float.NaN
    private var preparedLayout: SpeakerLayout? = null
    private var preparedHrtf: String? = null
    private var preparedMeasuredHrtf: String? = null
    private var preparedSampleRate = 0
    private var preparedHrtfEnabled = false
    private var preparedStrength = Float.NaN
    private var preparedDistance = Float.NaN
    private var hpAppliedProfile: String? = null
    private var hpAppliedEnabled: Boolean? = null
    private var hpAppliedRate = 0
    private var roomAppliedSize = Float.NaN
    private var roomAppliedAbsorption = Float.NaN
    private var roomAppliedDiffusion = Float.NaN
    private var roomAppliedEarly = Float.NaN
    private var limiterAppliedCeiling = Float.NaN
    private var roomActive = false
    private var bassCrossover: LinkwitzRileyCrossover? = null

    /** Equal-power dry -> wet fade when spatial rendering turns on. 1 means fully wet. */
    private var wetMix = 0f
    private var wetStep = 1f / 480f
    private var rampSamples = 480

    // Smoothed user controls. Each value moves to its target with a linear 10 ms ramp.
    private val smUpmix = Smoothed(0.6f)
    private val smCenter = Smoothed(0.7f)
    private val smLfe = Smoothed(0.6f)
    private val smHeight = Smoothed(0.45f)
    private val smRedirect = Smoothed(0f)
    private val smTrim = Smoothed(1f)
    private val smWet = Smoothed(0f)
    private val smHp = Smoothed(0f)
    private val smNorm = Smoothed(1f)

    /** True while the host format is supported; the stage answers audio in the chain. */
    fun isActive(): Boolean = active

    /** True when spatial rendering is on and not bypassed. */
    fun isProcessing(): Boolean {
        val p = params
        return active && p.enabled && !p.bypass
    }

    fun isEnded(): Boolean = inputEnded

    /** One line of live DSP telemetry for the log. */
    fun telemetryLine(): String = telemetry.line()

    /** Turns the stage off until the next configure. Used when the host format is unusable. */
    fun disable() {
        active = false
        telemetry.active = false
        telemetry.processing = false
        telemetry.bypassActive = true
    }

    /**
     * Configures the stage from plain values read off the host AudioFormat by reflection.
     * Returns {sampleRate, channelCount, encoding} for the output format.
     */
    fun configure(sampleRateHz: Int, channels: Int, pcmEncoding: Int): IntArray {
        hookConfigureCalls++
        hookLastInputFormat = "${sampleRateHz}Hz/${channels}ch/enc$pcmEncoding"
        sampleRate = sampleRateHz
        inputChannels = channels
        encoding = pcmEncoding
        inputEnded = false

        val t = telemetry
        t.sampleRate = sampleRate
        t.inputChannels = inputChannels
        t.outputChannels = 2
        t.encoding = encoding
        t.bufferFrames = 0
        t.blocks = 0L
        t.droppedFrames = 0L
        t.rmsInDb = -120f
        t.rmsOutDb = -120f
        t.peakOutDb = -120f
        t.limiterGrDb = 0f

        val supportedEncoding =
            encoding == ENCODING_PCM_16BIT || encoding == ENCODING_PCM_FLOAT
        val supportedChannels = ChannelMaps.order(inputChannels) != null
        if (!supportedEncoding || !supportedChannels || sampleRate <= 0) {
            active = false
            preparedLayout = null
            preparedHrtf = null
            preparedMeasuredHrtf = null
            normDecoder = null
            t.active = false
            t.processing = false
            t.bypassActive = true
            t.latencyFrames = 0
            return intArrayOf(sampleRate, inputChannels, encoding)
        }
        active = true
        // The stage always outputs stereo. It stays active even when spatial is off, so the
        // switch, bypass and every slider work live without a new configure().
        prepare(params)
        t.active = true
        t.limiterLookaheadFrames = limiter.lookaheadFrames
        return intArrayOf(sampleRate, 2, encoding)
    }

    private fun prepare(p: SpatialParams) {
        val sr = sampleRate.coerceAtLeast(8000)
        rampSamples = (sr / 100).coerceAtLeast(16)
        wetStep = 1f / rampSamples
        wetMix = 0f
        rebuild(p)
        room.prepare(sr, p.roomSize, p.roomAbsorption, p.diffusion, p.earlyLevel)
        roomAppliedSize = p.roomSize.coerceIn(0f, 1f)
        roomAppliedAbsorption = p.roomAbsorption.coerceIn(0f, 1f)
        roomAppliedDiffusion = p.diffusion.coerceIn(0f, 1f)
        roomAppliedEarly = p.earlyLevel.coerceIn(0f, 2f)
        limiter.enabled = p.limiterEnabled
        limiter.prepare(sr, p.limiterCeilingDb)
        limiterAppliedCeiling = p.limiterCeilingDb
        ensureHeadphoneBands()
        hpAppliedProfile = null
        hpAppliedEnabled = null
        hpAppliedRate = 0
        applyHeadphoneEq(p)
        bassCrossover = LinkwitzRileyCrossover(sr, 120f)
        snapSmoothers(p)
        telemetry.latencyFrames = 0
        telemetry.limiterLookaheadFrames = limiter.lookaheadFrames
        telemetry.limiterEnabled = p.limiterEnabled
        lastParams = p
    }

    /** Builds the per-layout speaker state. Called on configure and when layout/profile changes. */
    private fun rebuild(p: SpatialParams) {
        preparedLayout = p.layout
        preparedHrtf = p.hrtfId
        preparedSampleRate = sampleRate
        preparedHrtfEnabled = p.hrtfEnabled
        val strength = if (p.hrtfEnabled) p.hrtfStrength else 0f
        preparedStrength = strength
        preparedDistance = p.distanceM
        preparedMeasuredHrtf = p.measuredHrtfId
        // Release measured FIR state (and any native handles) of the old speaker set.
        binaural.forEach { it.releaseMeasured() }
        decoder = SpeakerDecoder(p.layout, sampleRate)
        normDecoder = SpeakerDecoder(p.layout, sampleRate)
        appliedYaw = headYawDeg
        binaural =
            Array(p.layout.speakers.size) { i ->
                val sp = p.layout.speakers[i]
                BinauralSpeaker(sp.azimuthDeg, sp.elevationDeg, sp.isLfe, p.distanceM)
            }
        updateBinaural(p, appliedYaw)
        updateOutputNorm()
        delayLines = Array(binaural.size) { FloatArray(DELAY_LENGTH) }
        delayLinesR = Array(binaural.size) { FloatArray(DELAY_LENGTH) }
        shadowStateL = FloatArray(binaural.size)
        shadowStateR = FloatArray(binaural.size)
        writeIndex = 0
    }

    /**
     * Recomputes every speaker's binaural parameters. A measured-HRTF prototype adds the
     * per-speaker ear-filter pass in the render loop; the estimated [HrtfProfiles] model
     * still supplies azimuth, delay, shadow and elevation for both modes.
     */
    private fun updateBinaural(p: SpatialParams, yawDeg: Float) {
        val profile = HrtfProfiles.byId(p.hrtfId)
        val strength = if (p.hrtfEnabled) p.hrtfStrength else 0f
        val measured = if (p.hrtfEnabled) MeasuredHrtfProfiles.byId(p.measuredHrtfId) else null
        // A "sofa:<file>" selection resolves through the files registered in this process.
        val sofaId = if (p.hrtfEnabled && measured == null) SofaHrtf.fileOf(p.measuredHrtfId) else null
        val sofa = sofaId?.let { SofaHrtf.open(it, sampleRate) }
        binaural.forEach { speaker ->
            if (sofa != null) {
                speaker.setMeasuredSofa(sofa, speaker.azimuthDeg - yawDeg, speaker.elevationDeg)
            } else {
                speaker.measuredHrtfProfile = measured
            }
            speaker.update(profile, sampleRate, yawDeg, strength)
        }
        measuredActive = measured != null || sofa != null
        telemetry.measuredHrtf =
            measured?.id ?: if (sofa != null) SofaHrtf.ID_PREFIX + sofaId else "off"
        telemetry.measuredHrtfNative = binaural.any { it.measuredFilter?.usesNative == true }
    }

    /**
     * Gain stage for the virtual speaker sum. Many speakers carry the same mid signal, so a
     * full-scale correlated input can sum to several times full scale. This probe decodes a
     * unit mono signal through the cached probe decoder with neutral slider values and measures
     * the real ear sums. It then scales the stage so a full-scale mid signal lands at about full
     * scale. Slider moves do not change the norm, so one control does not change the level of
     * the others. The probe decoder and scratch array are reused, so this is allocation-free.
     */
    private fun updateOutputNorm() {
        if (binaural.isEmpty()) {
            outputNorm = 1f
            return
        }
        val probe = normDecoder ?: return
        if (speakerScratch.size < binaural.size) speakerScratch = FloatArray(binaural.size)
        probe.reset()
        probe.decode(
            inputL = 1f,
            inputR = 1f,
            inputCenter = 0f,
            inputLfe = 0f,
            inputSurroundL = 0f,
            inputSurroundR = 0f,
            inputBackL = 0f,
            inputBackR = 0f,
            hasCenter = false,
            hasLfe = false,
            hasSurround = false,
            hasBack = false,
            upmix = 0.6f,
            centerGain = 0.7f,
            lfeGain = 0.6f,
            heightGain = 0.45f,
            out = speakerScratch,
        )
        var sumL = 0f
        var sumR = 0f
        for (i in binaural.indices) {
            val feed = abs(speakerScratch[i])
            sumL += feed * binaural[i].gainLeft
            sumR += feed * binaural[i].gainRight
        }
        val peak = max(sumL, sumR)
        outputNorm = if (peak > 1f) 1f / peak else 1f
    }

    private fun ensureHeadphoneBands() {
        if (hpBands.size != MAX_HP_BANDS) {
            hpBands = Array(MAX_HP_BANDS) { Biquad() }
            hpBandsR = Array(MAX_HP_BANDS) { Biquad() }
        }
    }

    private fun applyHeadphoneEq(p: SpatialParams) {
        val bands = HeadphoneProfiles.byId(p.hpProfileId).bands
        val count = if (p.hpEnabled) minOf(bands.size, MAX_HP_BANDS) else 0
        val enabled = p.hpEnabled
        if (hpAppliedProfile == p.hpProfileId &&
            hpAppliedEnabled == enabled &&
            hpAppliedRate == sampleRate
        ) {
            hpBandCount = count
            return
        }
        ensureHeadphoneBands()
        val profileChanged = hpAppliedProfile != p.hpProfileId
        val enabling = hpAppliedEnabled == false && enabled
        hpBandCount = count
        hpAppliedProfile = p.hpProfileId
        hpAppliedEnabled = enabled
        hpAppliedRate = sampleRate
        for (i in 0 until count) {
            val band = bands[i]
            if (profileChanged || enabling) {
                hpBands[i].reset()
                hpBandsR[i].reset()
            }
            // Full-strength coefficients. The strength slider is a smoothed wet/dry blend, so
            // moving it never clicks and the filter state stays warm.
            hpBands[i].setPeaking(band.freqHz, band.gainDb, band.q, sampleRate)
            hpBandsR[i].setPeaking(band.freqHz, band.gainDb, band.q, sampleRate)
        }
    }

    private fun hpTarget(p: SpatialParams): Float =
        if (p.hpEnabled && hpBandCount > 0) p.hpStrength.coerceIn(0f, 1f) else 0f

    private fun roomTarget(p: SpatialParams): Float =
        if (p.roomEnabled) p.roomWet.coerceIn(0f, 1f) else 0f

    private fun snapSmoothers(p: SpatialParams) {
        smUpmix.snap(p.upmix.coerceIn(0f, 1f))
        smCenter.snap(p.centerGain.coerceIn(0f, 1f))
        smLfe.snap(p.lfeGain.coerceIn(0f, 1.2f))
        smHeight.snap(p.heightGain.coerceIn(0f, 1f))
        smRedirect.snap(if (p.bassRedirect) 1f else 0f)
        smTrim.snap(RoomSimulator.dbToLinear(p.outputTrimDb.coerceIn(-24f, 12f)))
        smWet.snap(roomTarget(p))
        smHp.snap(hpTarget(p))
        smNorm.snap(outputNorm)
    }

    private fun setRampTargets(p: SpatialParams) {
        smUpmix.target(p.upmix.coerceIn(0f, 1f), rampSamples)
        smCenter.target(p.centerGain.coerceIn(0f, 1f), rampSamples)
        smLfe.target(p.lfeGain.coerceIn(0f, 1.2f), rampSamples)
        smHeight.target(p.heightGain.coerceIn(0f, 1f), rampSamples)
        smRedirect.target(if (p.bassRedirect) 1f else 0f, rampSamples)
        smTrim.target(RoomSimulator.dbToLinear(p.outputTrimDb.coerceIn(-24f, 12f)), rampSamples)
        smWet.target(roomTarget(p), rampSamples)
        smHp.target(hpTarget(p), rampSamples)
        smNorm.target(outputNorm, rampSamples)
    }

    /** Applies changed parameters. Allocation-free except a rare layout/profile rebuild. */
    private fun applyParams(p: SpatialParams) {
        val strength = if (p.hrtfEnabled) p.hrtfStrength else 0f
        if (preparedLayout != p.layout || preparedHrtf != p.hrtfId || preparedSampleRate != sampleRate) {
            rebuild(p)
        } else if (preparedHrtfEnabled != p.hrtfEnabled ||
            preparedStrength != strength ||
            preparedDistance != p.distanceM ||
            preparedMeasuredHrtf != p.measuredHrtfId
        ) {
            if (preparedMeasuredHrtf != p.measuredHrtfId) {
                // Fade the new ear-filter set in and drop the other mode's right-ear history.
                wetMix = 0f
                delayLinesR.forEach { it.fill(0f) }
            }
            appliedYaw = headYawDeg
            updateBinaural(p, appliedYaw)
            preparedHrtfEnabled = p.hrtfEnabled
            preparedStrength = strength
            preparedDistance = p.distanceM
            preparedMeasuredHrtf = p.measuredHrtfId
            updateOutputNorm()
        }
        applyHeadphoneEq(p)
        limiter.enabled = p.limiterEnabled
        if (limiterAppliedCeiling != p.limiterCeilingDb) {
            limiter.setCeiling(p.limiterCeilingDb)
            limiterAppliedCeiling = p.limiterCeilingDb
        }
        val rs = p.roomSize.coerceIn(0f, 1f)
        val ra = p.roomAbsorption.coerceIn(0f, 1f)
        val rd = p.diffusion.coerceIn(0f, 1f)
        val re = p.earlyLevel.coerceIn(0f, 2f)
        if (roomAppliedSize != rs ||
            roomAppliedAbsorption != ra ||
            roomAppliedDiffusion != rd ||
            roomAppliedEarly != re
        ) {
            room.retune(rs, ra, rd, re)
            roomAppliedSize = rs
            roomAppliedAbsorption = ra
            roomAppliedDiffusion = rd
            roomAppliedEarly = re
        }
        telemetry.limiterEnabled = p.limiterEnabled
    }

    fun queueInput(inputBuffer: ByteBuffer) {
        hookQueueInputCalls++
        val bytesPerSample = if (encoding == ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = bytesPerSample * inputChannels
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) {
            outputBuffer.position(0).limit(0)
            return
        }
        if (!active) {
            // Unsupported format: the host keeps the unchanged format (configure returned the
            // input triple), so hand every byte back unchanged for any channel count/encoding.
            copyRaw(inputBuffer, remaining)
            return
        }
        if (remaining < frameBytes) {
            // An incomplete frame cannot be processed. Drop it, keep the contract.
            telemetry.droppedFrames = telemetry.droppedFrames + 1
            inputBuffer.position(inputBuffer.limit())
            outputBuffer.position(0).limit(0)
            return
        }
        val frames = remaining / frameBytes
        val p = params
        if (!p.enabled || p.bypass) {
            renderPassthrough(inputBuffer, frames, bytesPerSample, true)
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
            appliedYaw = headYawDeg
            updateBinaural(p, appliedYaw)
            updateOutputNorm()
        }
        if (binaural.isEmpty() || delayLines.isEmpty()) return
        if (speakerScratch.size < binaural.size) speakerScratch = FloatArray(binaural.size)
        if (measuredActive) renderMeasured(frames, p) else renderEstimated(frames, p)
    }

    private fun renderEstimated(frames: Int, p: SpatialParams) {
        setRampTargets(p)
        limiter.beginBlock()
        val mask = DELAY_LENGTH - 1
        var inEnergy = 0f
        var outEnergy = 0f
        var peakOut = 0f

        for (i in 0 until frames) {
            val base = i * inputChannels
            var fl = 0f
            var fr = 0f
            var fc = 0f
            var lfe = 0f
            var sl = 0f
            var sr = 0f
            var bl = 0f
            var br = 0f
            var hasCenter = false
            var hasLfe = false
            var hasSurround = false
            var hasBack = false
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
                    // Quad: FL, FR, SL, SR
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    sl = bedScratch[base + 2]
                    sr = bedScratch[base + 3]
                    hasSurround = true
                }
                5 -> {
                    // 5.0: FL, FR, FC, SL, SR
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    sl = bedScratch[base + 3]
                    sr = bedScratch[base + 4]
                    hasCenter = true
                    hasSurround = true
                }
                6 -> {
                    // 5.1: FL, FR, FC, LFE, SL, SR
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    lfe = bedScratch[base + 3]
                    sl = bedScratch[base + 4]
                    sr = bedScratch[base + 5]
                    hasCenter = true
                    hasLfe = true
                    hasSurround = true
                }
                7 -> {
                    // 6.1: FL, FR, FC, LFE, BC, SL, SR
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    lfe = bedScratch[base + 3]
                    val bc = bedScratch[base + 4]
                    sl = bedScratch[base + 5]
                    sr = bedScratch[base + 6]
                    bl = bc
                    br = bc
                    hasCenter = true
                    hasLfe = true
                    hasSurround = true
                    hasBack = true
                }
                else -> {
                    // 7.1: FL, FR, FC, LFE, BL, BR, SL, SR
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    lfe = bedScratch[base + 3]
                    bl = bedScratch[base + 4]
                    br = bedScratch[base + 5]
                    sl = bedScratch[base + 6]
                    sr = bedScratch[base + 7]
                    hasCenter = true
                    hasLfe = true
                    hasSurround = true
                    hasBack = true
                }
            }
            inEnergy += fl * fl + fr * fr

            // Smoothed controls for this frame.
            val upmix = smUpmix.next()
            val centerGain = smCenter.next()
            val lfeGain = smLfe.next()
            val heightGain = smHeight.next()
            val redirect = smRedirect.next()
            val trim = smTrim.next()
            val wet = smWet.next()
            val hpBlend = smHp.next()

            // Complementary bass split for the bass redirect option: a 4th-order
            // Linkwitz-Riley crossover moves the low band into the LFE channel instead of
            // duplicating it, so low-frequency energy is not counted twice.
            val monoIn = (fl + fr) * 0.5f
            var bedL = fl
            var bedR = fr
            var redirectBass = 0f
            val xo = bassCrossover
            if (redirect > 0f && xo != null) {
                xo.process(monoIn)
                redirectBass = xo.low * redirect
                bedL = fl - redirectBass
                bedR = fr - redirectBass
            }
            val lfeIn: Float
            if (hasLfe) {
                // A discrete LFE channel is kept, and bass redirect adds the low-passed bed to it.
                lfeIn = lfe + redirectBass
            } else {
                // Smooth blend: with redirect 0 this equals the old default LFE feed.
                lfeIn = monoIn * 0.35f * upmix + redirectBass
            }

            decoder.decode(
                inputL = bedL,
                inputR = bedR,
                inputCenter = fc,
                inputLfe = lfeIn,
                inputSurroundL = sl,
                inputSurroundR = sr,
                inputBackL = bl,
                inputBackR = br,
                hasCenter = hasCenter,
                hasLfe = true,
                hasSurround = hasSurround,
                hasBack = hasBack,
                upmix = upmix,
                centerGain = centerGain,
                lfeGain = lfeGain,
                heightGain = heightGain,
                out = speakerScratch,
            )

            var accL = 0f
            var accR = 0f
            for (s in binaural.indices) {
                val spk = binaural[s]
                val line = delayLines[s]
                val v = speakerScratch[s]
                line[writeIndex] = v

                val posL = (writeIndex - spk.delayLeft) and mask
                val posR = (writeIndex - spk.delayRight) and mask
                var xl = line[posL]
                var xr = line[posR]

                shadowStateL[s] += (xl - shadowStateL[s]) * 0.35f
                shadowStateR[s] += (xr - shadowStateR[s]) * 0.35f
                xl = xl * (1f - spk.shadowLeft) + shadowStateL[s] * spk.shadowLeft
                xr = xr * (1f - spk.shadowRight) + shadowStateR[s] * spk.shadowRight
                // Pinna elevation cue and speaker gain. A flat elevation filter is skipped.
                val yl = if (spk.elevationActive) spk.elevationFilterLeft.process(xl) * spk.gainLeft else xl * spk.gainLeft
                val yr = if (spk.elevationActive) spk.elevationFilterRight.process(xr) * spk.gainRight else xr * spk.gainRight
                accL += yl
                accR += yr
            }
            writeIndex = (writeIndex + 1) and mask

            val norm = smNorm.next()
            val monoOut = (accL + accR) * 0.5f * norm
            outL[0] = accL * norm
            outR[0] = accR * norm
            room.processFrame(monoOut, wet, p.roomEnabled, outL, outR, 0)
            roomActive = p.roomEnabled

            var yl = outL[0] * trim
            var yr = outR[0] * trim
            if (hpBandCount > 0) {
                var fltL = yl
                var fltR = yr
                for (b in 0 until hpBandCount) {
                    fltL = hpBands[b].process(fltL)
                    fltR = hpBandsR[b].process(fltR)
                }
                if (hpBlend > 0f) {
                    yl += (fltL - yl) * hpBlend
                    yr += (fltR - yr) * hpBlend
                }
            }
            limiter.process(yl, yr, frameScratch, i * 2)

            if (wetMix < 1f) {
                wetMix += wetStep
                if (wetMix > 1f) wetMix = 1f
            }
            val outLf: Float
            val outRf: Float
            if (wetMix < 1f) {
                // Equal-power fade from the dry input to the wet output. Starts at pure dry, so
                // the switch from passthrough does not step.
                val angle = wetMix * (PI * 0.5).toFloat()
                val dryG = cos(angle)
                val wetG = sin(angle)
                outLf = (fl * dryG + frameScratch[i * 2] * wetG).coerceIn(-1f, 1f)
                outRf = (fr * dryG + frameScratch[i * 2 + 1] * wetG).coerceIn(-1f, 1f)
            } else {
                outLf = frameScratch[i * 2].coerceIn(-1f, 1f)
                outRf = frameScratch[i * 2 + 1].coerceIn(-1f, 1f)
            }
            frameScratch[i * 2] = outLf
            frameScratch[i * 2 + 1] = outRf
            outEnergy += outLf * outLf + outRf * outRf
            val pL = abs(outLf)
            val pR = abs(outRf)
            if (pL > peakOut) peakOut = pL
            if (pR > peakOut) peakOut = pR
        }
        limiter.endBlock()
        finishBlock(inEnergy, outEnergy, peakOut, frames, processing = true)
    }

    /**
     * Measured-HRTF renderer. Same decode and same binaural cue stage as [renderEstimated],
     * but each speaker feed first runs through its measured ear filters:
     *
     * 1. decode pass: input channels -> per-speaker feed blocks,
     * 2. convolution pass: per speaker, left/right ear FIR (the native convolver when
     *    packaged, the Kotlin FIR otherwise),
     * 3. cue pass: per ear delay, shadow, elevation, gain, then the unchanged room,
     *    headphone EQ, limiter and dry/wet tail.
     */
    private fun renderMeasured(frames: Int, p: SpatialParams) {
        ensureBlockBuffers(frames)
        setRampTargets(p)
        limiter.beginBlock()
        val mask = DELAY_LENGTH - 1
        var inEnergy = 0f
        var outEnergy = 0f
        var peakOut = 0f

        // 1. Decode pass.
        for (i in 0 until frames) {
            val base = i * inputChannels
            var fl = 0f
            var fr = 0f
            var fc = 0f
            var lfe = 0f
            var sl = 0f
            var sr = 0f
            var bl = 0f
            var br = 0f
            var hasCenter = false
            var hasLfe = false
            var hasSurround = false
            var hasBack = false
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
                6 -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    lfe = bedScratch[base + 3]
                    sl = bedScratch[base + 4]
                    sr = bedScratch[base + 5]
                    hasCenter = true
                    hasLfe = true
                    hasSurround = true
                }
                7 -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    lfe = bedScratch[base + 3]
                    val bc = bedScratch[base + 4]
                    sl = bedScratch[base + 5]
                    sr = bedScratch[base + 6]
                    bl = bc
                    br = bc
                    hasCenter = true
                    hasLfe = true
                    hasSurround = true
                    hasBack = true
                }
                else -> {
                    fl = bedScratch[base]
                    fr = bedScratch[base + 1]
                    fc = bedScratch[base + 2]
                    lfe = bedScratch[base + 3]
                    bl = bedScratch[base + 4]
                    br = bedScratch[base + 5]
                    sl = bedScratch[base + 6]
                    sr = bedScratch[base + 7]
                    hasCenter = true
                    hasLfe = true
                    hasSurround = true
                    hasBack = true
                }
            }
            inEnergy += fl * fl + fr * fr

            val upmix = smUpmix.next()
            val centerGain = smCenter.next()
            val lfeGain = smLfe.next()
            val heightGain = smHeight.next()
            val redirect = smRedirect.next()

            val monoIn = (fl + fr) * 0.5f
            var bedL = fl
            var bedR = fr
            var redirectBass = 0f
            val xo = bassCrossover
            if (redirect > 0f && xo != null) {
                xo.process(monoIn)
                redirectBass = xo.low * redirect
                bedL = fl - redirectBass
                bedR = fr - redirectBass
            }
            val lfeIn = if (hasLfe) lfe + redirectBass else monoIn * 0.35f * upmix + redirectBass

            decoder.decode(
                inputL = bedL,
                inputR = bedR,
                inputCenter = fc,
                inputLfe = lfeIn,
                inputSurroundL = sl,
                inputSurroundR = sr,
                inputBackL = bl,
                inputBackR = br,
                hasCenter = hasCenter,
                hasLfe = true,
                hasSurround = hasSurround,
                hasBack = hasBack,
                upmix = upmix,
                centerGain = centerGain,
                lfeGain = lfeGain,
                heightGain = heightGain,
                out = speakerScratch,
            )
            for (s in binaural.indices) speakerBlock[s][i] = speakerScratch[s]
        }

        // 2. Measured ear-filter pass (one block call per speaker).
        for (s in binaural.indices) {
            val filter = binaural[s].measuredFilter
            if (filter != null) {
                filter.processBlock(speakerBlock[s], frames, earBlockL[s], earBlockR[s])
            } else {
                // Defensive: no FIR state means the dry feed passes unchanged.
                for (i in 0 until frames) {
                    earBlockL[s][i] = speakerBlock[s][i]
                    earBlockR[s][i] = speakerBlock[s][i]
                }
            }
        }

        // 3. Cue and output pass.
        for (i in 0 until frames) {
            var accL = 0f
            var accR = 0f
            for (s in binaural.indices) {
                val spk = binaural[s]
                val lineL = delayLines[s]
                val lineR = delayLinesR[s]
                lineL[writeIndex] = earBlockL[s][i]
                lineR[writeIndex] = earBlockR[s][i]

                val posL = (writeIndex - spk.delayLeft) and mask
                val posR = (writeIndex - spk.delayRight) and mask
                var xl = lineL[posL]
                var xr = lineR[posR]

                shadowStateL[s] += (xl - shadowStateL[s]) * 0.35f
                shadowStateR[s] += (xr - shadowStateR[s]) * 0.35f
                xl = xl * (1f - spk.shadowLeft) + shadowStateL[s] * spk.shadowLeft
                xr = xr * (1f - spk.shadowRight) + shadowStateR[s] * spk.shadowRight
                val yl =
                    if (spk.elevationActive) spk.elevationFilterLeft.process(xl) * spk.gainLeft
                    else xl * spk.gainLeft
                val yr =
                    if (spk.elevationActive) spk.elevationFilterRight.process(xr) * spk.gainRight
                    else xr * spk.gainRight
                accL += yl
                accR += yr
            }
            writeIndex = (writeIndex + 1) and mask

            val norm = smNorm.next()
            val monoOut = (accL + accR) * 0.5f * norm
            outL[0] = accL * norm
            outR[0] = accR * norm
            room.processFrame(monoOut, smWet.next(), p.roomEnabled, outL, outR, 0)
            roomActive = p.roomEnabled

            val trim = smTrim.next()
            var yl = outL[0] * trim
            var yr = outR[0] * trim
            val hpBlend = smHp.next()
            if (hpBandCount > 0) {
                var fltL = yl
                var fltR = yr
                for (b in 0 until hpBandCount) {
                    fltL = hpBands[b].process(fltL)
                    fltR = hpBandsR[b].process(fltR)
                }
                if (hpBlend > 0f) {
                    yl += (fltL - yl) * hpBlend
                    yr += (fltR - yr) * hpBlend
                }
            }
            limiter.process(yl, yr, frameScratch, i * 2)

            if (wetMix < 1f) {
                wetMix += wetStep
                if (wetMix > 1f) wetMix = 1f
            }
            val base = i * inputChannels
            val dryL = bedScratch[base]
            val dryR = if (inputChannels >= 2) bedScratch[base + 1] else dryL
            val outLf: Float
            val outRf: Float
            if (wetMix < 1f) {
                val angle = wetMix * (PI * 0.5).toFloat()
                val dryG = cos(angle)
                val wetG = sin(angle)
                outLf = (dryL * dryG + frameScratch[i * 2] * wetG).coerceIn(-1f, 1f)
                outRf = (dryR * dryG + frameScratch[i * 2 + 1] * wetG).coerceIn(-1f, 1f)
            } else {
                outLf = frameScratch[i * 2].coerceIn(-1f, 1f)
                outRf = frameScratch[i * 2 + 1].coerceIn(-1f, 1f)
            }
            frameScratch[i * 2] = outLf
            frameScratch[i * 2 + 1] = outRf
            outEnergy += outLf * outLf + outRf * outRf
            val pL = abs(outLf)
            val pR = abs(outRf)
            if (pL > peakOut) peakOut = pL
            if (pR > peakOut) peakOut = pR
        }
        limiter.endBlock()
        finishBlock(inEnergy, outEnergy, peakOut, frames, processing = true)
    }

    /** Allocates the measured-render block buffers once per (speaker count, max block size). */
    private fun ensureBlockBuffers(frames: Int) {
        if (blockCapacity >= frames && speakerBlock.size == binaural.size) return
        blockCapacity = frames
        speakerBlock = Array(binaural.size) { FloatArray(frames) }
        earBlockL = Array(binaural.size) { FloatArray(frames) }
        earBlockR = Array(binaural.size) { FloatArray(frames) }
    }

    private fun ensureShortScratch(size: Int) {
        if (shortScratch.size < size) shortScratch = ShortArray(size)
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
            ensureShortScratch(needed)
            sb.position(offset)
            sb.get(shortScratch, 0, needed)
            for (i in 0 until needed) bedScratch[i] = shortScratch[i] / 32768f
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
            val count = frames * 2
            ensureShortScratch(count)
            for (i in 0 until count) {
                val v = (frameScratch[i] * 32767f).coerceIn(-32768f, 32767f)
                shortScratch[i] = v.toInt().toShort()
            }
            val shortBuffer = outputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            shortBuffer.put(shortScratch, 0, count)
        }
        outputBuffer.position(0)
        outputBuffer.limit(bytes)
    }

    /**
     * Passes the input to the output without any wet DSP. Stereo is copied bit for bit (PCM16
     * and float, without rescaling or clamping). Formats with more than two channels are folded
     * down to stereo using the canonical order in [ChannelMaps]: center and surrounds at
     * 0.7071, back surrounds at 0.5, LFE omitted. Mono is duplicated to both stereo sides. The
     * dry input also fills the limiter delay line, so a later switch to spatial starts with
     * full delay-line content.
     */
    private fun renderPassthrough(
        inputBuffer: ByteBuffer,
        frames: Int,
        bytesPerSample: Int,
        bypass: Boolean,
    ) {
        val bytes = frames * 2 * bytesPerSample
        ensureOutput(bytes)
        outputBuffer.clear()
        wetMix = 0f
        if (roomActive) {
            room.reset()
            roomActive = false
        }
        var inEnergy = 0f
        var outEnergy = 0f
        var peakOut = 0f
        val inOrder = inputBuffer.order(ByteOrder.nativeOrder())
        if (encoding == ENCODING_PCM_FLOAT) {
            val inF = inOrder.asFloatBuffer()
            val inOffset = inputBuffer.position() / 4
            val outF = outputBuffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until frames) {
                val base = inOffset + i * inputChannels
                val fl = inF.get(base)
                val fr = if (inputChannels >= 2) inF.get(base + 1) else fl
                var l = fl
                var r = fr
                when (inputChannels) {
                    1, 2 -> Unit
                    3 -> {
                        val c = inF.get(base + 2)
                        l += 0.70710677f * c
                        r += 0.70710677f * c
                    }
                    4 -> {
                        l += 0.70710677f * inF.get(base + 2)
                        r += 0.70710677f * inF.get(base + 3)
                    }
                    5 -> {
                        val c = inF.get(base + 2)
                        l += 0.70710677f * (c + inF.get(base + 3))
                        r += 0.70710677f * (c + inF.get(base + 4))
                    }
                    6 -> {
                        val c = inF.get(base + 2)
                        l += 0.70710677f * (c + inF.get(base + 4))
                        r += 0.70710677f * (c + inF.get(base + 5))
                    }
                    7 -> {
                        val c = inF.get(base + 2)
                        val bc = inF.get(base + 4)
                        l += 0.70710677f * (c + inF.get(base + 5)) + 0.5f * bc
                        r += 0.70710677f * (c + inF.get(base + 6)) + 0.5f * bc
                    }
                    else -> {
                        val c = inF.get(base + 2)
                        l += 0.70710677f * (c + inF.get(base + 6)) + 0.5f * inF.get(base + 4)
                        r += 0.70710677f * (c + inF.get(base + 7)) + 0.5f * inF.get(base + 5)
                    }
                }
                val lo: Float
                val ro: Float
                if (inputChannels == 2) {
                    // Bit-exact stereo copy, including out-of-range float values.
                    lo = fl
                    ro = fr
                } else {
                    lo = l.coerceIn(-1f, 1f)
                    ro = r.coerceIn(-1f, 1f)
                }
                outF.put(lo)
                outF.put(ro)
                pushDry(fl, fr)
                inEnergy += fl * fl + fr * fr
                outEnergy += lo * lo + ro * ro
                val pL = abs(lo)
                val pR = abs(ro)
                if (pL > peakOut) peakOut = pL
                if (pR > peakOut) peakOut = pR
            }
        } else {
            val inS = inOrder.asShortBuffer()
            val inOffset = inputBuffer.position() / 2
            val outS = outputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until frames) {
                val base = inOffset + i * inputChannels
                val flS = inS.get(base)
                val frS = if (inputChannels >= 2) inS.get(base + 1) else flS
                val fl = flS / 32768f
                val fr = frS / 32768f
                var l = fl
                var r = fr
                when (inputChannels) {
                    1, 2 -> Unit
                    3 -> {
                        val c = inS.get(base + 2) / 32768f
                        l += 0.70710677f * c
                        r += 0.70710677f * c
                    }
                    4 -> {
                        l += 0.70710677f * inS.get(base + 2) / 32768f
                        r += 0.70710677f * inS.get(base + 3) / 32768f
                    }
                    5 -> {
                        val c = inS.get(base + 2) / 32768f
                        l += 0.70710677f * (c + inS.get(base + 3) / 32768f)
                        r += 0.70710677f * (c + inS.get(base + 4) / 32768f)
                    }
                    6 -> {
                        val c = inS.get(base + 2) / 32768f
                        l += 0.70710677f * (c + inS.get(base + 4) / 32768f)
                        r += 0.70710677f * (c + inS.get(base + 5) / 32768f)
                    }
                    7 -> {
                        val c = inS.get(base + 2) / 32768f
                        val bc = inS.get(base + 4) / 32768f
                        l += 0.70710677f * (c + inS.get(base + 5) / 32768f) + 0.5f * bc
                        r += 0.70710677f * (c + inS.get(base + 6) / 32768f) + 0.5f * bc
                    }
                    else -> {
                        val c = inS.get(base + 2) / 32768f
                        l += 0.70710677f * (c + inS.get(base + 6) / 32768f) + 0.5f * inS.get(base + 4) / 32768f
                        r += 0.70710677f * (c + inS.get(base + 7) / 32768f) + 0.5f * inS.get(base + 5) / 32768f
                    }
                }
                val loS: Short
                val roS: Short
                if (inputChannels == 2) {
                    // Exact copy for the 2-channel case.
                    loS = flS
                    roS = frS
                } else {
                    loS = (l.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    roS = (r.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                outS.put(loS)
                outS.put(roS)
                pushDry(fl, fr)
                inEnergy += fl * fl + fr * fr
                val lo = loS / 32768f
                val ro = roS / 32768f
                outEnergy += lo * lo + ro * ro
                val pL = abs(lo)
                val pR = abs(ro)
                if (pL > peakOut) peakOut = pL
                if (pR > peakOut) peakOut = pR
            }
        }
        inputBuffer.position(inputBuffer.limit())
        outputBuffer.position(0)
        outputBuffer.limit(bytes)
        finishBlock(inEnergy, outEnergy, peakOut, frames, processing = false, bypass = bypass)
    }

    /** Keeps the limiter delay line warm with dry samples while the stage is bypassed. */
    private fun pushDry(fl: Float, fr: Float) {
        limiter.prime(fl, fr)
    }

    private fun finishBlock(
        inEnergy: Float,
        outEnergy: Float,
        peakOut: Float,
        frames: Int,
        processing: Boolean,
        bypass: Boolean = false,
    ) {
        val n = (frames * 2).coerceAtLeast(1).toFloat()
        val inDb = 20f * log10(sqrt(inEnergy / n).coerceAtLeast(1e-6f))
        val outDb = 20f * log10(sqrt(outEnergy / n).coerceAtLeast(1e-6f))
        val peakDb = 20f * log10(peakOut.coerceAtLeast(1e-6f))
        val t = telemetry
        val first = t.blocks == 0L
        t.rmsInDb = if (first) inDb else t.rmsInDb + (inDb - t.rmsInDb) * 0.35f
        t.rmsOutDb = if (first) outDb else t.rmsOutDb + (outDb - t.rmsOutDb) * 0.35f
        t.peakOutDb = peakDb
        t.limiterGrDb = if (processing) limiter.gainReductionDb else 0f
        t.bufferFrames = frames
        t.processing = processing
        t.bypassActive = bypass
        t.active = active
        t.limiterEnabled = limiter.enabled
        t.latencyFrames = if (processing) limiter.lookaheadFrames else 0
        t.limiterLookaheadFrames = limiter.lookaheadFrames
        t.blocks = t.blocks + 1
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

    fun getOutput(): ByteBuffer {
        hookGetOutputCalls++
        return outputBuffer
    }

    fun flush() {
        hookFlushCalls++
        inputEnded = false
        writeIndex = 0
        delayLines.forEach { it.fill(0f) }
        delayLinesR.forEach { it.fill(0f) }
        shadowStateL.fill(0f)
        shadowStateR.fill(0f)
        binaural.forEach {
            it.elevationFilterLeft.reset()
            it.elevationFilterRight.reset()
            it.resetMeasured()
        }
        room.reset()
        roomActive = false
        limiter.reset()
        wetMix = 0f
        decoder.reset()
        hpBands.forEach { it.reset() }
        hpBandsR.forEach { it.reset() }
        bassCrossover?.reset()
        outputBuffer.position(0).limit(0)
    }

    fun reset() {
        active = false
        inputEnded = false
        outputBuffer.position(0).limit(0)
        preparedLayout = null
        preparedHrtf = null
        preparedSampleRate = 0
        normDecoder = null
        hpAppliedProfile = null
        hpAppliedEnabled = null
        hpAppliedRate = 0
        roomAppliedSize = Float.NaN
        roomAppliedAbsorption = Float.NaN
        roomAppliedDiffusion = Float.NaN
        roomAppliedEarly = Float.NaN
        limiterAppliedCeiling = Float.NaN
        lastParams = null
        delayLines = emptyArray()
        delayLinesR = emptyArray()
        speakerBlock = emptyArray()
        earBlockL = emptyArray()
        earBlockR = emptyArray()
        blockCapacity = 0
        measuredActive = false
        binaural.forEach { it.releaseMeasured() }
        binaural = emptyArray()
        preparedMeasuredHrtf = null
        telemetry.measuredHrtf = "off"
        telemetry.measuredHrtfNative = false
        wetMix = 0f
        outputNorm = 1f
        smNorm.snap(1f)
        limiter.reset()
        room.reset()
        roomActive = false
        decoder.reset()
        hpBands.forEach { it.reset() }
        hpBandsR.forEach { it.reset() }
        telemetry.active = false
        telemetry.processing = false
        telemetry.bypassActive = true
        telemetry.latencyFrames = 0
    }

    /** A scalar control that moves to a new target with a linear ramp over a fixed time. */
    private class Smoothed(initial: Float) {
        private var value = initial
        private var target = initial
        private var step = 0f
        private var remaining = 0

        fun target(newTarget: Float, rampSamples: Int) {
            if (newTarget == target) return
            target = newTarget
            remaining = rampSamples.coerceAtLeast(1)
            step = (newTarget - value) / remaining
        }

        fun snap(newValue: Float) {
            value = newValue
            target = newValue
            step = 0f
            remaining = 0
        }

        fun next(): Float {
            val out = value
            if (remaining > 0) {
                remaining--
                value = if (remaining == 0) target else value + step
            }
            return out
        }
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
