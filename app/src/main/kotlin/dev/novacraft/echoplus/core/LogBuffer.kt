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
    private const val CAPACITY = 1500
    private const val MAX_LINE = 1200
    private const val MAX_SNAPSHOT_CHARS = 400_000

    private val lines = ArrayDeque<String>()
    private val timeFormat = java.text.SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** Changes on every write. The bridge sends a snapshot only when this number moves. */
    @Volatile
    var version: Long = 0
        private set

    @Synchronized
    fun add(level: Char, msg: String) {
        val stamp = timeFormat.format(Date())
        val text = msg.take(MAX_LINE).replace("\n", "\n    ")
        lines.addLast("$stamp $level [${Thread.currentThread().name}] $text")
        while (lines.size > CAPACITY) lines.removeFirst()
        version++
    }

    /** Newest lines that fit in a broadcast extra (Android caps binders at 1 MB). */
    @Synchronized
    fun snapshot(): String {
        // Find the oldest line that still fits, then append in chronological order once.
        var total = 0
        var first = lines.size
        for (i in lines.size - 1 downTo 0) {
            val len = lines[i].length + 1
            if (total + len > MAX_SNAPSHOT_CHARS) break
            total += len
            first = i
        }
        if (first >= lines.size) return ""
        val out = StringBuilder(total)
        for (i in first until lines.size) {
            if (i > first) out.append('\n')
            out.append(lines[i])
        }
        return out.toString()
    }

    @Synchronized
    fun count(): Int = lines.size
}
