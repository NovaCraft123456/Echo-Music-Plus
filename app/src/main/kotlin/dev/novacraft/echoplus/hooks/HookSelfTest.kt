package dev.novacraft.echoplus.hooks

import android.content.Context
import android.content.Intent
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.ModuleSettings
import io.github.libxposed.api.XposedModule

/**
 * Manual self test, started from the dashboard.
 *
 * It writes one report block to logcat and to the framework log, and sends the same text back to
 * the dashboard. The last line is logged at ERROR level on purpose: the manager log shows errors
 * first, so "Test hook" gives a red line you can find quickly in Vector's log.
 */
object HookSelfTest {

    const val ACTION_REPORT = "dev.novacraft.echoplus.HOOK_REPORT"
    const val MODULE_PACKAGE = "dev.novacraft.echoplus"

    fun run(
        module: XposedModule,
        manager: HookManager,
        context: Context?,
        settings: ModuleSettings,
    ): String {
        val report =
            buildString {
                appendLine("EchoPlus hook self-test")
                appendLine("process: ${context?.applicationInfo?.processName ?: "unknown"}")
                appendLine(
                    "framework: ${runCatching { module.frameworkName }.getOrDefault("?")} " +
                        "${runCatching { module.frameworkVersion }.getOrDefault("?")} " +
                        "api ${runCatching { module.getApiVersion() }.getOrDefault(-1)}",
                )
                for ((label, name) in Compat.requiredClasses()) {
                    val found = manager.findClass(name) != null
                    appendLine("class $label: ${if (found) "found" else "NOT FOUND"} ($name)")
                }
                appendLine("audio hook: ${flag(manager.audioHookInstalled)} ctors=${manager.audioChainHooks}")
                appendLine("service hook: ${flag(manager.serviceHookInstalled)}")
                appendLine("navigation hook: ${flag(manager.navHookInstalled)}")
                appendLine("floating bar touch hook: ${flag(manager.touchHookInstalled)}")
                appendLine("player: ${if (manager.player != null) "captured" else "not captured yet"}")
                appendLine("settings: ${if (settings.masterEnabled) "master on" else "master off"}")
                appendLine(
                    "spatial: ${if (settings.spatial.enabled) "on" else "off"}, " +
                        "layout ${settings.spatial.layout.id}, processor active=${manager.processor.isActive()}",
                )
                appendLine(
                    "floating bar bubbles: ${if (settings.bubblesEnabled) "on" else "off"} " +
                        "(${settings.bubbleActions.joinToString(",") { it.id }})",
                )
                manager.classStatus.forEach { (k, v) -> appendLine("$k -> $v") }
                if (manager.hookErrors.isNotEmpty()) {
                    appendLine("errors:")
                    manager.hookErrors.forEach { appendLine("  $it") }
                }
                append("result: ")
                append(
                    if (manager.audioHookInstalled || manager.serviceHookInstalled ||
                        manager.navHookInstalled || manager.touchHookInstalled
                    ) {
                        "at least one hook is live"
                    } else {
                        "no hook is live - check that the module is enabled, that Echo is in scope, " +
                            "and that the process restarted"
                    },
                )
            }

        EchoPlusLog.i("Self-test requested from the dashboard:\n$report")
        EchoPlusLog.e("HOOK TEST ${manager.summary()}")
        send(context, report)
        return report
    }

    private fun flag(value: Boolean): String = if (value) "installed" else "missing"

    private fun send(context: Context?, report: String) {
        val ctx = context ?: currentApplication() ?: return
        runCatching {
            val intent =
                Intent(ACTION_REPORT)
                    .setPackage(MODULE_PACKAGE)
                    .putExtra("report", report)
                    .putExtra("at", System.currentTimeMillis())
            ctx.sendBroadcast(intent)
        }.onFailure { EchoPlusLog.w("Could not send the self-test report", it) }
    }

    private fun currentApplication(): Context? =
        runCatching {
            val cls = Class.forName("android.app.ActivityThread")
            val current = cls.getDeclaredMethod("currentApplication").invoke(null)
            current as? Context
        }.getOrNull()
}
