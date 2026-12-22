package dev.novacraft.echoplus.core

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import dev.novacraft.echoplus.audio.SpatialParams
import dev.novacraft.echoplus.audio.SpeakerLayout
import dev.novacraft.echoplus.data.GestureAction
import dev.novacraft.echoplus.data.PrefsSchema
import io.github.libxposed.api.XposedModule

/** Typed snapshot of the module settings, read once per poll. */
data class ModuleSettings(
    val masterEnabled: Boolean = true,
    val gesturesEnabled: Boolean = false,
    val gestureDouble: GestureAction = GestureAction.OFF,
    val gestureTriple: GestureAction = GestureAction.OFF,
    val gestureLongPress: GestureAction = GestureAction.OFF,
    val bubblesEnabled: Boolean = false,
    val bubbleActions: List<GestureAction> = GestureAction.defaults(),
    val bubbleHoldMs: Int = 320,
    val bubbleHaptic: Boolean = true,
    val bubbleStrength: Float = 1f,
    val testRequest: Long = 0L,
    val spatial: SpatialParams = SpatialParams(),
)

/**
 * Reads the dashboard settings inside Echo's process.
 *
 * Precedence is provider-first, per key: the module app's read-only ContentProvider is always
 * the freshest copy when Echo is allowed to query it (cached for 800 ms). Xposed remote
 * preferences, which the framework mirrors from the module app's own store, are the fallback and
 * the effective source on Android 11+ where Echo's package visibility hides the provider. The
 * resolved source and key sets are reported by [describe] and in the self-test log.
 */
class ModuleSettingsReader(
    private val module: XposedModule,
    private val contextProvider: () -> Context?,
) {
    private val remotePrefs: SharedPreferences? =
        runCatching { module.getRemotePreferences(PrefsSchema.PREFS_NAME) }.getOrElse {
            EchoPlusLog.w("Remote preferences unavailable, using the module provider", it)
            null
        }

    /** "remote prefs" or "content provider". Shown in the self-test report. */
    @Volatile var lastSource: String = "not read yet"
        private set

    @Volatile var providerHadContext: Boolean? = null
        private set

    @Volatile var lastTestRequestValue: Long = -1L
        private set

    fun describe(): String =
        buildString {
            append("source=").append(lastSource)
            append(" precedence=provider>remote")
            append(" remotePrefs=").append(if (remotePrefs != null) "available" else "null")
            append(" providerContext=").append(providerHadContext)
            append(" testRequestSeen=").append(lastTestRequestValue)
            append(" providerKeys=").append(providerCache.keys.sorted().joinToString(","))
            if (remotePrefs != null) {
                append(" remoteKeys=").append(runCatching { remotePrefs.all.keys.joinToString(",") }.getOrElse { "error: ${it.message}" })
            }
        }

    @Volatile
    private var providerCache: Map<String, String> = emptyMap()

    private var lastProviderRead = 0L

    fun read(): ModuleSettings {
        // Both sources are copies of the dashboard app's preferences. The provider is read
        // directly from the dashboard process (freshest when visible); the RemotePrefsBridge
        // mirrors every ep_* key into the framework store, which is what works on Android 11+
        // when the provider query is hidden. Use the provider per key, then remote prefs.
        val provider = providerValues()
        val hasProvider = provider.isNotEmpty()
        val remoteKeys =
            remotePrefs?.let { runCatching { it.all.keys }.getOrNull() } ?: emptySet<String>()
        val hasRemote = remoteKeys.any { it.startsWith("ep_") }
        lastSource =
            when {
                hasProvider && hasRemote -> "content provider + remote prefs"
                hasProvider -> "content provider"
                hasRemote -> "remote prefs"
                remotePrefs != null -> "content provider empty; remote prefs empty"
                else -> "content provider (no values yet)"
            }

        fun bool(key: String, def: Boolean): Boolean =
            provider[key]?.let { it == "1" || it == "true" }
                ?: remotePrefs?.let { runCatching { it.getBoolean(key, def) }.getOrDefault(def) }
                ?: def

        fun float(key: String, def: Float): Float =
            provider[key]?.toFloatOrNull()
                ?: remotePrefs?.let { runCatching { it.getFloat(key, def) }.getOrDefault(def) }
                ?: def

        fun int(key: String, def: Int): Int =
            provider[key]?.toIntOrNull()
                ?: remotePrefs?.let { runCatching { it.getInt(key, def) }.getOrDefault(def) }
                ?: def

        fun long(key: String, def: Long): Long =
            provider[key]?.toLongOrNull()
                ?: remotePrefs?.let { runCatching { it.getLong(key, def) }.getOrElse { def } }
                ?: def

        fun str(key: String, def: String): String =
            provider[key]
                ?: remotePrefs?.let { runCatching { it.getString(key, def) }.getOrDefault(def) }
                ?: def

        val spatial =
            SpatialParams(
                enabled = bool(PrefsSchema.SPATIAL_ENABLED, false),
                bypass = bool(PrefsSchema.SPATIAL_BYPASS, false),
                layout = SpeakerLayout.from(str(PrefsSchema.LAYOUT, "5.1.4")),
                hrtfId = str(PrefsSchema.HRTF_PROFILE, "neutral"),
                hrtfEnabled = bool(PrefsSchema.HRTF_ENABLED, true),
                hrtfStrength = float(PrefsSchema.HRTF_STRENGTH, 1f),
                distanceM = float(PrefsSchema.DISTANCE_M, 2.4f),
                upmix = float(PrefsSchema.UPMIX_STRENGTH, 0.6f),
                centerGain = float(PrefsSchema.CENTER_GAIN, 0.7f),
                lfeGain = float(PrefsSchema.LFE_GAIN, 0.6f),
                heightGain = float(PrefsSchema.HEIGHT_DERIVE, 0.45f),
                bassRedirect = bool(PrefsSchema.BASS_REDIRECT, false),
                roomEnabled = bool(PrefsSchema.ROOM_ENABLED, false),
                roomSize = float(PrefsSchema.ROOM_SIZE, 0.5f),
                roomAbsorption = float(PrefsSchema.ROOM_ABSORPTION, 0.4f),
                roomWet = float(PrefsSchema.ROOM_WET, 0.18f),
                diffusion = float(PrefsSchema.DIFFUSION, 0.5f),
                earlyLevel = float(PrefsSchema.EARLY_LEVEL, 1f),
                hpProfileId = str(PrefsSchema.HP_PROFILE, "none"),
                hpStrength = float(PrefsSchema.HP_STRENGTH, 0.5f),
                hpEnabled = bool(PrefsSchema.HP_ENABLED, false),
                limiterEnabled = bool(PrefsSchema.LIMITER_ENABLED, true),
                limiterCeilingDb = float(PrefsSchema.LIMITER_CEILING_DB, -1f),
                outputTrimDb = float(PrefsSchema.OUTPUT_TRIM_DB, 0f),
                tracking = str(PrefsSchema.TRACKING, "off"),
            )

        val result = ModuleSettings(
            masterEnabled = bool(PrefsSchema.MASTER_ENABLED, true),
            gesturesEnabled = bool(PrefsSchema.GESTURES_ENABLED, false),
            gestureDouble = GestureAction.from(str(PrefsSchema.GESTURE_DOUBLE, "off")),
            gestureTriple = GestureAction.from(str(PrefsSchema.GESTURE_TRIPLE, "off")),
            gestureLongPress = GestureAction.from(str(PrefsSchema.GESTURE_LONG_PRESS, "off")),
            bubblesEnabled = bool(PrefsSchema.BUBBLES_ENABLED, false),
            bubbleActions =
                GestureAction.fromIds(str(PrefsSchema.BUBBLE_ACTIONS, PrefsSchema.DEFAULT_BUBBLES)),
            bubbleHoldMs = int(PrefsSchema.BUBBLE_HOLD_MS, 320).coerceIn(200, 900),
            bubbleHaptic = bool(PrefsSchema.BUBBLE_HAPTIC, true),
            bubbleStrength = float(PrefsSchema.BUBBLE_STRENGTH, 1f).coerceIn(0.7f, 1.4f),
            testRequest = long(PrefsSchema.TEST_REQUEST, 0L),
            spatial = spatial,
        )
        lastTestRequestValue = result.testRequest
        return result
    }

    private fun providerValues(): Map<String, String> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastProviderRead < 800) return providerCache
        lastProviderRead = now
        val ctx = contextProvider()
        providerHadContext = ctx != null
        if (ctx == null) return providerCache
        val uri = Uri.parse("content://dev.novacraft.echoplus.settings")
        val map = HashMap<String, String>()
        var ok = false
        runCatching {
            ctx.contentResolver.query(uri, arrayOf("key", "value"), null, null, null)?.use { c ->
                // Read by column name: the provider returns key, type, value whatever the order.
                val keyCol = c.getColumnIndex("key")
                val valueCol = c.getColumnIndex("value")
                if (keyCol >= 0 && valueCol >= 0) {
                    ok = true
                    if (c.moveToFirst()) {
                        do {
                            map[c.getString(keyCol)] = c.getString(valueCol) ?: ""
                        } while (c.moveToNext())
                    }
                }
            }
        }.onFailure { EchoPlusLog.w("Settings provider read failed", it) }
        if (ok) providerCache = map
        return providerCache
    }
}
