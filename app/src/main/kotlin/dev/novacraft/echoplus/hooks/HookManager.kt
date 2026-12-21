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
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns every hook. Each hook is installed in its own try/catch and reports its own status, so one
 * missing class can never take Echo down or block the others.
 *
 * [installWith] is called twice: once in onPackageLoaded with the default class loader, and again
 * in onPackageReady with the app class loader. Some frameworks give a different loader for each,
 * and a class that is invisible to the first one is visible to the second. Only missing hooks are
 * retried, so no hook is installed twice.
 *
 * IMPORTANT: this class and everything it calls must never reference Echo Music's own classes
 * (Media3, Compose, Navigation, Echo's own types) by name. Under Vector/LSPosed the module runs in
 * its own class loader that delegates to the boot class loader and the framework - not to Echo's
 * class loader. A single field of type Player or an implemented AudioProcessor would make the JVM
 * throw NoClassDefFoundError the moment HookManager is loaded, and no hook would be installed.
 * Echo's classes are reached only through [findClass] and reflection, and our audio stage is
 * attached through a dynamic proxy over the host's AudioProcessor interface.
 */
class HookManager(
    private val module: XposedModule,
    private var loader: ClassLoader,
) {
    val processor = EchoPlusSpatialProcessor()

    /** The player object returned by MusicService.createExoPlayer(), kept untyped on purpose. */
    @Volatile var player: Any? = null
        private set

    @Volatile private var playerApi: Class<*>? = null
    @Volatile private var audioProcessorApi: Class<*>? = null
    @Volatile private var audioProxy: Any? = null

    @Volatile var hostContext: Context? = null
        private set

    @Volatile var navController: Any? = null
        private set

    @Volatile var contextHookInstalled = false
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
    @Volatile var audioProcessorInserted = 0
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

    private var touchErrors = 0

    fun installWith(classLoader: ClassLoader) {
        val changed = classLoader !== loader
        loader = classLoader
        EchoPlusLog.i(
            "Hook install pass (${if (changed) "new classloader" else "same classloader"}): " +
                describeLoader(classLoader),
        )
        if (!contextHookInstalled) installContextHook()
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

    /**
     * Finds a class through the app loader first, then the module loader, the thread loader and
     * the boot loader. The framework's module class loader cannot see Echo's classes, so every
     * host class must be resolved through the loader Echo gave us.
     */
    fun findClass(name: String): Class<*>? = findClass(name, false)

    fun findClass(name: String, verbose: Boolean): Class<*>? {
        val candidates =
            listOf(
                "echoLoader" to loader,
                "moduleLoader" to HookManager::class.java.classLoader,
                "tccl" to Thread.currentThread().contextClassLoader,
                "boot" to null,
            )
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
        EchoPlusLog.w("findClass $name: NOT FOUND via ${tried.joinToString("/")}; echoLoader=${describeLoader(loader)}")
        return null
    }

    private fun note(name: String, value: String) {
        classStatus[name] = value
        EchoPlusLog.i("$name: $value")
    }

    private fun fail(name: String, t: Throwable) {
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
            note("Context hook", "installed on Application.onCreate()")
        } catch (t: Throwable) {
            fail("Context hook", t)
        }
    }

    private fun captureContext(context: Context?, source: String) {
        if (context == null || hostContext != null) return
        val app = context.applicationContext ?: context
        hostContext = app
        EchoPlusLog.i(
            "Captured Echo context from $source: ${context.javaClass.name}; " +
                "app=${app.javaClass.name}; package=${app.packageName}; " +
                "process=${runCatching { app.applicationInfo?.processName }.getOrNull()}",
        )
        runCatching { updateTracking() }
    }

    // ---------------------------------------------------------------- audio chain

    private fun installAudioChainHook() {
        try {
            val chainClass =
                findClass(Compat.AUDIO_CHAIN, true)
                    ?: throw ClassNotFoundException(
                        "${Compat.AUDIO_CHAIN} not visible to ${loader.javaClass.name}",
                    )
            val audioProcessor =
                findClass(Compat.AUDIO_PROCESSOR, true)
                    ?: throw ClassNotFoundException(Compat.AUDIO_PROCESSOR)
            audioProcessorApi = audioProcessor
            val ctors = chainClass.declaredConstructors
            EchoPlusLog.i(
                "Audio chain: ${chainClass.name} has ${ctors.size} constructor(s): " +
                    ctors.joinToString(" | ") { it.parameterTypes.joinToString(", ", "(", ")") { p -> p.name } },
            )
            var installed = 0
            for (ctor in ctors) {
                val params = ctor.parameterTypes
                if (params.isEmpty()) continue
                if (!params[0].isArray || params[0].componentType != audioProcessor) continue
                module.hook(ctor).intercept { chain ->
                    val args = chain.args.toMutableList()
                    args[0] = appendOurProcessor(args[0], audioProcessor)
                    chain.proceed(args.toTypedArray())
                }
                installed++
            }
            audioChainHooks = installed
            audioHookInstalled = installed > 0
            if (installed > 0) {
                note("Audio chain hook", "installed on $installed constructor(s) of ${chainClass.name}")
            } else {
                hookErrors.add("Audio chain: class found, no constructor takes AudioProcessor[]")
                note("Audio chain hook", "class found, no matching constructor")
            }
        } catch (t: Throwable) {
            fail("Audio chain hook", t)
        }
    }

    private fun audioProxy(iface: Class<*>): Any =
        audioProxy
            ?: runCatching {
                    Proxy.newProxyInstance(
                        iface.classLoader,
                        arrayOf(iface),
                        AudioProcessorHandler(processor),
                    )
                }
                .onFailure { EchoPlusLog.e("Could not create AudioProcessor proxy", it) }
                .getOrThrow()
                .also { audioProxy = it }

    private fun appendOurProcessor(existing: Any?, iface: Class<*>): Any {
        val length = if (existing == null) 0 else ReflectArray.getLength(existing)
        val ours = audioProxy(iface)
        for (i in 0 until length) {
            if (ReflectArray.get(existing, i) === ours) return existing!!
        }
        val result = ReflectArray.newInstance(iface, length + 1)
        val names = ArrayList<String>()
        for (i in 0 until length) {
            val item = ReflectArray.get(existing, i)
            names.add(item?.javaClass?.name ?: "null")
            ReflectArray.set(result, i, item)
        }
        ReflectArray.set(result, length, ours)
        names.add(ours.javaClass.name + " (ours)")
        audioProcessorInserted++
        EchoPlusLog.i(
            "Binaural renderer inserted at index $length of ${length + 1}: [${names.joinToString(", ")}]",
        )
        return result
    }

    /**
     * Talks to the host's AudioProcessor interface by method name. The host's AudioFormat is read
     * and created by reflection so this class works without Media3 on its own class path.
     */
    private class AudioProcessorHandler(
        private val processor: EchoPlusSpatialProcessor,
    ) : InvocationHandler {
        @Volatile private var formatClass: Class<*>? = null
        @Volatile private var formatCtor: java.lang.reflect.Constructor<*>? = null

        override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? {
            return when (method.name) {
                "isActive" -> processor.isActive()
                "isEnded" -> processor.isEnded()
                "configure" -> configure(args?.getOrNull(0))
                "queueInput" -> {
                    val buffer = args?.getOrNull(0) as? ByteBuffer
                    if (buffer != null) processor.queueInput(buffer)
                    null
                }
                "queueEndOfStream" -> {
                    processor.queueEndOfStream()
                    null
                }
                "getOutput" -> processor.getOutput()
                "flush" -> {
                    processor.flush()
                    null
                }
                "reset" -> {
                    processor.reset()
                    null
                }
                "toString" -> "EchoPlusSpatialProcessor(proxy)"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                else -> {
                    EchoPlusLog.w("AudioProcessor.${method.name} is not handled; returning default")
                    defaultFor(method.returnType)
                }
            }
        }

        private fun configure(input: Any?): Any? {
            if (input == null) return null
            val cls = input.javaClass
            val rate = runCatching { cls.getField("sampleRate").getInt(input) }.getOrNull() ?: return input
            val channels =
                runCatching { cls.getField("channelCount").getInt(input) }.getOrNull() ?: return input
            val encoding =
                runCatching { cls.getField("encoding").getInt(input) }.getOrNull() ?: return input
            val out =
                runCatching { processor.configure(rate, channels, encoding) }
                    .getOrElse {
                        EchoPlusLog.e("Spatial configure failed; stage disabled", it)
                        processor.disable()
                        return input
                    }
            EchoPlusLog.i(
                "AudioProcessor.configure: in=${rate}Hz/${channels}ch/enc$encoding " +
                    "out=${out[0]}Hz/${out[1]}ch/enc${out[2]} active=${processor.isActive()}",
            )
            if (out[0] == rate && out[1] == channels && out[2] == encoding) return input
            val ctor = formatConstructor(cls)
            if (ctor == null) {
                EchoPlusLog.e(
                    "AudioFormat(int,int,int) constructor not found in ${cls.name}; spatial stage disabled",
                )
                processor.disable()
                return input
            }
            return runCatching { ctor.newInstance(out[0], out[1], out[2]) }
                .getOrElse {
                    EchoPlusLog.e("Could not create output AudioFormat; spatial stage disabled", it)
                    processor.disable()
                    input
                }
        }

        private fun formatConstructor(cls: Class<*>): java.lang.reflect.Constructor<*>? {
            if (formatClass === cls) return formatCtor
            val found =
                cls.declaredConstructors.firstOrNull { c ->
                    val types = c.parameterTypes
                    types.size == 3 && types.all { it == Int::class.javaPrimitiveType }
                }
            val usable = runCatching { found?.apply { isAccessible = true } }.getOrNull()
            formatClass = cls
            formatCtor = usable
            return usable
        }

        private fun defaultFor(type: Class<*>): Any? =
            when (type) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Float.TYPE -> 0f
                java.lang.Double.TYPE -> 0.0
                java.lang.Short.TYPE -> 0.toShort()
                java.lang.Byte.TYPE -> 0.toByte()
                java.lang.Character.TYPE -> '\u0000'
                else -> null
            }
    }

    // ---------------------------------------------------------------- MusicService

    private fun installMusicServiceHook() {
        try {
            var serviceName: String? = null
            var serviceClass: Class<*>? = null
            for (candidate in Compat.musicServiceCandidates()) {
                val found = findClass(candidate, true)
                if (found != null) {
                    serviceName = candidate
                    serviceClass = found
                    break
                }
            }
            val cls = serviceClass
            if (cls == null) {
                throw ClassNotFoundException(
                    "MusicService not found; tried ${Compat.musicServiceCandidates().joinToString(", ")}",
                )
            }
            val create = cls.getDeclaredMethod("createExoPlayer")
            module.hook(create).intercept { chain ->
                val result = chain.proceed()
                capturePlayer(result)
                captureContext(chain.thisObject as? Context, "MusicService.createExoPlayer")
                result
            }
            serviceHookInstalled = true
            note("MusicService hook", "installed on $serviceName.createExoPlayer()")
        } catch (t: Throwable) {
            fail("MusicService hook", t)
        }
    }

    private fun capturePlayer(value: Any?) {
        if (value == null) {
            EchoPlusLog.w("createExoPlayer returned null")
            return
        }
        val changed = player == null
        player = value
        if (playerApi == null) playerApi = findClass(Compat.PLAYER)
        if (changed) {
            EchoPlusLog.i(
                "Captured Player: impl=${value.javaClass.name}; " +
                    "classLoader=${describeLoader(value.javaClass.classLoader)}; " +
                    "Player interface=${if (playerApi != null) "found" else "NOT FOUND"}; " +
                    "isPlaying=${runCatching { value.javaClass.getMethod("isPlaying").invoke(value) }.getOrNull()}",
            )
        }
    }

    // ---------------------------------------------------------------- navigation

    private fun installNavigationHook() {
        try {
            val navClass =
                findClass(Compat.NAV_CONTROLLER, true)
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
            note(
                "Navigation hook",
                "installed on ${methods.size} overload(s): ${methods.joinToString { it.name + "(" + it.parameterTypes.joinToString { p -> p.simpleName } + ")" }}",
            )
        } catch (t: Throwable) {
            fail("Navigation hook", t)
        }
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
        val api = playerApi ?: findClass(Compat.PLAYER)?.also { playerApi = it } ?: return null
        val method = api.getMethod(name, *paramTypes)
        return method.invoke(target, *args)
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
            append(" inserted=").append(audioProcessorInserted)
            append(" service=").append(if (serviceHookInstalled) "ok" else "no")
            append(" nav=").append(if (navHookInstalled) "ok" else "no")
            append(" touch=").append(if (touchHookInstalled) "ok" else "no")
            append(" context=").append(if (hostContext != null) "captured" else "none")
            append(" player=").append(if (player != null) "captured" else "none")
        }
}
