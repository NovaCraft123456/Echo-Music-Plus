package dev.novacraft.echoplus.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Dashboard side access to the module settings. Writes go to the module app's own
 * SharedPreferences. The injected module reads the same keys through the Xposed API.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)

    val raw: SharedPreferences get() = prefs

    fun getBool(key: String, def: Boolean): Boolean = prefs.getBoolean(key, def)
    fun getFloat(key: String, def: Float): Float = prefs.getFloat(key, def)
    fun getInt(key: String, def: Int): Int = runCatching { prefs.getInt(key, def) }.getOrDefault(def)
    fun getLong(key: String, def: Long): Long = runCatching { prefs.getLong(key, def) }.getOrDefault(def)
    fun getString(key: String, def: String): String = prefs.getString(key, def) ?: def

    fun setBool(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    fun setFloat(key: String, value: Float) = prefs.edit().putFloat(key, value).apply()
    fun setInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()
    fun setLong(key: String, value: Long) = prefs.edit().putLong(key, value).apply()
    fun setString(key: String, value: String) = prefs.edit().putString(key, value).apply()

    /** A flat JSON copy for import/export. Never includes personal data. */
    fun exportJson(): String {
        val obj = org.json.JSONObject()
        for ((k, v) in prefs.all) {
            obj.put(k, v)
        }
        return obj.toString(2)
    }

    fun importJson(json: String): Result<Int> = runCatching {
        val obj = org.json.JSONObject(json)
        val editor = prefs.edit()
        var count = 0
        for (key in obj.keys()) {
            if (!key.startsWith("ep_")) continue
            when (val value = obj.get(key)) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Double -> editor.putFloat(key, value.toFloat())
                is String -> editor.putString(key, value)
                else -> continue
            }
            count++
        }
        editor.apply()
        count
    }

    fun resetAll() {
        prefs.edit().clear().apply()
    }
}
