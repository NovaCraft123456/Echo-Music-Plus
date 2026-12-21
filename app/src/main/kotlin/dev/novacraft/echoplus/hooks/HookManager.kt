package dev.novacraft.echoplus.hooks

import android.app.Activity
import android.content.Context
import android.view.MotionEvent
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import dev.novacraft.echoplus.audio.EchoPlusSpatialProcessor
import dev.novacraft.echoplus.audio.HeadTracker
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.ModuleSettings
import dev.novacraft.echoplus.data.GestureAction
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Array
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns every hook. Each hook is installed in its own try/catch and reports its own status, so one
 * missing class can never take Echo down or block the others.
 *
 * [installWith] is called twice: once in onPackageLoaded with the default class loader, and again
 * in onPackageReady with the app class loader. Some frameworks give a different loader for each,
 * and a class that is invisible to the first one is visible to the second. Only missing hooks are
 * retried, so no hook is installed twice.
 */
class HookManager(
    private val module: XposedModule,
    private var loader: ClassLoader,
) {
    val processor = EchoPlusSpatialProcessor()

    @Volatile var player: Player? = null
        private set

    @Volatile var hostContext: Context? = null
        private set

    @Volatile var navController: Any? = null
        private set

    @Volatile var audioHookInstalled = false
        private set
    @Volatile var serviceHookInstalled = false
        private set
    @Volatile var navHookInstalled = false
        private set
    @Volatile var touchHookInstalled = false
        private set
    @Volatile var audioChainHooks = 0
        private set

    /** One line per hook point, for the diagnostics screen and the log. */
    val classStatus = java.util.Collections.synchronizedMap(LinkedHashMap<String, String>())
    val hookErrors = java.util.Collections.synchronizedList(ArrayList<String>())

    @Volatile var lastSettings: ModuleSettings = ModuleSettings()
        private set

    private var settings: ModuleSettings = ModuleSettings()

    /** Created lazily once Echo gives us a Context. */
    @Volatile var headTracker: HeadTracker? = null
        private set

    private val overlay =
        BarOverlay(
            settingsProvider = { settings },
            dispatch = { action -> runAction(action) },
        )

    fun installWith(classLoader: ClassLoader) {
        loader = classLoader
        if (!audioHookInstalled) installAudioChainHook()
        if (!serviceHookInstalled) installMusicServiceHook()
        if (!navHookInstalled) installNavigationHook()
        if (!touchHookInstalled) installTouchHook()
    }

    /** Set by the spatial bubble action. It is not written to the settings file. */
    @Volatile private var runtimeSpatialOff = false

    fun applySettings(newSettings: ModuleSettings) {
        settings = newSettings
        lastSettings = newSettings
        processor.params =
            if (newSettings.masterEnabled && !runtimeSpatialOff) newSettings.spatial
            else newSettings.spatial.copy(enabled = false, bypass = true)
    }

    fun updateTracking() {
        val mode = settings.spatial.tracking
        val ctx = hostContext ?: return
        val tracker = headTracker ?: HeadTracker(ctx.applicationContext).also { headTracker = it }
        if (mode == "off") {
            tracker.stop()
            processor.headYawDeg = 0f
        } else {
            tracker.start(mode)
            processor.headYawDeg = tracker.yawDeg
        }
    }

    fun recenterTracking() {
        headTracker?.recenter()
    }

    // ---------------------------------------------------------------- class lookup

    /**
     * Finds a class through several loaders. Some frameworks hand the module a loader that cannot
     * see the app's dex until onPackageReady.
     */
    fun findClass(name: String): Class<*>? {
        val loaders =
            arrayOf(
                loader,
                HookManager::class.java.classLoader,
                Thread.currentThread().contextClassLoader,
            )
        for (candidate in loaders) {
            if (candidate == null) continue
            runCatching { return Class.forName(name, false, candidate) }
        }
        return runCatching { Class.forName(name) }.getOrNull()
    }

    private fun note(name: String, value: String) {
        classStatus[name] = value
        EchoPlusLog.i("$name: $value")
    }

    private fun fail(name: String, t: Throwable) {
        hookErrors.add("$name: ${t.javaClass.simpleName}: ${t.message}")
        classStatus[name] = "failed: ${t.javaClass.simpleName}: ${t.message}"
        EchoPlusLog.e("$name failed; Echo stays unchanged", t)
    }

    // ---------------------------------------------------------------- audio chain

    private fun installAudioChainHook() {
        try {
            val chainClass =
                findClass(Compat.AUDIO_CHAIN)
                    ?: throw ClassNotFoundException(
                        "${Compat.AUDIO_CHAIN} not visible to ${loader.javaClass.name}",
                    )
            val audioProcessor =
                findClass("androidx.media3.common.audio.AudioProcessor")
                    ?: throw ClassNotFoundException("AudioProcessor")
            var installed = 0
            for (ctor in chainClass.declaredConstructors) {
                val params = ctor.parameterTypes
                if (params.isEmpty()) continue
                if (!params[0].isArray || params[0].componentType != audioProcessor) continue
                module.hook(ctor).intercept { chain ->
                    val args = chain.args.toMutableList()
                    args[0] = appendOurProcessor(args[0])
                    chain.proceed(args.toTypedArray())
                }
                installed++
            }
            audioChainHooks = installed
            audioHookInstalled = installed > 0
            if (installed > 0) {
                note("Audio chain hook", "installed on $installed constructor(s)")
            } else {
                hookErrors.add("Audio chain: class found, no constructor takes AudioProcessor[]")
                note("Audio chain hook", "class found, no matching constructor")
            }
        } catch (t: Throwable) {
            fail("Audio chain hook", t)
        }
    }

    private fun appendOurProcessor(existing: Any?): Any {
        val component = AudioProcessor::class.java
        val length = if (existing == null) 0 else Array.getLength(existing)
        for (i in 0 until length) {
            if (Array.get(existing, i) === processor) return existing!!
        }
        val result = Array.newInstance(component, length + 1)
        for (i in 0 until length) Array.set(result, i, Array.get(existing, i))
        Array.set(result, length, processor)
        EchoPlusLog.i("Binaural renderer inserted after Echo's DSP processors")
        return result
    }

    // ---------------------------------------------------------------- MusicService

    private fun installMusicServiceHook() {
        try {
            val serviceClass = findClass(Compat.MUSIC_SERVICE)
                ?: throw ClassNotFoundException(Compat.MUSIC_SERVICE)
            val create = serviceClass.getDeclaredMethod("createExoPlayer")
            module.hook(create).intercept { chain ->
                val result = chain.proceed()
                player = result as? Player
                (chain.thisObject as? Context)?.let {
                    if (hostContext == null) {
                        hostContext = it.applicationContext
                        EchoPlusLog.i("Captured Echo context for the floating bar overlay")
                        updateTracking()
                    }
                }
                result
            }
            serviceHookInstalled = true
            note("MusicService hook", "installed on createExoPlayer()")
        } catch (t: Throwable) {
            fail("MusicService hook", t)
        }
    }

    // ---------------------------------------------------------------- navigation

    private fun installNavigationHook() {
        try {
            val navClass = findClass(Compat.NAV_CONTROLLER)
                ?: throw ClassNotFoundException(Compat.NAV_CONTROLLER)
            val methods =
                navClass.declaredMethods.filter {
                    it.name == "navigate" && it.parameterTypes.firstOrNull() == String::class.java
                }
            if (methods.isEmpty()) {
                hookErrors.add("Navigation: no navigate(String) overload")
                note("Navigation hook", "no navigate(String) overload")
                return
            }
            for (method in methods) {
                module.hook(method).intercept { chain ->
                    navController = chain.thisObject
                    val route = chain.getArg(0) as? String
                    if (!inAction.get() && route != null && route in Compat.navigationRoutes) {
                        when (onTabRoute(route, chain.thisObject)) {
                            0 -> chain.proceed()
                            else -> null
                        }
                    } else {
                        chain.proceed()
                    }
                }
            }
            navHookInstalled = true
            note("Navigation hook", "installed on ${methods.size} overload(s)")
        } catch (t: Throwable) {
            fail("Navigation hook", t)
        }
    }

    // ---------------------------------------------------------------- floating bar touch

    private fun installTouchHook() {
        try {
            val activityClass =
                findClass(Compat.ACTIVITY) ?: throw ClassNotFoundException(Compat.ACTIVITY)
            val method = activityClass.getDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java)
            module.hook(method).intercept { chain ->
                val activity = chain.thisObject as? Activity
                val event = chain.getArg(0) as? MotionEvent
                if (activity != null && event != null && overlay.onTouch(activity, event)) {
                    true
                } else {
                    chain.proceed()
                }
            }
            touchHookInstalled = true
            note("Floating bar touch hook", "installed on Activity.dispatchTouchEvent")
        } catch (t: Throwable) {
            fail("Floating bar touch hook", t)
        }
    }

    // ---------------------------------------------------------------- tab gestures

    private var lastRoute: String? = null
    private var lastTapAt = 0L
    private var tapCount = 0
    private val lock = Any()
    private val inAction = AtomicBoolean(false)

    /** Returns 0 to let the original navigation run, 1 to consume it. */
    private fun onTabRoute(route: String, nav: Any?): Int {
        val current = settings
        if (!current.gesturesEnabled) return 0
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (route == lastRoute && now - lastTapAt <= 340L) {
                tapCount++
            } else {
                tapCount = 1
                lastRoute = route
            }
            lastTapAt = now
        }
        val action =
            when {
                tapCount >= 3 -> current.gestureTriple
                tapCount == 2 -> current.gestureDouble
                else -> GestureAction.DEFAULT
            }
        if (action == GestureAction.DEFAULT) return 0
        if (tapCount < 2) return 0
        if (action == GestureAction.OFF) return 1
        return if (runAction(action)) 1 else 0
    }

    // ---------------------------------------------------------------- actions

    /** Runs one gesture or bubble action. Returns true when the action did something. */
    fun runAction(action: GestureAction): Boolean {
        if (!inAction.compareAndSet(false, true)) return false
        try {
            EchoPlusLog.i("Action ${action.id}")
            return when (action) {
                GestureAction.HOME -> navigateTo("home")
                GestureAction.LIBRARY -> navigateTo("library")
                GestureAction.SEARCH -> navigateTo("search_input")
                GestureAction.PODCAST -> navigateTo("podcasts")
                GestureAction.LISTEN_TOGETHER -> navigateTo("listen_together")
                GestureAction.PLAY_PAUSE -> {
                    val p = player ?: return false
                    if (p.isPlaying) p.pause() else p.play()
                    true
                }
                GestureAction.NEXT -> {
                    player?.seekToNextMediaItem(); true
                }
                GestureAction.PREVIOUS -> {
                    player?.seekToPreviousMediaItem(); true
                }
                GestureAction.SHUFFLE -> {
                    val p = player ?: return false
                    p.shuffleModeEnabled = !p.shuffleModeEnabled
                    true
                }
                GestureAction.SPATIAL_TOGGLE -> {
                    runtimeSpatialOff = !runtimeSpatialOff
                    applySettings(lastSettings)
                    EchoPlusLog.i("Spatial runtime off=$runtimeSpatialOff")
                    true
                }
                GestureAction.OPEN_PLAYER,
                GestureAction.SCROLL_TOP,
                GestureAction.QUEUE -> {
                    EchoPlusLog.w("Action ${action.id} has no safe hook point in v1.4.12")
                    false
                }
                else -> false
            }
        } catch (t: Throwable) {
            EchoPlusLog.e("Action ${action.id} failed", t)
            return false
        } finally {
            inAction.set(false)
        }
    }

    private fun navigateTo(route: String): Boolean {
        val nav = navController ?: return false
        return try {
            nav.javaClass.methods
                .firstOrNull {
                    it.name == "navigate" &&
                        it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == String::class.java
                }
                ?.invoke(nav, route)
            true
        } catch (t: Throwable) {
            EchoPlusLog.e("navigate($route) failed", t)
            false
        }
    }

    fun summary(): String =
        buildString {
            append("audio=").append(if (audioHookInstalled) "ok($audioChainHooks)" else "no")
            append(" service=").append(if (serviceHookInstalled) "ok" else "no")
            append(" nav=").append(if (navHookInstalled) "ok" else "no")
            append(" touch=").append(if (touchHookInstalled) "ok" else "no")
            append(" player=").append(if (player != null) "captured" else "none")
        }
}
