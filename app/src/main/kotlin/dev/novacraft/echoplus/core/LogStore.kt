package dev.novacraft.echoplus.core

import android.content.Context
import dev.novacraft.echoplus.data.PrefsSchema
import java.io.File

/**
 * Dashboard side storage for the log viewer. Two files, both in the module app's private storage:
 *
 * - `echo-music-plus.log`: the latest snapshot sent by the module inside Echo Music.
 * - `dashboard.log`: short notes written by this app (restart, test request, reports).
 *
 * Nothing leaves the phone unless the user copies the text.
 */
object LogStore {
    private const val MODULE_FILE = "echo-music-plus.log"
    private const val APP_FILE = "dashboard.log"
    private const val MAX_BYTES = 256 * 1024
    private const val MAX_APP_LINES = 200

    fun saveModuleLog(context: Context, text: String, process: String?, at: Long) {
        val body =
            buildString {
                if (!process.isNullOrBlank()) appendLine("# process $process")
                append(text.trimEnd())
            }
        if (body.isEmpty()) return
        val file = File(context.filesDir, MODULE_FILE)
        val existing = runCatching { if (file.exists()) file.readText() else "" }.getOrDefault("")
        if (existing == body) return
        runCatching { file.writeText(body.takeLast(MAX_BYTES)) }
        context.getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(PrefsSchema.LOG_UPDATED_AT, if (at > 0) at else System.currentTimeMillis())
            .apply()
    }

    fun moduleLog(context: Context): String =
        runCatching {
                val file = File(context.filesDir, MODULE_FILE)
                if (file.exists()) file.readText() else ""
            }
            .getOrDefault("")

    fun appendLocal(context: Context, line: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
            .format(java.util.Date())
        val file = File(context.filesDir, APP_FILE)
        val lines =
            runCatching { if (file.exists()) file.readLines().toMutableList() else mutableListOf<String>() }
                .getOrDefault(mutableListOf())
        lines.add("$stamp  $line")
        while (lines.size > MAX_APP_LINES) lines.removeAt(0)
        runCatching { file.writeText(lines.joinToString("\n")) }
    }

    fun appLog(context: Context): String =
        runCatching {
                val file = File(context.filesDir, APP_FILE)
                if (file.exists()) file.readText() else ""
            }
            .getOrDefault("")

    fun clear(context: Context) {
        runCatching { File(context.filesDir, MODULE_FILE).delete() }
        runCatching { File(context.filesDir, APP_FILE).delete() }
        context.getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(PrefsSchema.LOG_UPDATED_AT)
            .apply()
    }
}
