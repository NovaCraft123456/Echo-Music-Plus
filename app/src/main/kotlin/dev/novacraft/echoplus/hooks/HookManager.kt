package dev.novacraft.echoplus.hooks

import android.content.Context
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
 */
class HookManager(
    private val module: XposedModule,
    private val loader: ClassLoader,
) {
    val processor = EchoPlusSpatialProcessor()

    @Volatile var player: Player? = null
        private set

    @Volatile var hostContext: Context? = null
        private set

    var audioHookInstalled = false
        private set
    var serviceHookInstalled = false
        private set
    var gestureHookInstalled = false
        private set

    private var settings: ModuleSettings = ModuleSettings()

    var headTracker: HeadTracker? = null
        private set

    fun install() {
        installAudioChainHook()
        installMusicServiceHook()
    }

    fun applySettings(newSettings: ModuleSettings) {
        settings = newSettings
        processor.params = newSettings.spatial
        if (gestureHookInstalled) return
        if (newSettings.gesturesEnabled) installGestureHook()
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

    private fun installAudioChainHook() {
        try {
            val chainClass = Class.forName(Compat.AUDIO_CHAIN, false, loader)
            val audioProcessor = Class.forName(
                "androidx.media3.common.audio.AudioProcessor",
                false,
                loader,
            )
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
            audioHookInstalled = installed > 0
            if (installed > 0) {
                EchoPlusLog.i("Audio chain hook installed on \$installed constructor(s)")
            } else {
                EchoPlusLog.w("Audio chain class found but no matching constructor")
            }
        } catch (t: Throwable) {
            EchoPlusLog.w("Audio chain hook failed", t)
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

    private fun installMusicServiceHook() {
        try {
            val serviceClass = Class.forName(Compat.MUSIC_SERVICE, false, loader)
            val create = serviceClass.getDeclaredMethod("createExoPlayer")
            module.hook(create).intercept { chain ->
                val result = chain.proceed()
                player = result as? Player
                (chain.thisObject as? Context)?.let {
                    if (hostContext == null) {
                        hostContext = it.applicationContext
                        EchoPlusLog.i("Captured Echo context for head tracking")
                        updateTracking()
                    }
                }
                result
            }
            serviceHookInstalled = true
            EchoPlusLog.i("MusicService hook installed")
        } catch (t: Throwable) {
            EchoPlusLog.w("MusicService hook failed", t)
        }
    }

    private val inAction = AtomicBoolean(false)

    private fun installGestureHook() {
        try {
            val navClass = Class.forName(Compat.NAV_CONTROLLER, false, loader)
            val methods =
                navClass.declaredMethods.filter {
                    it.name == "navigate" && it.parameterTypes.firstOrNull() == String::class.java
                }
            if (methods.isEmpty()) {
                EchoPlusLog.w("NavController.navigate(String) not found")
                return
            }
            for (method in methods) {
                module.hook(method).intercept { chain ->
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
            gestureHookInstalled = true
            EchoPlusLog.i("Navigation gesture hooks installed on \${methods.size} overload(s)")
        } catch (t: Throwable) {
            EchoPlusLog.w("Gesture hook failed", t)
        }
    }

    private var lastRoute: String? = null
    private var lastTapAt = 0L
    private var tapCount = 0
    private val lock = Any()

    /** Returns 0 to let the original navigation run, 1 to consume it. */
    private fun onTabRoute(route: String, navController: Any?): Int {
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
        if (action == GestureAction.OFF) {
            return if (tapCount >= 2) 1 else 0
        }
        if (tapCount < 2) return 0
        return if (runAction(action, navController)) 1 else 0
    }

    private fun runAction(action: GestureAction, navController: Any?): Boolean {
        if (!inAction.compareAndSet(false, true)) return false
        try {
            when (action) {
                GestureAction.HOME -> return navigateTo(navController, "home")
                GestureAction.LIBRARY -> return navigateTo(navController, "library")
                GestureAction.SEARCH -> return navigateTo(navController, "search_input")
                GestureAction.PODCAST -> return navigateTo(navController, "podcasts")
                GestureAction.LISTEN_TOGETHER -> return navigateTo(navController, "listen_together")
                GestureAction.PLAY_PAUSE -> {
                    val p = player ?: return false
                    if (p.isPlaying) p.pause() else p.play()
                    return true
                }
                GestureAction.NEXT -> {
                    player?.seekToNextMediaItem()
                    return true
                }
                GestureAction.PREVIOUS -> {
                    player?.seekToPreviousMediaItem()
                    return true
                }
                GestureAction.SHUFFLE -> {
                    val p = player ?: return false
                    p.shuffleModeEnabled = !p.shuffleModeEnabled
                    return true
                }
                GestureAction.OPEN_PLAYER,
                GestureAction.SCROLL_TOP,
                GestureAction.QUEUE -> {
                    EchoPlusLog.w("Gesture action \${action.id} has no safe hook point in v1.4.12")
                    return false
                }
                else -> return false
            }
        } catch (t: Throwable) {
            EchoPlusLog.w("Gesture action \${action.id} failed", t)
            return false
        } finally {
            inAction.set(false)
        }
    }

    private fun navigateTo(navController: Any?, route: String): Boolean {
        if (navController == null) return false
        return try {
            navController.javaClass.methods
                .firstOrNull {
                    it.name == "navigate" &&
                        it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == String::class.java
                }
                ?.invoke(navController, route)
            true
        } catch (t: Throwable) {
            EchoPlusLog.w("navigate(\$route) failed", t)
            false
        }
    }
}
