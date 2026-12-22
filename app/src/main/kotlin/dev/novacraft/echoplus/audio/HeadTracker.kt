package dev.novacraft.echoplus.audio

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Head tracking data source and state.
 *
 * Three back-ends are supported (only one active at a time):
 * 1. PHONE_GYRO  — uses Android SensorManager TYPE_GYROSCOPE / TYPE_ROTATION_VECTOR.
 *    Gives phone rotation relative to start orientation; the best available without
 *    dedicated head-tracker hardware.
 * 2. EXTERNAL_TRACKER — expects a connected LPC/XR tracker or BLE device that
 *    sends azimuth/elevation/roll via a simple protocol (future implementation).
 * 3. DISABLED      — head tracking off; headYawDeg stays at 0.
 *
 * All back-ends feed into the same headYawDeg used by EchoPlusSpatialProcessor
 * and BinauralSpeaker for HRTF binaural cues.
 */
enum class TrackingSource {
    PHONE_GYRO,
    EXTERNAL_TRACKER,
    DISABLED
}

/**
 * Head tracking state shared with the DSP pipeline.
 *
 * This is a data holder; the caller (module main code / hook layer) is responsible
 * for propagating headYawDeg into EchoPlusSpatialProcessor.headYawDeg each frame.
 * The render loop in EchoPlusSpatialProcessor.render() already reads
 * headYawDeg and, if changed by more than 0.5f, updates all BinauralSpeaker instances.
 */
object HeadTrackerState {
    /** Yaw in degrees, relative to the forward-facing orientation. Updated each frame. */
    @Volatile var headYawDeg: Float = 0f

    /** Pitch in degrees, up/down tilt. Updated each frame. */
    @Volatile var headPitchDeg: Float = 0f

    /** Roll in degrees, clockwise rotation around the yaw axis. Updated each frame. */
    @Volatile var headRollDeg: Float = 0f

    /** Current tracking source. Updated when source changes. */
    @Volatile var source: TrackingSource = TrackingSource.DISABLED

    /** Last update timestamp (ns), for motion-to-photon latency estimation. */
    @Volatile var lastUpdateNs: Long = 0L

    /** Motion-to-photon latency estimate, ms. */
    @Volatile var latencyMs: Float = 0f

    /** Human-readable source name, for telemetry/UI. */
    val sourceName: String
        get() = when (source) {
            TrackingSource.PHONE_GYRO -> "Phone Gyro"
            TrackingSource.EXTERNAL_TRACKER -> "External Tracker"
            TrackingSource.DISABLED -> "Disabled"
        }

    /** True when tracking is active and providing data (not DISABLED). */
    val isTrackingActive: Boolean
        get() = source != TrackingSource.DISABLED

    /** Maximum useful yaw range before cues repeat (360 deg normalized). */
    val yawRangeDeg: Int
        get() = 360

    /** Self-test: verify state can update and reset without crashing. */
    fun selfTest(): Boolean {
        try {
            headYawDeg = 0f
            headPitchDeg = 0f
            headRollDeg = 0f
            source = TrackingSource.DISABLED
            lastUpdateNs = 0L
            latencyMs = 0f
            headYawDeg = 45f
            source = TrackingSource.PHONE_GYRO
            headYawDeg = 0f
            source = TrackingSource.DISABLED
            return true
        } catch (_: Exception) {
            return false
        }
    }
}

/**
 * Converts raw sensor values (quaternion or Euler angles) into head tracking state.
 *
 * Phone gyro integration: the rotation vector gives the device's orientation as a
 * quaternion. We convert to Euler angles (yaw/pitch/roll) relative to the initial
 * frame. The yaw component is fed into HeadTrackerState.headYawDeg, which the
 * spatial renderer uses for HRTF binaural cues.
 *
 * In a full implementation with dedicated head-tracker hardware, this function
 * would receive data from the external device via LPC, BLE, or USB.
 *
 * @param yawDeg   New yaw value in degrees (-180..180, relative to start orientation)
 * @param pitchDeg New pitch value in degrees (-90..90, up is positive)
 * @param rollDeg  New roll value in degrees (-180..180, clockwise is positive)
 * @param source   The tracking source providing the data
 */
fun HeadTrackerState.update(yawDeg: Float, pitchDeg: Float, rollDeg: Float, source: TrackingSource) {
    HeadTrackerState.headYawDeg = yawDeg.coerceIn(-180f, 180f)
    HeadTrackerState.headPitchDeg = pitchDeg.coerceIn(-90f, 90f)
    HeadTrackerState.headRollDeg = rollDeg.coerceIn(-180f, 180f)
    HeadTrackerState.source = source
    HeadTrackerState.lastUpdateNs = System.nanoTime()
    // Simple latency estimate: assume ~10 ms from sensor capture to here.
    HeadTrackerState.latencyMs = 10f
}

/** Reset tracking state to neutral, disabled defaults. */
fun HeadTrackerState.reset() {
    HeadTrackerState.headYawDeg = 0f
    HeadTrackerState.headPitchDeg = 0f
    HeadTrackerState.headRollDeg = 0f
    HeadTrackerState.source = TrackingSource.DISABLED
    HeadTrackerState.lastUpdateNs = 0L
    HeadTrackerState.latencyMs = 0f
}

/**
 * Sensor-backed head tracker for the phone and (future) external-tracker modes.
 *
 * The phone mode uses the rotation-vector sensor: the device orientation is
 * converted to an azimuth, and the reported yaw is relative to the orientation
 * captured at [start] or the last [recenter]. The hardware mode requires a
 * dedicated head-tracker sensor (`Sensor.TYPE_HEAD_TRACKER`, API 33+); it stays
 * unavailable on devices without one.
 *
 * This class is optional: when no sensor is present, [available] is false and
 * callers fall back to the fixed, world-locked field. All sensor callbacks are
 * cheap assignments - no allocation in the callback path.
 */
class HeadTracker(context: Context) {
    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    /** Current mode: "off", "phone" or "hardware". */
    @Volatile var activeMode: String = "off"
        private set

    /** Relative yaw in degrees, -180..180. Valid only while [available] and not stale. */
    @Volatile var yawDeg: Float = 0f
        private set

    /** True when a sensor for the active mode is registered. */
    @Volatile var available: Boolean = false
        private set

    @Volatile private var lastEventNs: Long = 0L
    @Volatile private var referenceAzimuthRad: Float = Float.NaN
    private var smoothedYaw: Float = 0f

    private var sensor: Sensor? = null
    private var listener: SensorEventListener? = null

    /** Starts (or switches to) the given mode. Unknown modes behave like "off". */
    fun start(mode: String) {
        if (mode == activeMode && listener != null) return
        stop()
        activeMode = mode
        val sm = sensorManager ?: return
        val chosen = when (mode) {
            "phone" -> sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            "hardware" ->
                if (Build.VERSION.SDK_INT >= 33) {
                    sm.getDefaultSensor(Sensor.TYPE_HEAD_TRACKER)
                } else {
                    null
                }
            else -> null
        } ?: return
        sensor = chosen
        referenceAzimuthRad = Float.NaN
        lastEventNs = 0L
        val l =
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    onSensor(event.values)
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
        listener = l
        available = sm.registerListener(l, chosen, SensorManager.SENSOR_DELAY_GAME)
    }

    /** Stops the sensor and returns to "off". */
    fun stop() {
        val l = listener
        if (l != null) {
            runCatching { sensorManager?.unregisterListener(l) }
        }
        listener = null
        sensor = null
        available = false
        activeMode = "off"
        yawDeg = 0f
        lastEventNs = 0L
        HeadTrackerState.reset()
    }

    /** Uses the current orientation as the new forward reference. */
    fun recenter() {
        referenceAzimuthRad = Float.NaN
        smoothedYaw = 0f
    }

    /** True when no sensor event arrived recently (or ever). */
    fun isStale(): Boolean =
        lastEventNs == 0L || System.nanoTime() - lastEventNs > STALE_NS

    private fun onSensor(values: FloatArray) {
        try {
            val rot = FloatArray(9)
            val orientation = FloatArray(3)
            if (activeMode == "hardware") {
                // Dedicated tracker: values are already yaw/pitch/roll in radians.
                if (values.size < 3) return
                orientation[0] = values[0]
                orientation[1] = values[1]
                orientation[2] = values[2]
            } else {
                SensorManager.getRotationMatrixFromVector(rot, values)
                SensorManager.getOrientation(rot, orientation)
            }
            val azimuth = orientation[0]
            if (referenceAzimuthRad.isNaN()) {
                referenceAzimuthRad = azimuth
            }
            var delta = azimuth - referenceAzimuthRad
            while (delta > PI) delta -= (2 * PI).toFloat()
            while (delta < -PI) delta += (2 * PI).toFloat()
            val rawYaw = delta * 180f / PI.toFloat()
            // Low-pass smoothing keeps the field steady between sensor events;
            // the dead zone removes micro-jitter around the forward direction.
            smoothedYaw += SMOOTHING * (rawYaw - smoothedYaw)
            val yaw = if (abs(smoothedYaw) < DEAD_ZONE_DEG) 0f else smoothedYaw
            yawDeg = yaw
            lastEventNs = System.nanoTime()
            HeadTrackerState.update(
                yaw,
                orientation[1] * 180f / PI.toFloat(),
                orientation[2] * 180f / PI.toFloat(),
                if (activeMode == "hardware") TrackingSource.EXTERNAL_TRACKER else TrackingSource.PHONE_GYRO,
            )
        } catch (_: Throwable) {
            // Sensor data must never crash the host process.
        }
    }

    private companion object {
        const val STALE_NS = 250_000_000L
        /** Exponential smoothing factor for yaw updates (0..1, higher = more responsive). */
        const val SMOOTHING = 0.35f
        /** Yaw values below this magnitude are treated as zero to suppress jitter. */
        const val DEAD_ZONE_DEG = 0.5f
    }
}