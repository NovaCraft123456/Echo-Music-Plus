package dev.novacraft.echoplus

import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.ModuleSettingsReader
import dev.novacraft.echoplus.hooks.HookManager
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Echo Music Plus entry point.
 *
 * The module hooks the installed Echo Music (echo.music.iad1tya). It never replaces, patches on
 * disk, or forks the app. Every hook is optional and fails closed.
 */
class EchoPlusModule : XposedModule() {

    private var manager: HookManager? = null
    private val polling = AtomicBoolean(false)
    private var echoVersion: String? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        EchoPlusLog.attach(this)
        EchoPlusLog.i(
            "Echo Music Plus loaded in \${param.processName}; framework=\$frameworkName " +
                "\$frameworkVersion api=\${getApiVersion()}",
        )
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (param.packageName != Compat.TARGET_PACKAGE) return
        EchoPlusLog.i("Echo Music package loaded: \${param.packageName}")

        val hookManager = HookManager(this, param.defaultClassLoader)
        manager = hookManager
        try {
            hookManager.install()
        } catch (t: Throwable) {
            EchoPlusLog.e("Hook installation failed; Echo is unchanged", t)
        }

        val reader = ModuleSettingsReader(this) { hookManager.hostContext }
        startPolling(reader)
        startTrackingLoop()
    }

    private fun startPolling(reader: ModuleSettingsReader) {
        if (!polling.compareAndSet(false, true)) return
        Thread(
                {
                    var lastVersionCheck = 0L
                    while (true) {
                        try {
                            val hookManager = manager ?: break
                            val settings = reader.read()
                            hookManager.applySettings(settings)

                            val ctx = hookManager.hostContext
                            if (ctx != null && System.currentTimeMillis() - lastVersionCheck > 10_000) {
                                lastVersionCheck = System.currentTimeMillis()
                                echoVersion =
                                    runCatching {
                                            ctx.packageManager
                                                .getPackageInfo(Compat.TARGET_PACKAGE, 0)
                                                .versionName
                                        }
                                        .getOrNull()
                                if (!Compat.isSupportedVersion(echoVersion)) {
                                    EchoPlusLog.w(
                                        "Echo Music \$echoVersion is not the verified version " +
                                            "\${Compat.MIN_SUPPORTED_VERSION_NAME}. Hooks may be missing.",
                                    )
                                } else {
                                    EchoPlusLog.i("Echo Music \$echoVersion verified")
                                }
                            }
                            hookManager.updateTracking()
                            Thread.sleep(1_000)
                        } catch (t: InterruptedException) {
                            break
                        } catch (t: Throwable) {
                            EchoPlusLog.w("Settings poll failed", t)
                            runCatching { Thread.sleep(2_000) }
                        }
                    }
                },
                "EchoPlusSettings",
            )
            .apply { isDaemon = true }
            .start()
    }

    private fun startTrackingLoop() {
        Thread(
                {
                    while (true) {
                        try {
                            val hookManager = manager ?: break
                            val tracker = hookManager.headTracker
                            if (tracker != null && tracker.activeMode != "off") {
                                hookManager.processor.headYawDeg = tracker.yawDeg
                            }
                            Thread.sleep(16)
                        } catch (t: InterruptedException) {
                            break
                        } catch (t: Throwable) {
                            runCatching { Thread.sleep(200) }
                        }
                    }
                },
                "EchoPlusTracking",
            )
            .apply { isDaemon = true }
            .start()
    }
}
