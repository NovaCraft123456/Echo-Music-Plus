package dev.novacraft.echoplus.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small in-memory copy of the module log, kept inside Echo Music's process.
 *
 * Two platform facts make this necessary:
 * 1. A normal app cannot read another app's logcat without root.
 * 2. The module cannot write the dashboard app's files from Echo's process.
 *
 * So the injected module keeps the last lines here and [dev.novacraft.echoplus.hooks.LogBridge]
 * sends them to the dashboard as a broadcast. Nothing personal is stored, only log text.
 */
object LogBuffer {
    private const val CAPACITY = 300
    private const val MAX_LINE = 400

    private val lines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Changes on every write. The bridge sends a snapshot only when this number moves. */
    @Volatile
    var version: Long = 0
        private set

    @Synchronized
    fun add(level: Char, msg: String) {
        val stamp = timeFormat.format(Date())
        val text = msg.take(MAX_LINE).replace("\n", "\n    ")
        lines.addLast("$stamp $level ${Thread.currentThread().name}: $text")
        while (lines.size > CAPACITY) lines.removeFirst()
        version++
    }

    @Synchronized
    fun snapshot(): String = lines.joinToString("\n")

    @Synchronized
    fun count(): Int = lines.size
}
