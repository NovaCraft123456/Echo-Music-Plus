package dev.novacraft.echoplus.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.LogStore
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.hooks.HookSelfTest
import dev.novacraft.echoplus.hooks.LogBridge

/**
 * Receives data from Echo Music's process.
 *
 * The Xposed API gives the module read-only remote preferences inside Echo, so both the log and
 * the self-test report come back as explicit broadcasts to this package. They carry text only:
 * hook names, class names and log lines. No personal data.
 */
class HookReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        when (intent.action) {
            HookSelfTest.ACTION_REPORT -> {
                val report = intent.getStringExtra("report") ?: return
                val at = intent.getLongExtra("at", System.currentTimeMillis())
                appContext
                    .getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(PrefsSchema.HOOK_REPORT, report)
                    .putLong(PrefsSchema.HOOK_REPORT_AT, at)
                    .apply()
                LogStore.appendLocal(appContext, "Hook report received from Echo Music.")
            }

            LogBridge.ACTION_LOG_LINES -> {
                val lines = intent.getStringExtra("lines") ?: return
                val at = intent.getLongExtra("at", System.currentTimeMillis())
                val process = intent.getStringExtra("process")
                // Only Echo Music's process may replace the module log.
                if (process != Compat.TARGET_PACKAGE) return
                val pending = goAsync()
                Thread(
                        {
                            try {
                                LogStore.saveModuleLog(appContext, lines, process, at)
                            } finally {
                                pending.finish()
                            }
                        },
                        "EchoPlusLogSave",
                    )
                    .apply { isDaemon = true }
                    .start()
            }
        }
    }
}
