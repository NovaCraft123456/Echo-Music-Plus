package dev.novacraft.echoplus.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * In-app preview player for the Sound tab.
 *
 * It streams a generated sample through the very same [EchoPlusSpatialProcessor] that is
 * injected into Echo Music, so what you hear here is what the module does to your music. It also
 * feeds the visualizer: a spectrum, left/right peaks and the play position.
 */
object PreviewEngine {

    const val SAMPLE_RATE = TestSignals.SAMPLE_RATE
    private const val CHUNK_FRAMES = 1024
    private const val BYTES_PER_FRAME = 4

    private val processor = EchoPlusSpatialProcessor()
    private val analyzer = SpectrumAnalyzer()

    @Volatile var playing: Boolean = false
        private set
    @Volatile var sample: TestSample = TestSample.MUSIC
        private set
    @Volatile var processed: Boolean = true
        private set
    @Volatile var error: String? = null
        private set
    @Volatile var positionMs: Int = 0
        private set
    @Volatile var totalMs: Int = 0
        private set
    private val zeroSpectrum = FloatArray(SpectrumAnalyzer.BANDS)
    @Volatile private var spectrum: FloatArray = zeroSpectrum
    @Volatile var peakLeft: Float = 0f
        private set
    @Volatile var peakRight: Float = 0f
        private set

    @Volatile private var params: SpatialParams = SpatialParams()
    private val lock = Any()
    private var generation = 0
    private var thread: Thread? = null

    /** Reads the current spectrum snapshot. The array is replaced on each update, read-only. */
    fun spectrum(): FloatArray = spectrum

    fun setParams(p: SpatialParams) {
        params = p
    }

    /** A/B: true renders through the DSP, false plays the dry source. */
    fun setProcessed(value: Boolean) {
        processed = value
    }

    fun selectSample(value: TestSample) {
        synchronized(lock) {
            if (sample == value) return
            sample = value
            if (playing) {
                stopLocked()
                startLocked()
            }
        }
    }

    fun toggle() {
        synchronized(lock) {
            if (playing) stopLocked() else startLocked()
        }
    }

    fun play() {
        synchronized(lock) {
            if (!playing) startLocked()
        }
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    private fun startLocked() {
        generation++
        val gen = generation
        playing = true
        error = null
        positionMs = 0
        totalMs = sample.durationMs
        thread =
            Thread({ runLoop(gen) }, "EchoPlusPreview").apply {
                isDaemon = true
                start()
            }
    }

    private fun stopLocked() {
        generation++
        playing = false
        thread = null
        peakLeft = 0f
        peakRight = 0f
    }

    private fun targetParams(): SpatialParams {
        val p = params
        return if (processed) p.copy(enabled = true, bypass = false) else p.copy(enabled = false, bypass = false)
    }

    private fun runLoop(gen: Int) {
        var track: AudioTrack? = null
        try {
            val pcm = TestSignals.render(sample)
            val outArr = ShortArray(CHUNK_FRAMES * 2)
            val spectrumA = FloatArray(SpectrumAnalyzer.BANDS)
            val spectrumB = FloatArray(SpectrumAnalyzer.BANDS)
            var chunkIndex = 0
            var lastRawParams: SpatialParams? = null
            var lastProcessed: Boolean? = null
            var lastTarget: SpatialParams? = null
            val totalFrames = pcm.size / 2
            val minBuffer =
                AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            val bufferBytes = max(minBuffer, CHUNK_FRAMES * BYTES_PER_FRAME * 4)
            track =
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build(),
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                error = "Audio output could not start (state ${track.state})."
                return
            }
            val input =
                ByteBuffer.allocateDirect(CHUNK_FRAMES * BYTES_PER_FRAME)
                    .order(ByteOrder.nativeOrder())
            val chunk = ShortArray(CHUNK_FRAMES * 2)

            processor.reset()
            processor.configure(SAMPLE_RATE, 2, EchoPlusSpatialProcessor.ENCODING_PCM_16BIT)
            lastRawParams = params
            lastProcessed = processed
            lastTarget = targetParams()
            processor.params = lastTarget
            track.play()

            var posFrames = 0
            while (gen == generation && playing) {
                // Copy the next chunk from the looping source.
                var copied = 0
                while (copied < CHUNK_FRAMES) {
                    val take = min(CHUNK_FRAMES - copied, totalFrames - posFrames)
                    System.arraycopy(pcm, posFrames * 2, chunk, copied * 2, take * 2)
                    copied += take
                    posFrames += take
                    if (posFrames >= totalFrames) posFrames = 0
                }
                val frames = copied

                input.clear()
                input.asShortBuffer().put(chunk, 0, frames * 2)
                input.position(0)
                input.limit(frames * BYTES_PER_FRAME)
                val raw = params
                val processedNow = processed
                if (raw !== lastRawParams || processedNow != lastProcessed || lastTarget == null) {
                    lastRawParams = raw
                    lastProcessed = processedNow
                    lastTarget = targetParams()
                    processor.params = lastTarget
                }
                processor.queueInput(input)

                val out = processor.getOutput()
                val shorts = out.remaining() / 2
                if (shorts <= 0) continue
                val capacity = min(shorts, outArr.size)
                out.order(ByteOrder.nativeOrder()).asShortBuffer().get(outArr, 0, capacity)
                out.position(out.limit())

                // The processor keeps the frame count for stereo PCM16, but never read past
                // the end of the output buffer if a format falls back to a shorter block.
                val outFrames = min(frames, capacity / 2)
                val outShorts = outFrames * 2
                var maxL = 0
                var maxR = 0
                for (i in 0 until outFrames) {
                    val l = abs(outArr[i * 2].toInt())
                    val r = abs(outArr[i * 2 + 1].toInt())
                    if (l > maxL) maxL = l
                    if (r > maxR) maxR = r
                }
                peakLeft = (maxL / 32768f).coerceIn(0f, 1f)
                peakRight = (maxR / 32768f).coerceIn(0f, 1f)

                // Ping-pong two arrays so each published spectrum is stable for a whole chunk
                // while the UI reads it, without allocating a copy every chunk.
                val targetSpectrum = if ((chunkIndex++ and 1) == 0) spectrumA else spectrumB
                analyzer.analyze(outArr, outFrames, targetSpectrum)
                spectrum = targetSpectrum

                var written = 0
                while (written < outShorts && gen == generation && playing) {
                    val n = track.write(outArr, written, outShorts - written)
                    if (n < 0) {
                        error = "Audio write failed ($n)."
                        return
                    }
                    written += n
                }
                positionMs = posFrames * 1000 / SAMPLE_RATE
            }
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
        } finally {
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.release() }
            processor.reset()
            if (gen == generation) {
                playing = false
                peakLeft = 0f
                peakRight = 0f
                spectrum = zeroSpectrum
            }
        }
    }
}
