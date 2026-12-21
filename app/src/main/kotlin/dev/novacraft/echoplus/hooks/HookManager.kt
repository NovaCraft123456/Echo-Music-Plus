package dev.novacraft.echoplus.hooks

import android.app.Activity
import android.content.Context
import android.view.MotionEvent
import dev.novacraft.echoplus.audio.EchoPlusSpatialProcessor
import dev.novacraft.echoplus.audio.HeadTracker
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.core.ModuleSettings
import dev.novacraft.echoplus.data.GestureAction
import io.github.libxposed.api.XposedModule
import java.nio.ByteBuffer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns every hook. Each hook is installed in its own try/catch and reports its own status, so one
 * missing class can never take Echo down or block the others.
 *
 * IMPORTANT: this class and everything it calls must never reference Echo Music's own classes
 * (Media3, Compose, Navigation, Echo's own types) by name. Under Vector/LSPosed the module runs in
 * its own class loader that delegates to the boot class loader and the framework - not to Echo's
 * class loader. A single field of type Player or an implemented AudioProcessor would make the JVM
 * throw NoClassDefFoundError the moment HookManager is loaded, and no hook would be installed.
 *
 * Echo 1.4.12 ships a release build shrunk and obfuscated by R8. Its manifest keeps the
 * MusicService class name, and the ExoPlayer interface is kept, but private methods such as the
 * player factory are renamed, and Media3's audio and navigation classes are renamed or merged.
 * The hooks work in three layers:
 *  1. Known class and method names (plain builds, Media3/AndroidX kept names).
 *  2. Structural lookup (find the MusicService method that returns a Player, whatever its name).
 *  3. Runtime object-graph discovery (walk the captured player's fields to find the host's
 *     AudioProcessor array and attach our proxy there). No host class name is needed.
 */
class HookManager(
    internal val module: XposedModule,
    private var loader: ClassLoader,
) {
    val processor = EchoPlusSpatialProcessor()

    /** Latest player object captured from MusicService or ExoPlayer.Builder, kept untyped. */
    @Volatile var player: Any? = null
        internal set

    @Volatile internal var playerApi: Class<*>? = null
    @Volatile internal var audioProcessorApi: Class<*>? = null

    @Volatile var hostContext: Context? = null
        private set

    @Volatile var navController: Any? = null
        internal set

    @Volatile var contextHookInstalled = false
        private set
    @Volatile var audioHookInstalled = false
        internal set
    @Volatile var serviceHookInstalled = false
        internal set
    @Volatile var playerHookInstalled = false
        internal set
    @Volatile var navHookInstalled = false
        internal set
    @Volatile var touchHookInstalled = false
        private set
    @Volatile var audioChainHooks = 0
        internal set
    @Volatile var audioProcessorInserted = 0
        internal set

    @Volatile var audioAttachStatus: String = "not started"
        internal set
    @Volatile var playerSource: String = "none"
        internal set
    @Volatile var serviceClassName: String? = null
        internal set
    @Volatile internal var resolvedServiceClass: Class<*>? = null

    /** One line per hook point, for the diagnostics screen and the log. */
    val classStatus = Collections.synchronizedMap(LinkedHashMap<String, String>())
    val hookErrors = Collections.synchronizedList(ArrayList<String>())

    @Volatile var lastSettings: ModuleSettings = ModuleSettings()
        private set

    @Volatile internal var settings: ModuleSettings = ModuleSettings()

    /** Created lazily once Echo gives us a Context. */
    @Volatile var headTracker: HeadTracker? = null
        private set

    private val overlay =
        BarOverlay(
            settingsProvider = { settings },
            dispatch = { action -> runAction(action) },
        )

    /** Extra class loaders captured after Application.onCreate / onPackageReady / split loading. */
    internal val extraLoaders = Collections.synchronizedList(ArrayList<Pair<String, ClassLoader>>())

    /** Set when the named audio-chain hook points are absent; the player graph is used instead. */
    @Volatile internal var audioAttachArmed = false
    internal val audioAttachLock = Any()
    internal val attachedPlayers = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
    internal val audioProxies = Collections.synchronizedMap(WeakHashMap<Class<*>, Any>())
    /** Keys of audio members already hooked, so a retry never installs a duplicate hook. */
    internal val hookedAudioMembers = Collections.synchronizedSet(HashSet<String>())
    /** Number of weak audio hook points (DSP list getter) that do not sit on the sink chain. */
    @Volatile internal var audioWeakHookCount = 0
        internal set
    internal val fieldCache = ConcurrentHashMap<Class<*>, List<java.lang.reflect.Field>>()
    internal val audioComponentCache = ConcurrentHashMap<Class<*>, Boolean>()
    internal val audioSinkCache = ConcurrentHashMap<Class<*>, Boolean>()
    private var lastRetryLoaderCount = -1

    fun installWith(classLoader: ClassLoader) {
        val changed = classLoader !== loader
        registerLoader(classLoader, "echoLoader")
        loader = classLoader
        EchoPlusLog.i(
            "Hook install pass (${if (changed) "new classloader" else "same classloader"}): " +
                describeLoader(classLoader),
        )
        if (!contextHookInstalled) installContextHook()
        if (!audioHookInstalled || audioChainHooks == 0) installAudioChainHook()
        if (!serviceHookInstalled) installMusicServiceHook()
        if (!touchHookInstalled) installTouchHook()
        if (!navHookInstalled) installNavigationHook()
    }

    /** Adds a class loader to the lookup list. Safe to call more than once. */
    fun addLoader(classLoader: ClassLoader?, label: String = "extra") {
        registerLoader(classLoader, label)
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

    /** Walks a class loader chain, for logs. */
    fun describeLoader(start: ClassLoader?): String {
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

    internal fun registerLoader(classLoader: ClassLoader?, label: String) {
        if (classLoader == null) return
        synchronized(extraLoaders) {
            if (extraLoaders.none { it.second === classLoader }) {
                extraLoaders.add(label to classLoader)
                EchoPlusLog.d("Registered classloader $label: ${describeLoader(classLoader)}")
            }
        }
    }

    private fun candidateLoaders(): List<Pair<String, ClassLoader?>> {
        val result = ArrayList<Pair<String, ClassLoader?>>()
        val seen = Collections.newSetFromMap(IdentityHashMap<ClassLoader, Boolean>())
        fun add(label: String, cl: ClassLoader?) {
            if (cl != null && !seen.add(cl)) return
            result.add(label to cl)
        }
        add("echoLoader", loader)
        synchronized(extraLoaders) {
            for ((label, cl) in extraLoaders) add(label, cl)
        }
        add("context", hostContext?.classLoader)
        add("appContext", hostContext?.applicationContext?.classLoader)
        add("player", player?.javaClass?.classLoader)
        add("service", resolvedServiceClass?.classLoader)
        add("moduleLoader", HookManager::class.java.classLoader)
        add("tccl", Thread.currentThread().contextClassLoader)
        add("boot", null)
        return result
    }

    /**
     * Finds a class through every captured app / split / feature loader, then the module loader,
     * the thread loader and the boot loader. The framework's module class loader cannot see Echo's
     * classes, so every host class must be resolved through a loader Echo gave us.
     */
    fun findClass(name: String): Class<*>? = findClass(name, false)

    fun findClass(name: String, verbose: Boolean): Class<*>? {
        val candidates = candidateLoaders()
        val tried = ArrayList<String>()
        for ((label, candidate) in candidates) {
            tried.add(label)
            val cls =
                runCatching {
                        if (candidate == null) Class.forName(name, false, null)
                        else Class.forName(name, false, candidate)
                    }
                    .getOrNull()
            if (cls != null) {
                if (verbose) {
                    EchoPlusLog.i(
                        "findClass $name: found via $label; classLoader=${describeLoader(cls.classLoader)}",
                    )
                }
                return cls
            }
        }
        if (verbose) {
            EchoPlusLog.w(
                "findClass $name: NOT FOUND via ${tried.joinToString("/")}; echoLoader=${describeLoader(loader)}",
            )
        }
        return null
    }

    internal fun note(name: String, value: String) {
        classStatus[name] = value
        EchoPlusLog.i("$name: $value")
    }

    internal fun fail(name: String, t: Throwable) {
        hookErrors.add("$name: ${EchoPlusLog.throwableText(t)}")
        classStatus[name] = "failed: ${t.javaClass.simpleName}: ${t.message}"
        EchoPlusLog.e("$name failed; Echo stays unchanged", t)
    }

    // ---------------------------------------------------------------- context

    private fun installContextHook() {
        try {
            val appClass =
                findClass("android.app.Application", true)
                    ?: throw ClassNotFoundException("android.app.Application")
            val onCreate = appClass.getDeclaredMethod("onCreate")
            module.hook(onCreate).intercept { chain ->
                val result = chain.proceed()
                captureContext(chain.thisObject as? Context, "Application.onCreate")
                result
            }
            contextHookInstalled = true
            EchoPlusLog.d(
                "Hook OK context: class=${onCreate.declaringClass.name} method=onCreate()",
            )
            note("Context hook", "installed on Application.onCreate()")
        } catch (t: Throwable) {
            fail("Context hook", t)
        }
    }

    internal fun captureContext(context: Context?, source: String) {
        if (context == null) return
        val app = context.applicationContext ?: context
        registerLoader(context.javaClass.classLoader, "context($source)")
        registerLoader(app.javaClass.classLoader, "app($source)")
        registerLoader(context.classLoader, "contextLoader($source)")
        registerLoader(app.classLoader, "appLoader($source)")
        // Split / feature / wrapper contexts can carry their own class loaders.
        var wrapper: Context? = context
        var depth = 0
        while (wrapper is android.content.ContextWrapper && depth < 8) {
            registerLoader(wrapper.javaClass.classLoader, "ctxWrapper($source)")
            registerLoader(wrapper.baseContext?.javaClass?.classLoader, "baseContext($source)")
            wrapper = wrapper.baseContext
            depth++
        }
        registerLoader(Thread.currentThread().contextClassLoader, "tccl($source)")
        if (hostContext != null) return
        hostContext = app
        EchoPlusLog.i(
            "Captured Echo context from $source: ${context.javaClass.name}; " +
                "app=${app.javaClass.name}; package=${app.packageName}; " +
                "process=${runCatching { app.applicationInfo?.processName }.getOrNull()}",
        )
        runCatching { updateTracking() }
        runCatching { retryMissingHooks() }
    }

    /** Retries hooks that were missing before a new loader or Context arrived. */
    private fun retryMissingHooks() {
        val count = synchronized(extraLoaders) { extraLoaders.size }
        if (count == lastRetryLoaderCount && hostContext == null) return
        lastRetryLoaderCount = count
        if (!audioHookInstalled || audioChainHooks == 0) installAudioChainHook()
        if (!serviceHookInstalled) installMusicServiceHook()
        if (!touchHookInstalled) installTouchHook()
        if (!navHookInstalled) installNavigationHook()
    }

    // ---------------------------------------------------------------- floating bar touch

    private fun installTouchHook() {
        try {
            val activityClass =
                findClass(Compat.ACTIVITY, true) ?: throw ClassNotFoundException(Compat.ACTIVITY)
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
            EchoPlusLog.d(
                "Hook OK touch: class=${method.declaringClass.name} " +
                    "method=dispatchTouchEvent(android.view.MotionEvent)",
            )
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
    internal val inAction = AtomicBoolean(false)

    /** Returns 0 to let the original navigation run, 1 to consume it. */
    internal fun onTabRoute(route: String, nav: Any?): Int {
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
                    if (player == null) return false
                    val playing = playerInvoke("isPlaying") as? Boolean ?: return false
                    if (playing) playerInvoke("pause") else playerInvoke("play")
                    true
                }
                GestureAction.NEXT -> {
                    if (player == null) return false
                    playerInvoke("seekToNextMediaItem")
                    true
                }
                GestureAction.PREVIOUS -> {
                    if (player == null) return false
                    playerInvoke("seekToPreviousMediaItem")
                    true
                }
                GestureAction.SHUFFLE -> {
                    if (player == null) return false
                    val enabled = playerInvoke("getShuffleModeEnabled") as? Boolean ?: return false
                    playerInvoke(
                        "setShuffleModeEnabled",
                        arrayOf<Class<*>>(Boolean::class.javaPrimitiveType ?: Boolean::class.javaObjectType),
                        arrayOf(!enabled),
                    )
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

    /** Calls a method on the captured player through the host's Player interface. */
    private fun playerInvoke(
        name: String,
        paramTypes: Array<Class<*>> = emptyArray(),
        args: Array<Any?> = emptyArray(),
    ): Any? {
        val target = player ?: return null
        val api = resolvePlayerApi(target)
        if (api != null) {
            runCatching { api.getMethod(name, *paramTypes).invoke(target, *args) }
                .onSuccess { return it }
                .onFailure { apiError = EchoPlusLog.throwableText(it) }
        }
        // Fallback: look for the method on the concrete class (plain builds).
        val directMethod =
            runCatching {
                target.javaClass.methods.firstOrNull { m ->
                    m.name == name &&
                        m.parameterCount == paramTypes.size &&
                        m.parameterTypes.contentEquals(paramTypes)
                }
            }
                .getOrNull()
        if (directMethod != null) {
            return runCatching { directMethod.invoke(target, *args) }
                .onFailure { apiError = EchoPlusLog.throwableText(it) }
                .getOrNull()
        }
        if (apiError != lastLoggedApiError) {
            lastLoggedApiError = apiError
            EchoPlusLog.w(
                "Player.$name is not accessible on ${target.javaClass.name} " +
                    "(Player interface=${api?.name ?: "not visible"}); ${apiError ?: "no matching method"}",
            )
        }
        return null
    }

    /**
     * Finds the host Player interface. Falls back to a structural lookup on the captured player
     * when the Media3 names are renamed by R8.
     */
    internal fun resolvePlayerApi(target: Any? = null): Class<*>? {
        playerApi?.let { return it }
        for (name in Compat.playerInterfaceCandidates()) {
            val cls = findClass(name) ?: continue
            playerApi = cls
            return cls
        }
        val obj = target ?: player ?: return null
        val interfaces = ArrayList<Class<*>>()
        var current: Class<*>? = obj.javaClass
        var depth = 0
        while (current != null && current != Any::class.java && depth < 8) {
            interfaces.addAll(current.interfaces)
            current = current.superclass
            depth++
        }
        val found =
            interfaces.firstOrNull { iface ->
                val names = runCatching { iface.methods.map { it.name }.toSet() }.getOrNull()
                    ?: return@firstOrNull false
                "play" in names && "pause" in names && "isPlaying" in names
            }
        if (found != null) {
            playerApi = found
            EchoPlusLog.d("Player interface resolved by structure: ${found.name}")
        }
        return found
    }

    private var apiError: String? = null
    private var lastLoggedApiError: String? = null

    private fun navigateTo(route: String): Boolean {
        val nav = navController ?: return false
        return try {
            val method =
                nav.javaClass.methods.firstOrNull {
                    it.name == "navigate" &&
                        it.parameterCount >= 1 &&
                        it.parameterTypes[0] == String::class.java
                }
            if (method == null) {
                EchoPlusLog.w("navigate($route): no navigate(String...) method on ${nav.javaClass.name}")
                return false
            }
            val args = arrayOfNulls<Any?>(method.parameterCount)
            args[0] = route
            for (i in 1 until method.parameterCount) {
                args[i] = defaultValueFor(method.parameterTypes[i])
            }
            method.invoke(nav, *args)
            true
        } catch (t: Throwable) {
            EchoPlusLog.e("navigate($route) failed", t)
            false
        }
    }

    fun summary(): String =
        buildString {
            append("audio=").append(if (audioHookInstalled) "ok($audioChainHooks)" else "no")
            append(" inserted=").append(audioProcessorInserted)
            append(" service=").append(if (serviceHookInstalled) "ok" else "no")
            append(" playerHook=").append(if (playerHookInstalled) "ok" else "no")
            append(" nav=").append(if (navHookInstalled) "ok" else "no")
            append(" touch=").append(if (touchHookInstalled) "ok" else "no")
            append(" context=").append(if (hostContext != null) "captured" else "none")
            append(" player=").append(if (player != null) "captured" else "none")
        }
}
