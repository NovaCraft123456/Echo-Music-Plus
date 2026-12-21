package dev.novacraft.echoplus.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.service.XposedService

/**
 * Copies the dashboard settings into the Xposed framework's remote preferences.
 *
 * The injected module reads the same group with XposedInterface.getRemotePreferences, so the
 * framework delivers each change straight into Echo Music's process. The module app's own
 * ContentProvider is not enough: on Android 11+ Echo Music cannot see the module app's provider
 * unless Echo declares package visibility, so the query inside Echo returns nothing.
 *
 * The remote preference store lives in the framework's database. Only the module app can write
 * it, through the service the framework binds to this app. Everything else stays in this app's
 * own preferences; only `ep_*` keys with plain types are mirrored.
 */
object RemotePrefsBridge {

    private const val TAG = "EchoMusicPlus"
    private const val GROUP = PrefsSchema.PREFS_NAME

    @Volatile private var service: XposedService? = null
    @Volatile private var remote: SharedPreferences? = null
    @Volatile private var local: SharedPreferences? = null
    private var localListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** Short text for the Tools tab. */
    @Volatile var status: String = "framework service not bound yet"
        private set

    /** Called once from Application.onCreate. Registers for every local settings change. */
    fun attach(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(GROUP, Context.MODE_PRIVATE)
        local = prefs
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> publish() }
        // SharedPreferences keeps listeners weakly; keep a strong field reference.
        localListener = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
        publish()
    }

    fun bind(newService: XposedService) {
        service = newService
        remote =
            runCatching { newService.getRemotePreferences(GROUP) }
                .onFailure { t ->
                    status = "bind failed: ${t.javaClass.simpleName}: ${t.message}"
                    Log.w(TAG, "Remote preferences bind failed", t)
                }
                .getOrNull()
        val prefs = remote
        if (prefs != null) {
            status =
                "bound to ${newService.frameworkName} ${newService.frameworkVersion}; " +
                    "${prefs.all.size} keys in framework store"
        }
        Log.i(TAG, "Remote preferences: $status")
        publish()
    }

    fun unbind(deadService: XposedService) {
        if (service === deadService) {
            service = null
            remote = null
            status = "framework service died; settings wait for it to bind again"
        }
    }

    /** Mirrors all `ep_*` local keys to the framework store. Runs on every local change. */
    @Synchronized
    fun publish() {
        val target = remote ?: return
        val source = local ?: return
        val result =
            runCatching {
                val values = LinkedHashMap<String, Any>()
                for ((key, value) in source.all) {
                    if (!key.startsWith("ep_")) continue
                    if (value is Boolean || value is Float || value is Int || value is Long || value is String) {
                        values[key] = value
                    }
                }
                val current = target.all
                val editor = target.edit()
                var changed = false
                for ((key, value) in values) {
                    if (current[key] == value) continue
                    when (value) {
                        is Boolean -> editor.putBoolean(key, value)
                        is Float -> editor.putFloat(key, value)
                        is Int -> editor.putInt(key, value)
                        is Long -> editor.putLong(key, value)
                        is String -> editor.putString(key, value)
                    }
                    changed = true
                }
                for (key in current.keys.toList()) {
                    if (key.startsWith("ep_") && key !in values) {
                        editor.remove(key)
                        changed = true
                    }
                }
                if (changed) editor.apply()
                changed to values.size
            }
        result
            .onSuccess { (changed, count) ->
                status =
                    if (changed) "synced $count keys to the framework store"
                    else "$count keys in sync with the framework store"
            }
            .onFailure { t ->
                status = "sync failed: ${t.javaClass.simpleName}: ${t.message}"
                Log.w(TAG, "Remote preferences sync failed", t)
            }
    }
}
