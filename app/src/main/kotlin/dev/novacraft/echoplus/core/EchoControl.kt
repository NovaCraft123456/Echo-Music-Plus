package dev.novacraft.echoplus.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import dev.novacraft.echoplus.data.PrefsSchema

/**
 * Starts and restarts Echo Music from the module app.
 *
 * A module cannot stop another app's process without root. This tries the root path first and
 * says exactly which path worked. Without root, Android ignores a force stop from another app,
 * so the message says the process was not killed.
 */
object EchoControl {

    const val TARGET_PACKAGE = "echo.music.iad1tya"

    data class Result(val stopped: Boolean, val launched: Boolean, val message: String)

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(TARGET_PACKAGE, 0) }.isSuccess

    fun versionName(context: Context): String? =
        runCatching { context.packageManager.getPackageInfo(TARGET_PACKAGE, 0).versionName }.getOrNull()

    fun isRunning(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        return runCatching { am.runningAppProcesses?.any { it.processName.startsWith(TARGET_PACKAGE) } == true }
            .getOrDefault(false)
    }

    fun launch(context: Context): Boolean {
        val intent =
            context.packageManager.getLaunchIntentForPackage(TARGET_PACKAGE)
                ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
                context.startActivity(intent)
                true
            }
            .getOrDefault(false)
    }

    fun restart(context: Context): Result {
        if (!isInstalled(context)) {
            return Result(false, false, "Echo Music is not installed.")
        }
        val rootStopped = forceStopWithRoot()
        if (!rootStopped) {
            // Best effort without root. Android ignores this for a foreground app.
            runCatching {
                context.getSystemService(ActivityManager::class.java)
                    ?.killBackgroundProcesses(TARGET_PACKAGE)
            }
        }
        Thread.sleep(700)
        val launched = launch(context)
        val message =
            when {
                rootStopped && launched -> "Echo Music was stopped with root and started again."
                !rootStopped && launched ->
                    "Root was not available, so the process was not killed. Echo Music was opened " +
                        "again; close it from recents to load the new settings."
                rootStopped && !launched -> "Echo Music was stopped, but the launcher intent failed."
                else -> "Could not restart Echo Music. Grant root, or close Echo by hand."
            }
        return Result(rootStopped, launched, message)
    }

    private fun forceStopWithRoot(): Boolean {
        val commands =
            listOf(
                arrayOf("su", "-c", "am force-stop $TARGET_PACKAGE"),
                arrayOf("su", "-c", "killall $TARGET_PACKAGE"),
            )
        for (cmd in commands) {
            val ok =
                runCatching {
                        val process = ProcessBuilder(*cmd).redirectErrorStream(true).start()
                        val finished = process.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)
                        val code = if (finished) process.exitValue() else -1
                        if (!finished) process.destroy()
                        code == 0
                    }
                    .getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    /** Age of the last hook report, or -1 when there is none. */
    fun reportAgeMs(context: Context): Long {
        val at =
            context.getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(PrefsSchema.HOOK_REPORT_AT, 0L)
        if (at == 0L) return -1
        return System.currentTimeMillis() - at
    }
}
