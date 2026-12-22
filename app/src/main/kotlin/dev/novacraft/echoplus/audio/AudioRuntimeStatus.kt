package dev.novacraft.echoplus.audio

/**
 * Structured runtime status of the audio path, separating *hook* health from
 * *DSP* health. A green hook indicator alone must never imply that spatial
 * processing is working, so the two are reported independently.
 *
 * Built from [DspTelemetry] and the processor's hook counters - one snapshot,
 * no allocation in the render loop.
 */
data class AudioRuntimeStatus(
    /** The processor object exists in Echo's process. */
    val moduleLoaded: Boolean,
    /** configure() was called at least once with a supported format. */
    val processorDiscovered: Boolean,
    /** The processor is attached to a live sink and receiving buffers. */
    val processorAttached: Boolean,
    val configureCalls: Long,
    val queueInputCalls: Long,
    val outputCalls: Long,
    /** The render loop is actually running (not passthrough / bypass). */
    val processingActive: Boolean,
    val spatialEnabled: Boolean,
    val bypassed: Boolean,
    val sampleRate: Int,
    val channels: Int,
    val latencyFrames: Int,
    val limiterReductionDb: Float,
    val error: String?,
) {
    /** Human-readable one-line summary for logs and diagnostics screens. */
    fun summary(): String =
        "module=" + (if (moduleLoaded) "loaded" else "missing") +
            " attached=" + processorAttached +
            " calls(cfg/qin/out)=" + configureCalls + "/" + queueInputCalls + "/" + outputCalls +
            " processing=" + processingActive +
            " spatial=" + spatialEnabled +
            " bypass=" + bypassed +
            " sr=" + sampleRate +
            " ch=" + channels +
            " latency=" + latencyFrames + "f" +
            " limiter_gr=" + limiterReductionDb + "dB" +
            (error?.let { " error=" + it } ?: "")

    companion object {
        /** Maps the existing telemetry and hook counters into one status snapshot. */
        fun from(
            telemetry: DspTelemetry,
            configureCalls: Long,
            queueInputCalls: Long,
            outputCalls: Long,
            spatialEnabled: Boolean,
            error: String? = null,
        ): AudioRuntimeStatus =
            AudioRuntimeStatus(
                moduleLoaded = true,
                processorDiscovered = configureCalls > 0L,
                processorAttached = queueInputCalls > 0L && outputCalls > 0L,
                configureCalls = configureCalls,
                queueInputCalls = queueInputCalls,
                outputCalls = outputCalls,
                processingActive = telemetry.processing,
                spatialEnabled = spatialEnabled,
                bypassed = telemetry.bypassActive,
                sampleRate = telemetry.sampleRate,
                channels = telemetry.inputChannels,
                latencyFrames = telemetry.latencyFrames,
                limiterReductionDb = telemetry.limiterGrDb,
                error = error,
            )
    }
}
