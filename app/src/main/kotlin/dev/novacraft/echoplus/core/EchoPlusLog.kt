package dev.novacraft.echoplus.core

import android.util.Log
import io.github.libxposed.api.XposedModule

/**
 * Logging goes to logcat, the manager log, and the in-memory [LogBuffer] that the dashboard shows.
 * The module never throws from a log call.
 */
object EchoPlusLog {
    const val TAG = "EchoMusicPlus"

    private var module: XposedModule? = null

    fun attach(module: XposedModule?) {
        this.module = module
    }

    fun i(msg: String) {
        Log.i(TAG, msg)
        LogBuffer.add('I', msg)
        runCatching { module?.log(Log.INFO, TAG, msg) }
    }

    /** Debug detail such as matched class and method names. Logcat and framework log only. */
    fun d(msg: String) {
        runCatching { Log.d(TAG, msg) }
        runCatching { module?.log(Log.DEBUG, TAG, msg) }
    }

    fun w(msg: String, tr: Throwable? = null) {
        if (tr == null) Log.w(TAG, msg) else Log.w(TAG, msg, tr)
        LogBuffer.add('W', if (tr == null) msg else "$msg (${throwableText(tr)})")
        runCatching { module?.log(Log.WARN, TAG, msg, tr) }
    }

    fun e(msg: String, tr: Throwable? = null) {
        if (tr == null) Log.e(TAG, msg) else Log.e(TAG, msg, tr)
        LogBuffer.add('E', if (tr == null) msg else "$msg (${throwableText(tr)})")
        runCatching { module?.log(Log.ERROR, TAG, msg, tr) }
    }

    /** Full class name, message, cause chain and first stack frames, on one log line. */
    fun throwableText(tr: Throwable): String {
        val frames = tr.stackTrace.take(8).joinToString(" <-") { "${it.className}.${it.methodName}:${it.lineNumber}" }
        val cause = tr.cause?.let { " cause=${it.javaClass.name}: ${it.message}" } ?: ""
        return "${tr.javaClass.name}: ${tr.message}$cause at $frames"
    }

    /** Never throws. Logs to logcat only, for callers that must not touch LogBuffer. */
    fun cat(level: Char, msg: String) {
        runCatching {
            when (level) {
                'E' -> Log.e(TAG, msg)
                'W' -> Log.w(TAG, msg)
                else -> Log.i(TAG, msg)
            }
        }
    }
}
