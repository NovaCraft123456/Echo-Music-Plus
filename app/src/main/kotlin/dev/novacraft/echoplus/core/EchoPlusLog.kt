package dev.novacraft.echoplus.core

import android.util.Log
import io.github.libxposed.api.XposedModule

/** Logging goes to both logcat and the LSPosed log. Logging never throws. */
object EchoPlusLog {
    const val TAG = "EchoMusicPlus"

    private var module: XposedModule? = null

    fun attach(module: XposedModule?) {
        this.module = module
    }

    fun i(msg: String) {
        Log.i(TAG, msg)
        runCatching { module?.log(Log.INFO, TAG, msg) }
    }

    fun w(msg: String, tr: Throwable? = null) {
        if (tr == null) Log.w(TAG, msg) else Log.w(TAG, msg, tr)
        runCatching { module?.log(Log.WARN, TAG, msg, tr) }
    }

    fun e(msg: String, tr: Throwable? = null) {
        if (tr == null) Log.e(TAG, msg) else Log.e(TAG, msg, tr)
        runCatching { module?.log(Log.ERROR, TAG, msg, tr) }
    }
}
