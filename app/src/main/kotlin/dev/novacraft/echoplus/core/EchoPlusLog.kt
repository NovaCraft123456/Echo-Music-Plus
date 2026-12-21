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

    fun w(msg: String, tr: Throwable? = null) {
        if (tr == null) Log.w(TAG, msg) else Log.w(TAG, msg, tr)
        LogBuffer.add('W', if (tr == null) msg else "$msg (${tr.javaClass.simpleName}: ${tr.message})")
        runCatching { module?.log(Log.WARN, TAG, msg, tr) }
    }

    fun e(msg: String, tr: Throwable? = null) {
        if (tr == null) Log.e(TAG, msg) else Log.e(TAG, msg, tr)
        LogBuffer.add('E', if (tr == null) msg else "$msg (${tr.javaClass.simpleName}: ${tr.message})")
        runCatching { module?.log(Log.ERROR, TAG, msg, tr) }
    }
}
