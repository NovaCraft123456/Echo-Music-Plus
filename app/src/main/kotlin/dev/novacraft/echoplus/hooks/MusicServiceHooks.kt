package dev.novacraft.echoplus.hooks

import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * MusicService and player capture hooks.
 *
 * Echo 1.4.12 calls its private createExoPlayer(); R8 renames it (x0 in the official APK), so the
 * hook looks for any no-arg method that returns an ExoPlayer/Player, not for the old name. The
 * service lifecycle methods are kept because they override framework methods; after onCreate we
 * also read ExoPlayer-typed fields and add ExoPlayer.Builder.build() when it is present.
 */
internal fun HookManager.installMusicServiceHook() {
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
        serviceClassName = serviceName
        resolvedServiceClass = cls
        registerLoader(cls.classLoader, "service")
        val matched = ArrayList<String>()

        // Lifecycle hooks: reliable even when private helpers are renamed by R8.
        for (lifecycleName in listOf("onCreate", "onStartCommand", "onBind", "onDestroy")) {
            val method = findMethodInHierarchy(cls, lifecycleName) ?: continue
            try {
                module.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val self = chain.thisObject
                    captureContext(self as? android.content.Context, "MusicService.${method.name}")
                    capturePlayersFromService(self, "MusicService.${method.name}")
                    result
                }
                matched.add(lifecycleDescriptor(method))
                EchoPlusLog.d(
                    "Hook OK MusicService lifecycle: class=${cls.name} method=${lifecycleDescriptor(method)}",
                )
            } catch (t: Throwable) {
                hookErrors.add("MusicService.${method.name}: ${EchoPlusLog.throwableText(t)}")
            }
        }

        // Player-creation hook points. Match by return type instead of name.
        val playerType = findClass(Compat.EXO_PLAYER, true) ?: findClass(Compat.PLAYER, true)
        if (playerType != null) playerApi = playerApi ?: playerType
        val creators = ArrayList<Method>()
        for (m in cls.declaredMethods) {
            if (Modifier.isStatic(m.modifiers)) continue
            if (m.parameterCount != 0) continue
            val returnsPlayer =
                playerType != null &&
                    (m.returnType == playerType ||
                        playerType.isAssignableFrom(m.returnType) ||
                        m.returnType.name == playerType.name)
            val looksByName =
                m.returnType != java.lang.Void.TYPE &&
                    (m.name == "createExoPlayer" ||
                        m.name == "getExoPlayer" ||
                        m.name == "getPlayer")
            if (returnsPlayer || looksByName) creators.add(m)
        }
        if (creators.isEmpty()) {
            val byName = cls.declaredMethods.firstOrNull { it.name == "createExoPlayer" }
            if (byName != null) creators.add(byName)
        }
        for (m in creators) {
            if (matched.any { it == lifecycleDescriptor(m) }) continue
            try {
                module.hook(m).intercept { chain ->
                    val result = chain.proceed()
                    capturePlayer(result, "MusicService.${m.name}()")
                    result
                }
                matched.add(lifecycleDescriptor(m))
                EchoPlusLog.d(
                    "Hook OK MusicService player factory: class=${cls.name} method=${lifecycleDescriptor(m)} " +
                        "returns=${m.returnType.name}",
                )
            } catch (t: Throwable) {
                hookErrors.add("MusicService.${m.name}: ${EchoPlusLog.throwableText(t)}")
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
        val builderClass = findClass(Compat.PLAYER_BUILDER, true) ?: return
        val build =
            builderClass.declaredMethods.firstOrNull {
                it.name == "build" && it.parameterCount == 0
            } ?: return
        module.hook(build).intercept { chain ->
            val result = chain.proceed()
            capturePlayer(result, "ExoPlayer.Builder.build()")
            result
        }
        playerHookInstalled = true
        EchoPlusLog.d(
            "Hook OK player builder: class=${builderClass.name} method=${lifecycleDescriptor(build)}",
        )
    } catch (t: Throwable) {
        hookErrors.add("ExoPlayer.Builder hook: ${EchoPlusLog.throwableText(t)}")
    }
}

private fun findMethodInHierarchy(cls: Class<*>, name: String): Method? {
    var current: Class<*>? = cls
    var depth = 0
    while (current != null && current != Any::class.java && depth < 8) {
        val found =
            current.declaredMethods.firstOrNull {
                it.name == name && !Modifier.isStatic(it.modifiers)
            }
        if (found != null) return found
        current = current.superclass
        depth++
    }
    return null
}

private fun lifecycleDescriptor(m: Method): String =
    "${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }})"

/** Reads every ExoPlayer-typed field on the service instance. */
private fun HookManager.capturePlayersFromService(service: Any?, source: String) {
    if (service == null) return
    val playerType = findClass(Compat.EXO_PLAYER) ?: findClass(Compat.PLAYER)
    var current: Class<*>? = service.javaClass
    var depth = 0
    while (current != null && current != Any::class.java && depth < 8) {
        for (field in current.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) continue
            val type = field.type
            val isPlayerField =
                (playerType != null && (type == playerType || playerType.isAssignableFrom(type))) ||
                    type.name == Compat.EXO_PLAYER ||
                    type.name == Compat.PLAYER
            if (!isPlayerField) continue
            val value = runCatching { field.isAccessible = true; field.get(service) }.getOrNull()
            if (value != null) {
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
    if (playerApi == null) {
        playerApi = findClass(Compat.PLAYER) ?: findClass(Compat.EXO_PLAYER)
    }
    if (audioAttachArmed) {
        runCatching { attachAudioToPlayerGraph(value) }
    }
}
