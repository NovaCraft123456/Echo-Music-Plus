package dev.novacraft.echoplus.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.hooks.HookSelfTest

/**
 * Receives the hook self-test report from Echo Music's process.
 *
 * The Xposed API gives the module read-only remote preferences inside Echo, so a report has to
 * come back another way. An explicit broadcast to this package needs no permission on either side
 * and carries no personal data, only hook names and status.
 */
class HookReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != HookSelfTest.ACTION_REPORT) return
        val report = intent.getStringExtra("report") ?: return
        val at = intent.getLongExtra("at", System.currentTimeMillis())
        context.applicationContext
            .getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PrefsSchema.HOOK_REPORT, report)
            .putLong(PrefsSchema.HOOK_REPORT_AT, at)
            .apply()
    }
}
