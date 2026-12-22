package dev.novacraft.echoplus

import android.content.Context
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
 *
 * Every lifecycle callback is wrapped, so an unexpected error is written to the module log instead
 * of disappearing into the framework log. Log lines reach the dashboard over [LogBridge].
 */
class EchoPlusModule : XposedModule() {

    private var manager: HookManager? = null
    private var reader: ModuleSettingsReader? = null
    private val polling = AtomicBoolean(false)
    @Volatile private var echoVersion: String? = null
    @Volatile private var lastTestRequest = 0L
    @Volatile private var lastLoggedSource: String? = null
    @Volatile private var lastLoggedVersionCheck = 0L

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        EchoPlusLog.attach(this)
        runCatching {
                val info =
                    "loaded in process=${param.processName} pid=${android.os.Process.myPid()} " +
                        "uid=${android.os.Process.myUid()} sdk=${android.os.Build.VERSION.SDK_INT}; " +
                        "framework=${safeFrameworkName()} ${safeFrameworkVersion()} " +
                        "versionCode=${safeFrameworkVersionCode()} api=${safeApiVersion()}; " +
                        "moduleLoader=${HookManager::class.java.classLoader?.javaClass?.name}"
                EchoPlusLog.i("Echo Music Plus $info")
            }
            .onFailure { EchoPlusLog.cat('E', "onModuleLoaded error: ${EchoPlusLog.throwableText(it)}") }
        // Vector also loads modules in the module app's own process and in framework
        // processes. Only Echo Music's process may run hooks and send the log. Otherwise the
        // module app's log would overwrite the log that Echo Music sent.
        if (param.processName == Compat.TARGET_PACKAGE) {
            LogBridge.start { manager?.hostContext ?: currentApplication() }
        } else {
            EchoPlusLog.i(
                "Not the Echo Music process (${param.processName}); hooks and log bridge stay off",
            )
        }
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        runCatching {
                EchoPlusLog.i(
                    "onPackageLoaded: package=${param.packageName} first=${param.isFirstPackage} " +
                        "defaultLoader=${describeLoader(param.defaultClassLoader)}",
                )
                if (param.packageName != Compat.TARGET_PACKAGE) return
                EchoPlusLog.i("Echo Music package loaded: ${param.packageName}")
                start(param.defaultClassLoader, null)
            }
            .onFailure { EchoPlusLog.e("onPackageLoaded failed", it) }
    }

    /**
     * Second chance with the real app class loader. Some frameworks hand onPackageLoaded a loader
     * that cannot see the app's dex yet; onPackageReady always can. Missing hooks are retried here
     * and installed hooks are left alone.
     */
    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        runCatching {
                val existing = manager
                EchoPlusLog.i(
                    "onPackageReady: package=${param.packageName} classLoader=${describeLoader(param.classLoader)} " +
                        "defaultLoader=${describeLoader(param.defaultClassLoader)} " +
                        (if (existing == null) "(first start)" else "(retry of missing hooks)"),
                )
                if (param.packageName != Compat.TARGET_PACKAGE) return
                if (existing != null) {
                    existing.addLoader(param.defaultClassLoader, "packageReady.default")
                    existing.installWith(param.classLoader)
                    EchoPlusLog.i("Hook retry pass done: ${existing.summary()}")
                } else {
                    start(param.classLoader, param.defaultClassLoader)
                }
            }
            .onFailure { EchoPlusLog.e("onPackageReady failed", it) }
    }

    /** Hot reload is declined so running hooks and the audio proxy stay in one code generation. */
    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        EchoPlusLog.w("Hot reload declined; force-stop Echo Music to load new module code")
        return false
    }

    private fun start(loader: ClassLoader, secondLoader: ClassLoader?) {
        EchoPlusLog.i("start(): echoLoader=${describeLoader(loader)}")
        try {
            val hookManager = manager ?: HookManager(this, loader).also { manager = it }
            hookManager.addLoader(secondLoader, "packageReady.default")
            hookManager.installWith(loader)
            EchoPlusLog.i("Hook install pass done: ${hookManager.summary()}")
        } catch (t: Throwable) {
            EchoPlusLog.e("Hook installation failed; Echo is unchanged", t)
        }

        val settingsReader =
            reader
                ?: ModuleSettingsReader(this) { manager?.hostContext }.also {
                    reader = it
                    EchoPlusLog.i("SettingsReader created: ${it.describe()}")
                }
        startPolling(settingsReader, manager ?: return)
        startTrackingLoop(manager ?: return)
    }

    private fun startPolling(settingsReader: ModuleSettingsReader, hookManager: HookManager) {
        if (!polling.compareAndSet(false, true)) return
        Thread(
                {
                    var lastVersionCheck = 0L
                    while (true) {
                        try {
                            val settings = settingsReader.read()
                            val described = settingsReader.describe()
                            if (described != lastLoggedSource) {
                                lastLoggedSource = described
                                EchoPlusLog.i("Settings source: $described")
                            }
                            hookManager.applySettings(settings)
                            handleTestRequest(settingsReader, hookManager, settings)
                            HookSelfTest.deliver(hookManager)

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
                                if (lastLoggedVersionCheck == 0L ||
                                    System.currentTimeMillis() - lastLoggedVersionCheck > 300_000
                                ) {
                                    lastLoggedVersionCheck = System.currentTimeMillis()
                                    EchoPlusLog.i(
                                        "Echo version=$echoVersion supported=${Compat.isSupportedVersion(echoVersion)}; " +
                                            "context=${ctx.javaClass.name}",
                                    )
                                }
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
        EchoPlusLog.i(
            "Test request seen: $request (source=${settingsReader.lastSource}); running self-test",
        )
        runCatching {
                HookSelfTest.run(
                    this,
                    hookManager,
                    hookManager.hostContext ?: currentApplication(),
                    settingsReader,
                    settings,
                )
            }
            .onFailure { EchoPlusLog.e("Self-test failed", it) }
    }

    private fun startTrackingLoop(hookManager: HookManager) {
        Thread(
                {
                    while (true) {
                        try {
                            val tracker = hookManager.headTracker
                            if (tracker != null && tracker.activeMode != "off") {
                                hookManager.processor.headYawDeg =
                                    when {
                                        hookManager.settings.spatial.trackingMode == "head" -> 0f
                                        tracker.available && !tracker.isStale() -> tracker.yawDeg
                                        else -> 0f
                                    }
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

    private fun describeLoader(start: ClassLoader?): String {
        val parts = ArrayList<String>()
        var current = start
        var depth = 0
        while (current != null && depth < 8) {
            parts.add(current.javaClass.name)
            current = current.parent
            depth++
        }
        return if (parts.isEmpty()) "none" else parts.joinToString(" -> ")
    }

    private fun currentApplication(): Context? =
        runCatching {
            val cls = Class.forName("android.app.ActivityThread")
            cls.getDeclaredMethod("currentApplication").invoke(null) as? Context
        }.getOrNull()

    private fun safeFrameworkName(): String =
        runCatching { frameworkName }.getOrDefault("unknown")

    private fun safeFrameworkVersion(): String =
        runCatching { frameworkVersion }.getOrDefault("unknown")

    private fun safeFrameworkVersionCode(): Long =
        runCatching { frameworkVersionCode }.getOrDefault(-1L)

    private fun safeApiVersion(): Int = runCatching { getApiVersion() }.getOrDefault(-1)
}
