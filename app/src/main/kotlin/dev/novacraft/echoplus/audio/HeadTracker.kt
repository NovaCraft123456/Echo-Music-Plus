package dev.novacraft.echoplus.audio

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import dev.novacraft.echoplus.core.EchoPlusLog

/**
 * Head tracking backends.
 *
 * HARDWARE uses Sensor.TYPE_HEAD_TRACKER (API 33+). Only operating systems that expose a head
 * tracker device report that sensor; ordinary earbuds do not. The sample values are treated as a
 * rotation vector, which is what Android documents for head tracker orientation. If the device
 * reports something else the module logs a warning and keeps the untracked, world-locked field.
 *
 * PHONE is experimental: it uses the phone's own rotation vector. A phone in your hand or on a
 * table does not measure your head, so this is off by default and labelled as experimental.
 */
class HeadTracker(private val context: Context) : SensorEventListener {

    @Volatile var yawDeg: Float = 0f
        private set

    @Volatile var available = false
        private set

    @Volatile var activeMode: String = "off"
        private set

    @Volatile var sensorName: String = ""
        private set

    @Volatile var updateHz: Float = 0f
        private set

    /** True when the sensor stopped sending updates; callers then fall back to a fixed field. */
    fun isStale(nowNs: Long = SystemClock.elapsedRealtimeNanos()): Boolean =
        available && (lastEventNs == 0L || nowNs - lastEventNs > STALE_NS)

    private var manager: SensorManager? = null
    private var sensor: Sensor? = null
    private var eventCount = 0
    private var windowStartNs = 0L
    private var baselineYaw: Float? = null
    private var latestYaw: Float = 0f
    @Volatile private var lastEventNs = 0L

    fun start(mode: String) {
        if (mode == activeMode) return
        stop()
        activeMode = mode
        if (mode != "hardware" && mode != "phone") return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        manager = sm
        val target =
            if (mode == "hardware") {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    EchoPlusLog.w("Hardware head tracking needs Android 13 or newer")
                    available = false
                    return
                }
                sm.getDefaultSensor(Sensor.TYPE_HEAD_TRACKER)
            } else {
                sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            }
        if (target == null) {
            available = false
            EchoPlusLog.w("No head tracker or rotation vector sensor for mode \$mode")
            return
        }
        sensor = target
        sensorName = target.name
        available = true
        baselineYaw = null
        lastEventNs = 0L
        eventCount = 0
        windowStartNs = 0L
        sm.registerListener(this, target, SensorManager.SENSOR_DELAY_GAME)
        EchoPlusLog.i("Head tracking started: mode=\$mode sensor=\${target.name}")
    }

    fun stop() {
        manager?.unregisterListener(this)
        manager = null
        sensor = null
        yawDeg = 0f
        lastEventNs = 0L
        available = false
        updateHz = 0f
        activeMode = "off"
    }

    fun recenter() {
        baselineYaw = latestYaw
        yawDeg = 0f
    }

    private fun wrapDeg(v: Float): Float {
        var x = v
        while (x > 180f) x -= 360f
        while (x < -180f) x += 360f
        return x
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        if (values.size < 4) {
            EchoPlusLog.w("Head tracker sensor reported \${values.size} values, expected 4")
            available = false
            return
        }
        val rotation = FloatArray(9)
        @Suppress("DEPRECATION")
        SensorManager.getRotationMatrixFromVector(rotation, values)
        val orientation = FloatArray(3)
        @Suppress("DEPRECATION")
        SensorManager.getOrientation(rotation, orientation)
        val yaw = Math.toDegrees(orientation[0].toDouble()).toFloat()
        latestYaw = yaw
        val base = baselineYaw ?: yaw.also { baselineYaw = it }
        val delta = wrapDeg(yaw - base)
        // Small hand shake inside the dead zone must not move the field.
        val driven = if (kotlin.math.abs(delta) < DEADZONE_DEG) 0f else delta
        // Low-pass the yaw so sensor noise never zippers the HRTF. The ramp wraps at +-180.
        val diff = wrapDeg(driven - yawDeg)
        yawDeg = wrapDeg(yawDeg + diff * SMOOTH)
        lastEventNs = SystemClock.elapsedRealtimeNanos()

        val now = event.timestamp
        eventCount++
        if (windowStartNs == 0L) windowStartNs = now
        val elapsed = now - windowStartNs
        if (elapsed >= 1_000_000_000L) {
            updateHz = eventCount * 1e9f / elapsed
            eventCount = 0
            windowStartNs = now
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        /** Yaw changes below this many degrees are treated as hand shake. */
        private const val DEADZONE_DEG = 1.0f

        /** Part of the remaining yaw error removed per sensor event. */
        private const val SMOOTH = 0.35f

        /** No sensor event for this long means the tracker is gone. */
        private const val STALE_NS = 1_500_000_000L
    }
}
