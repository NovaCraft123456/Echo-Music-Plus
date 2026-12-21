package dev.novacraft.echoplus.hooks

import android.content.Context
import android.content.Intent
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.LogBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sends the module log from Echo Music's process to the dashboard app.
 *
 * The dashboard can only show the log if the module is actually running inside Echo. When the
 * lines never arrive, that is itself the answer: the module did not load, or Echo is not in scope.
 */
object LogBridge {
    const val ACTION_LOG_LINES = "dev.novacraft.echoplus.LOG_LINES"
    const val MODULE_PACKAGE = "dev.novacraft.echoplus"

    private val started = AtomicBoolean(false)

    fun start(contextProvider: () -> Context?) {
        if (!started.compareAndSet(false, true)) return
        Thread(
                {
                    var lastSent = -1L
                    while (true) {
                        try {
                            val version = LogBuffer.version
                            if (version != lastSent) {
                                val ctx = contextProvider() ?: currentApplication()
                                if (ctx != null && send(ctx)) lastSent = version
                            }
                            Thread.sleep(1500)
                        } catch (t: InterruptedException) {
                            break
                        } catch (t: Throwable) {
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
        return runCatching {
                val intent =
                    Intent(ACTION_LOG_LINES)
                        .setPackage(MODULE_PACKAGE)
                        .putExtra("lines", lines)
                        .putExtra("at", System.currentTimeMillis())
                        .putExtra("process", ctx.applicationInfo?.processName ?: ctx.packageName)
                ctx.sendBroadcast(intent)
                true
            }
            .getOrElse {
                EchoPlusLog.w("Could not send the log to the dashboard")
                false
            }
    }

    private fun currentApplication(): Context? =
        runCatching {
            val cls = Class.forName("android.app.ActivityThread")
            cls.getDeclaredMethod("currentApplication").invoke(null) as? Context
        }.getOrNull()
}
