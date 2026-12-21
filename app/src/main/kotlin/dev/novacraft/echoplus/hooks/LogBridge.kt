package dev.novacraft.echoplus.hooks

import android.content.Context
import android.content.Intent
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.LogBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sends the module log from Echo Music's process to the dashboard app.
 *
 * The dashboard can only show the log if the module is actually running inside Echo. When the
 * lines never arrive, that is itself the answer: the module did not load, or Echo is not in scope.
 *
 * Delivery rules:
 * - The intent names the receiver explicitly ([RECEIVER]) AND matches its intent filter. A
 *   package-only intent with an action that the manifest does not declare is dropped silently by
 *   Android - that was the reason v0.3.0 logs never reached the app.
 * - Bridge status is kept out of [LogBuffer] on purpose. Writing "sent N lines" into the buffer
 *   would change its version and trigger another send, forever. Bridge notes go to logcat and to
 *   [status], which the self-test report includes.
 */
object LogBridge {
    const val ACTION_LOG_LINES = "dev.novacraft.echoplus.LOG_LINES"
    const val MODULE_PACKAGE = "dev.novacraft.echoplus"
    const val RECEIVER = "dev.novacraft.echoplus.receiver.HookReportReceiver"

    private val started = AtomicBoolean(false)
    private val notes = java.util.ArrayDeque<String>()

    @Volatile var status: String = "bridge not started"
        private set

    private fun note(text: String) {
        val line = "${android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())} $text"
        synchronized(notes) {
            notes.addLast(line)
            while (notes.size > 30) notes.removeFirst()
        }
        status = text
        EchoPlusLog.cat('I', "LogBridge: $text")
    }

    fun notesText(): String = synchronized(notes) { notes.joinToString(" | ") }

    fun start(contextProvider: () -> Context?) {
        if (!started.compareAndSet(false, true)) return
        status = "bridge thread started, waiting for a Context"
        Thread(
                {
                    var lastSent = -1L
                    var lastWaitNote = ""
                    while (true) {
                        try {
                            val version = LogBuffer.version
                            if (version != lastSent) {
                                val ctx = contextProvider() ?: currentApplication()
                                if (ctx == null) {
                                    if (lastWaitNote != "noContext") {
                                        lastWaitNote = "noContext"
                                        note("no Context yet; ${LogBuffer.count()} lines waiting")
                                    }
                                } else {
                                    lastWaitNote = ""
                                    if (send(ctx)) {
                                        lastSent = version
                                        note("sent ${LogBuffer.count()} buffered lines to $MODULE_PACKAGE")
                                    }
                                }
                            }
                            Thread.sleep(1500)
                        } catch (t: InterruptedException) {
                            break
                        } catch (t: Throwable) {
                            EchoPlusLog.cat('W', "LogBridge loop error: ${t.javaClass.name}: ${t.message}")
                            runCatching { Thread.sleep(3000) }
                        }
                    }
                },
                "EchoPlusLogBridge",
            )
            .apply { isDaemon = true }
            .start()
    }

    private fun send(ctx: Context): Boolean {
        val lines = LogBuffer.snapshot()
        if (lines.isEmpty()) return true
        val process = ctx.applicationInfo?.processName ?: ctx.packageName
        if (process != Compat.TARGET_PACKAGE) {
            // Never replace Echo Music's log with lines from the module app or another process.
            val idle = "idle outside Echo Music ($process)"
            if (status != idle) {
                status = idle
                EchoPlusLog.cat('I', "LogBridge: $idle")
            }
            return true
        }
        return runCatching {
                val intent =
                    Intent(ACTION_LOG_LINES)
                        .setClassName(MODULE_PACKAGE, RECEIVER)
                        .putExtra("lines", lines)
                        .putExtra("at", System.currentTimeMillis())
                        .putExtra("process", process)
                ctx.sendBroadcast(intent)
                true
            }
            .getOrElse {
                note("sendBroadcast failed: ${EchoPlusLog.throwableText(it)}")
                false
            }
    }

    private fun currentApplication(): Context? =
        runCatching {
            val cls = Class.forName("android.app.ActivityThread")
            cls.getDeclaredMethod("currentApplication").invoke(null) as? Context
        }.getOrNull()
}
