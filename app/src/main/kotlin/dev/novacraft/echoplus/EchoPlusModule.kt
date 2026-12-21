package dev.novacraft.echoplus

import android.content.pm.PackageManager
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.ModuleSettings
import dev.novacraft.echoplus.core.ModuleSettingsReader
import dev.novacraft.echoplus.hooks.HookManager
import dev.novacraft.echoplus.hooks.HookSelfTest
import dev.novacraft.echoplus.hooks.LogBridge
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
    private var reader: ModuleSettingsReader? = null
    private val polling = AtomicBoolean(false)
    @Volatile private var echoVersion: String? = null
    @Volatile private var lastTestRequest = 0L

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        EchoPlusLog.attach(this)
        EchoPlusLog.i(
            "Echo Music Plus loaded in ${param.processName}; " +
                "framework=${safeFrameworkName()} ${safeFrameworkVersion()} api=${safeApiVersion()}",
        )
        LogBridge.start { manager?.hostContext }
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (param.packageName != Compat.TARGET_PACKAGE) return
        EchoPlusLog.i(
            "Echo Music package loaded: ${param.packageName}; " +
                "first=${param.isFirstPackage}; loader=${param.defaultClassLoader.javaClass.name}",
        )
        start(param.defaultClassLoader)
    }

    /**
     * Second chance with the real app class loader. Some frameworks hand onPackageLoaded a loader
     * that cannot see the app's dex yet; onPackageReady always can. Missing hooks are retried here
     * and installed hooks are left alone.
     */
    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != Compat.TARGET_PACKAGE) return
        val existing = manager
        val loaderChanged = existing == null
        EchoPlusLog.i(
            "Echo Music classloader ready: ${param.classLoader.javaClass.name}" +
                if (loaderChanged) "" else " (retry)",
        )
        if (existing != null) {
            existing.installWith(param.classLoader)
        } else {
            start(param.classLoader)
        }
    }

    private fun start(loader: ClassLoader) {
        val hookManager = manager ?: HookManager(this, loader).also { manager = it }
        try {
            hookManager.installWith(loader)
            EchoPlusLog.i("Hook install pass done: ${hookManager.summary()}")
        } catch (t: Throwable) {
            EchoPlusLog.e("Hook installation failed; Echo is unchanged", t)
        }

        val settingsReader = reader ?: ModuleSettingsReader(this) { hookManager.hostContext }.also { reader = it }
        startPolling(settingsReader, hookManager)
        startTrackingLoop(hookManager)
    }

    private fun startPolling(settingsReader: ModuleSettingsReader, hookManager: HookManager) {
        if (!polling.compareAndSet(false, true)) return
        Thread(
                {
                    var lastVersionCheck = 0L
                    while (true) {
                        try {
                            val settings = settingsReader.read()
                            hookManager.applySettings(settings)
                            handleTestRequest(settingsReader, hookManager, settings)

                            val ctx = hookManager.hostContext ?: currentApplication()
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
                                        "Echo Music $echoVersion is not the verified version " +
                                            "${Compat.MIN_SUPPORTED_VERSION_NAME}. Hooks may be missing.",
                                    )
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

    /** The dashboard writes a timestamp; when it changes, one self test runs. */
    private fun handleTestRequest(
        settingsReader: ModuleSettingsReader,
        hookManager: HookManager,
        settings: ModuleSettings,
    ) {
        val request = settings.testRequest
        if (request == 0L || request == lastTestRequest) return
        lastTestRequest = request
        runCatching {
            HookSelfTest.run(this, hookManager, hookManager.hostContext ?: currentApplication(), settings)
        }.onFailure { EchoPlusLog.e("Self-test failed", it) }
    }

    private fun startTrackingLoop(hookManager: HookManager) {
        Thread(
                {
                    while (true) {
                        try {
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

    private fun currentApplication(): android.content.Context? =
        runCatching {
            val cls = Class.forName("android.app.ActivityThread")
            cls.getDeclaredMethod("currentApplication").invoke(null) as? android.content.Context
        }.getOrNull()

    private fun safeFrameworkName(): String =
        runCatching { frameworkName }.getOrDefault("unknown")

    private fun safeFrameworkVersion(): String =
        runCatching { frameworkVersion }.getOrDefault("unknown")

    private fun safeApiVersion(): Int = runCatching { getApiVersion() }.getOrDefault(-1)
}
