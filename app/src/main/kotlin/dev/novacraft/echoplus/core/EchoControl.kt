package dev.novacraft.echoplus.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import dev.novacraft.echoplus.data.PrefsSchema

/**
 * Starts and restarts Echo Music from the module app.
 *
 * A module cannot stop another app's process without root. This tries root first
 * (`su -c am force-stop`), then only asks the system to kill background processes, which Android
 * ignores for a foreground app. It says exactly which path worked.
 *
 * Running detection: since Android 5, `getRunningAppProcesses` returns only this app's own
 * processes. So an empty list proves nothing. [isRunning] returns `null` ("cannot tell") instead of
 * a false "not open", and [checkRunning] uses root when the user asks for a real answer.
 */
object EchoControl {

    const val TARGET_PACKAGE = "echo.music.iad1tya"

    data class Result(val stopped: Boolean, val launched: Boolean, val message: String)

    /** `running` is null when Android does not let this app see Echo's process. */
    data class RunningCheck(val running: Boolean?, val detail: String)

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(TARGET_PACKAGE, 0) }.isSuccess

    fun versionName(context: Context): String? =
        runCatching { context.packageManager.getPackageInfo(TARGET_PACKAGE, 0).versionName }.getOrNull()

    /** True when Echo is seen running. Null when the check cannot see other apps' processes. */
    fun isRunning(context: Context): Boolean? {
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val processes = runCatching { am.runningAppProcesses }.getOrNull() ?: return null
        return if (
            processes.any {
                it.processName == TARGET_PACKAGE || it.processName.startsWith("$TARGET_PACKAGE:")
            }
        ) {
            true
        } else {
            null
        }
    }

    /**
     * A real answer to "is Echo open". Uses root when it is available. Runs `su`, so call it only
     * from a button, never from a screen refresh: the su prompt would show again and again.
     */
    fun checkRunning(context: Context): RunningCheck {
        if (!isInstalled(context)) return RunningCheck(false, "Echo Music is not installed.")
        val pid = rootPid()
        return when {
            pid == null ->
                RunningCheck(
                    null,
                    "Android does not let this app see other apps' processes, and root was not " +
                        "granted. Open your recents screen to see if Echo is open.",
                )
            pid.isBlank() -> RunningCheck(false, "Root says Echo Music is not running.")
            else -> RunningCheck(true, "Root says Echo Music is running (pid $pid).")
        }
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

    /** Opens the Echo package's launcher activity with only FLAG_ACTIVITY_NEW_TASK. */
    fun showInEcho(context: Context): Boolean {
        val intent =
            context.packageManager.getLaunchIntentForPackage(TARGET_PACKAGE)
                ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
                    "Echo Music was opened again. This app has no root, so it cannot stop the " +
                        "process. If Echo was already open, close it from the recents screen to load " +
                        "the new hooks."
                rootStopped && !launched -> "Echo Music was stopped, but the launcher intent failed."
                else -> "Could not open Echo Music. Try the launcher icon."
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

    /**
     * Returns the pid of Echo when root works, an empty string when root works and Echo is not
     * running, and null when root is not granted.
     */
    private fun rootPid(): String? =
        runCatching {
                val process =
                    ProcessBuilder("su", "-c", "echo EPROOT; pidof $TARGET_PACKAGE")
                        .redirectErrorStream(true)
                        .start()
                val finished = process.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)
                val text = process.inputStream.bufferedReader().readText().trim()
                if (!finished) process.destroy()
                if (!text.contains("EPROOT")) return null
                text.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() && it.all { c -> c.isDigit() } }
                    .orEmpty()
            }
            .getOrNull()

    /** True when the last self-test report is recent, used by the home card. */
    fun reportAgeMs(context: Context): Long {
        val at =
            context.getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(PrefsSchema.HOOK_REPORT_AT, 0L)
        if (at == 0L) return -1
        return System.currentTimeMillis() - at
    }
}
