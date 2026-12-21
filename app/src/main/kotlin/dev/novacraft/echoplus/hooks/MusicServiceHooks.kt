package dev.novacraft.echoplus.hooks

import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * MusicService and player capture hooks.
 *
 * Echo 1.4.12 declares `echo.music.iad1tya.playback.MusicService` (package `.playback` in the
 * manifest of package `echo.music.iad1tya`). Its real player factory is
 * `private fun createExoPlayer(): ExoPlayer`, called from `onCreate()`. R8 renames that private
 * method, so no hook assumes the name `createExoPlayer` or a zero-argument signature exists:
 *  - every service lifecycle method in the class hierarchy is hooked to capture the Context and
 *    read the player field after the service has run;
 *  - every no-arg method that returns a Player-like type (by resolved interface or by structural
 *    `play` / `pause` / `isPlaying` methods) is hooked as a player factory;
 *  - `ExoPlayer.Builder.build()` (or its R8-renamed structural twin) is hooked as a fallback.
 */
internal fun HookManager.installMusicServiceHook() {
    try {
        var serviceName: String? = null
        var serviceClass: Class<*>? = null
        val tried = Compat.musicServiceCandidates()
        for (candidate in tried) {
            val found = findClass(candidate, true)
            if (found != null) {
                serviceName = candidate
                serviceClass = found
                break
            }
        }
        val cls = serviceClass
        if (cls == null) {
            val msg =
                "not found: MusicService class not visible in any loader; tried ${tried.joinToString(", ")}"
            classStatus["MusicService hook"] = msg
            hookErrors.add("MusicService hook: $msg")
            EchoPlusLog.w("MusicService hook $msg; other hooks stay installed")
            return
        }
        serviceClassName = serviceName
        resolvedServiceClass = cls
        registerLoader(cls.classLoader, "service")
        val matched = ArrayList<String>()

        // Lifecycle hooks: reliable even when private helpers are renamed by R8.
        val lifecycles = ArrayList<Method>()
        for (lifecycleName in listOf("onCreate", "onStartCommand", "onBind", "onDestroy")) {
            lifecycles.addAll(findMethodsInHierarchy(cls, lifecycleName))
        }
        for (method in lifecycles) {
            val descriptor = lifecycleDescriptor(method)
            if (matched.contains(descriptor)) continue
            try {
                module.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val self = chain.thisObject
                    if (self != null) {
                        captureContext(self as? android.content.Context, "MusicService.$descriptor")
                        capturePlayersFromService(self, "MusicService.$descriptor")
                    }
                    result
                }
                matched.add(descriptor)
                EchoPlusLog.d(
                    "Hook OK MusicService lifecycle: class=${cls.name} method=$descriptor",
                )
            } catch (t: Throwable) {
                hookErrors.add("MusicService.$descriptor: ${EchoPlusLog.throwableText(t)}")
            }
        }

        // Player-creation hook points. Match by return type / shape instead of a fixed name.
        val playerType = resolvePlayerApi()
        val creators = ArrayList<Method>()
        for (m in cls.declaredMethods) {
            if (Modifier.isStatic(m.modifiers)) continue
            if (m.parameterCount != 0) continue
            if (m.returnType == java.lang.Void.TYPE) continue
            val returnsPlayer =
                looksLikePlayerType(m.returnType) ||
                    (playerType != null &&
                        (m.returnType == playerType || playerType.isAssignableFrom(m.returnType)))
            val looksByName =
                m.name == "createExoPlayer" || m.name == "getExoPlayer" || m.name == "getPlayer"
            if (returnsPlayer || looksByName) creators.add(m)
        }
        for (m in creators) {
            val descriptor = lifecycleDescriptor(m)
            if (matched.contains(descriptor)) continue
            try {
                module.hook(m).intercept { chain ->
                    val result = chain.proceed()
                    if (result != null) {
                        capturePlayer(result, "MusicService.$descriptor")
                    } else {
                        EchoPlusLog.w("MusicService.$descriptor returned null player")
                    }
                    result
                }
                matched.add(descriptor)
                EchoPlusLog.d(
                    "Hook OK MusicService player factory: class=${cls.name} method=$descriptor " +
                        "returns=${m.returnType.name}",
                )
            } catch (t: Throwable) {
                hookErrors.add("MusicService.$descriptor: ${EchoPlusLog.throwableText(t)}")
            }
        }

        // Media3 ExoPlayer.Builder.build() as a player capture fallback.
        installPlayerBuilderHook()

        if (matched.isNotEmpty()) {
            serviceHookInstalled = true
            note(
                "MusicService hook",
                "installed on $serviceName: ${matched.joinToString(", ")}",
            )
        } else if (playerHookInstalled) {
            classStatus["MusicService hook"] =
                "class $serviceName found, no safe method to hook; player capture uses ExoPlayer.Builder"
            EchoPlusLog.w(
                "MusicService $serviceName found but no lifecycle/player method could be hooked; " +
                    "player capture falls back to ExoPlayer.Builder",
            )
        } else {
            hookErrors.add("MusicService $serviceName: no lifecycle or player method found")
            classStatus["MusicService hook"] =
                "class $serviceName found, no lifecycle/player method hooked"
            EchoPlusLog.w("MusicService $serviceName found, no matching method to hook")
        }
    } catch (t: Throwable) {
        fail("MusicService hook", t)
    }
}

private fun HookManager.installPlayerBuilderHook() {
    if (playerHookInstalled) return
    try {
        var builderClass: Class<*>? = null
        for (name in Compat.playerBuilderCandidates()) {
            val found = findClass(name, true)
            if (found != null) {
                builderClass = found
                break
            }
        }
        val builder = builderClass ?: return
        val build =
            builder.declaredMethods.firstOrNull {
                it.name == "build" &&
                    it.parameterCount == 0 &&
                    !Modifier.isStatic(it.modifiers)
            }
                ?: builder.declaredMethods.firstOrNull { m ->
                    m.parameterCount == 0 &&
                        !Modifier.isStatic(m.modifiers) &&
                        m.returnType != java.lang.Void.TYPE &&
                        looksLikePlayerType(m.returnType)
                }
                ?: return
        module.hook(build).intercept { chain ->
            val result = chain.proceed()
            if (result != null) {
                capturePlayer(result, "ExoPlayer.Builder.build()")
            }
            result
        }
        playerHookInstalled = true
        EchoPlusLog.d(
            "Hook OK player builder: class=${builder.name} method=${lifecycleDescriptor(build)}",
        )
    } catch (t: Throwable) {
        hookErrors.add("ExoPlayer.Builder hook: ${EchoPlusLog.throwableText(t)}")
    }
}

private fun findMethodsInHierarchy(cls: Class<*>, name: String): List<Method> {
    val result = ArrayList<Method>()
    val seen = HashSet<String>()
    var current: Class<*>? = cls
    var depth = 0
    while (current != null && current != Any::class.java && depth < 8) {
        for (m in current.declaredMethods) {
            if (m.name != name || Modifier.isStatic(m.modifiers)) continue
            val key = "${m.name}(${m.parameterTypes.joinToString(",") { it.name }})"
            if (seen.add(key)) result.add(m)
        }
        current = current.superclass
        depth++
    }
    return result
}

private fun lifecycleDescriptor(m: Method): String =
    "${m.name}(${m.parameterTypes.joinToString(", ") { it.simpleName }})"

/**
 * True when [type] is a Media3 Player type by name, or when its public methods carry the core
 * Player shape (`play`, `pause`, `isPlaying`). Works for R8-renamed ExoPlayer types.
 */
internal fun looksLikePlayerType(type: Class<*>): Boolean {
    if (type.isPrimitive || type.isArray || type == String::class.java) return false
    if (type.name == Compat.PLAYER || type.name == Compat.EXO_PLAYER) return true
    val names =
        runCatching { type.methods.map { it.name }.toSet() }.getOrNull() ?: return false
    return "play" in names && "pause" in names && "isPlaying" in names
}

/** Reads every player-typed field on the service instance, by declared type or value shape. */
private fun HookManager.capturePlayersFromService(service: Any?, source: String) {
    if (service == null) return
    var current: Class<*>? = service.javaClass
    var depth = 0
    while (current != null && current != Any::class.java && depth < 8) {
        for (field in current.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) continue
            if (field.type.isPrimitive) continue
            val declaredPlayer = looksLikePlayerType(field.type)
            val value =
                runCatching {
                    field.isAccessible = true
                    field.get(service)
                }
                    .getOrNull() ?: continue
            if (value === service) continue
            if (declaredPlayer || looksLikePlayerType(value.javaClass)) {
                capturePlayer(value, "$source field ${current.simpleName}.${field.name}")
            }
        }
        current = current.superclass
        depth++
    }
}

internal fun HookManager.capturePlayer(value: Any?, source: String) {
    if (value == null) {
        EchoPlusLog.w("$source returned null player")
        return
    }
    registerLoader(value.javaClass.classLoader, "player")
    val changed = player !== value
    player = value
    if (changed || playerSource == "none") {
        playerSource = "$source (${value.javaClass.name})"
        EchoPlusLog.i(
            "Captured Player from $source: impl=${value.javaClass.name}; " +
                "classLoader=${describeLoader(value.javaClass.classLoader)}; " +
                "isPlaying=${runCatching { value.javaClass.getMethod("isPlaying").invoke(value) }.getOrNull()}",
        )
        EchoPlusLog.d("Matched player hook: class=${value.javaClass.name} source=$source")
    }
    resolvePlayerApi(value)
    // Always try the graph attach. It is bounded and idempotent, and it is the only path when
    // the Media3 audio classes are renamed.
    runCatching { attachAudioToPlayerGraph(value) }
}
