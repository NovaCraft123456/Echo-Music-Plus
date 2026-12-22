package dev.novacraft.echoplus.hooks

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import dev.novacraft.echoplus.BuildConfig
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.ModuleSettings
import dev.novacraft.echoplus.core.ModuleSettingsReader
import io.github.libxposed.api.XposedModule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manual self test, started from the dashboard.
 *
 * It writes one detailed report block to logcat and to the framework log, and sends the same text
 * to the dashboard. The last line is logged at ERROR level on purpose: the manager log shows
 * errors first, so "Test hook" gives a red line you can find quickly in Vector's log.
 *
 * If Echo's Context is not available yet when the request is seen, the report is kept and sent
 * again on the next poll. v0.3.0 dropped the report in that case.
 */
object HookSelfTest {

    const val ACTION_REPORT = "dev.novacraft.echoplus.HOOK_REPORT"
    const val MODULE_PACKAGE = "dev.novacraft.echoplus"
    const val RECEIVER = "dev.novacraft.echoplus.receiver.HookReportReceiver"

    @Volatile private var pendingReport: String? = null
    @Volatile private var pendingSince = 0L
    @Volatile var lastDelivery: String = "no report requested yet"
        private set

    fun run(
        module: XposedModule,
        manager: HookManager,
        context: Context?,
        settingsReader: ModuleSettingsReader,
        settings: ModuleSettings,
    ): String {
        val report = build(module, manager, context, settingsReader, settings)
        pendingReport = report
        pendingSince = System.currentTimeMillis()
        EchoPlusLog.i("Self-test requested from the dashboard:\n$report")
        EchoPlusLog.e("HOOK TEST ${manager.summary()}")
        deliver(manager)
        return report
    }

    /** Called on the module poll loop. Sends a report that was waiting for a Context. */
    fun deliver(manager: HookManager) {
        val report = pendingReport ?: return
        val ctx = manager.hostContext ?: currentApplication()
        if (ctx == null) {
            if (lastDelivery != "waiting for Echo Context") {
                lastDelivery = "waiting for Echo Context"
                EchoPlusLog.cat('W', "Self-test report is waiting for a Context")
            }
            return
        }
        val ok = send(ctx, report)
        if (ok) {
            val waited = System.currentTimeMillis() - pendingSince
            lastDelivery = "sent to $MODULE_PACKAGE after ${waited}ms"
            pendingReport = null
            EchoPlusLog.cat('I', "Self-test report: $lastDelivery")
        } else if (!lastDelivery.startsWith("send failed")) {
            lastDelivery = "send failed (see logcat)"
        }
    }

    private fun build(
        module: XposedModule,
        manager: HookManager,
        context: Context?,
        settingsReader: ModuleSettingsReader,
        settings: ModuleSettings,
    ): String {
        val app = context ?: currentApplication()
        val echoVersion =
            runCatching {
                    app?.packageManager?.getPackageInfo(Compat.TARGET_PACKAGE, 0)?.versionName
                }
                .getOrNull()
        val processName =
            runCatching { app?.applicationInfo?.processName }.getOrNull()
                ?: runCatching { Class.forName("android.app.ActivityThread").getMethod("currentProcessName").invoke(null) as? String }.getOrNull()
                ?: "unknown"
        val echoLoader =
            manager.serviceClassName
                ?.let { manager.findClass(it)?.classLoader }
                ?: runCatching { Class.forName(Compat.MUSIC_SERVICE).classLoader }.getOrNull()
        return buildString {
            appendLine("EchoPlus hook self-test")
            appendLine(
                "time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())}",
            )
            appendLine("module: ${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("process: $processName pid=${Process.myPid()} uid=${Process.myUid()}")
            appendLine("android: ${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine(
                "framework: name=${runCatching { module.frameworkName }.getOrDefault("?")} " +
                    "version=${runCatching { module.frameworkVersion }.getOrDefault("?")} " +
                    "versionCode=${runCatching { module.frameworkVersionCode }.getOrDefault(-1L)} " +
                    "api=${runCatching { module.getApiVersion() }.getOrDefault(-1)}",
            )
            appendLine("echo: package=${Compat.TARGET_PACKAGE} version=${echoVersion ?: "unknown"} supported=${Compat.isSupportedVersion(echoVersion)}")
            appendLine("context: ${if (app != null) "captured (${app.javaClass.name})" else "NONE"}")
            appendLine("echoLoader (from MusicService): ${manager.describeLoader(echoLoader)}")
            appendLine("settingsReader: ${settingsReader.describe()}")
            appendLine("settings: master=${settings.masterEnabled} spatial=${settings.spatial.enabled}/${settings.spatial.layout.id} bypass=${settings.spatial.bypass} gestures=${settings.gesturesEnabled}")
            appendLine("processor: active=${manager.processor.isActive()} processing=${manager.processor.isProcessing()}")
            appendLine(manager.processor.telemetryLine())
            appendLine("player: ${manager.player?.let { "captured (impl=${it.javaClass.name}, from=${manager.playerSource})" } ?: "not captured yet"}")
            appendLine("classes (looked up fresh):")
            for ((label, name) in Compat.requiredClasses()) {
                val found = manager.findClass(name, true)
                appendLine("  $label: ${if (found != null) "found, loader=${manager.describeLoader(found.classLoader)}" else "NOT FOUND"} ($name)")
            }
            appendLine("hooks:")
            appendLine("  audio chain: ${flag(manager.audioHookInstalled)} hookPoints=${manager.audioChainHooks} insertedOurProxy=${manager.audioProcessorInserted} attach=${manager.audioAttachStatus}")
            appendLine("  proxy activity: ${manager.processor.hookActivity()}")
            appendLine("  context: ${flag(manager.contextHookInstalled)} captured=${manager.hostContext != null}")
            appendLine("  service: ${flag(manager.serviceHookInstalled)} class=${manager.serviceClassName ?: "none"}")
            appendLine("  player capture hook: ${flag(manager.playerHookInstalled)} source=${manager.playerSource}")
            appendLine(
                "  gesture touch zone: ${flag(manager.gestureHookInstalled)} " +
                    "active=${settings.masterEnabled && settings.gesturesEnabled} " +
                    "double=${settings.gestureDouble.id} triple=${settings.gestureTriple.id}",
            )
            appendLine("  gesture status: ${manager.gestureHookStatus}")
            appendLine("  gesture last: event=${manager.gestureLastEvent} result=${manager.gestureLastResult}")
            appendLine("  spatial runtime override: off=${manager.spatialRuntimeOff} (temporary until Echo restarts)")
            appendLine("hook detail:")
            manager.classStatus.forEach { (k, v) -> appendLine("  $k -> $v") }
            if (manager.hookErrors.isNotEmpty()) {
                appendLine("errors:")
                manager.hookErrors.forEach { appendLine("  $it") }
            }
            appendLine("log bridge: ${LogBridge.status}")
            appendLine("log bridge notes: ${LogBridge.notesText()}")
            appendLine("report delivery: $lastDelivery")
            append("result: ")
            append(
                if (manager.audioHookInstalled || manager.serviceHookInstalled ||
                    manager.gestureHookInstalled || manager.contextHookInstalled
                ) {
                    "at least one hook is live"
                } else {
                    "no hook is live - check that the module is enabled, that Echo is in scope, " +
                        "and that the process restarted"
                },
            )
        }
    }

    private fun flag(value: Boolean): String = if (value) "installed" else "missing"

    private fun send(context: Context, report: String): Boolean =
        runCatching {
                val intent =
                    Intent(ACTION_REPORT)
                        .setClassName(MODULE_PACKAGE, RECEIVER)
                        .putExtra("report", report)
                        .putExtra("at", System.currentTimeMillis())
                context.sendBroadcast(intent)
                true
            }
            .getOrElse {
                EchoPlusLog.cat('E', "Self-test broadcast failed: ${EchoPlusLog.throwableText(it)}")
                false
            }

    private fun currentApplication(): Context? =
        runCatching {
            val cls = Class.forName("android.app.ActivityThread")
            val current = cls.getDeclaredMethod("currentApplication").invoke(null)
            current as? Context
        }.getOrNull()
}
