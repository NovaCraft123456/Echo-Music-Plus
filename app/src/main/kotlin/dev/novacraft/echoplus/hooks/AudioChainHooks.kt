package dev.novacraft.echoplus.hooks

import dev.novacraft.echoplus.audio.EchoPlusSpatialProcessor
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Proxy
import java.nio.ByteBuffer

/**
 * Audio chain hooks.
 *
 * Plain builds expose Media3's class names. Echo's official 1.4.12 APK is shrunk by R8, so those
 * names are hidden; in that case the hook arms [attachAudioToPlayerGraph] in AudioGraphHooks.kt,
 * which finds the host AudioProcessor array through the captured player's fields.
 */
internal fun HookManager.installAudioChainHook() {
    try {
        // The name lookup walks every captured app / split / feature class loader.
        var audioProcessor = findClass(Compat.AUDIO_PROCESSOR, true)
        if (audioProcessor == null) {
            // Renamed/relocated AudioProcessor: derive the interface from the sink or DSP wiring.
            audioProcessor = discoverAudioProcessorInterface()
            if (audioProcessor != null) {
                EchoPlusLog.d("AudioProcessor interface discovered by structure: ${audioProcessor.name}")
            }
        }
        if (audioProcessor != null) audioProcessorApi = audioProcessor
        val details = ArrayList<String>()
        var strong = 0
        var weak = 0

        if (audioProcessor != null) {
            // 1. DefaultAudioProcessorChain constructor (Echo 1.4.12: created in
            //    MusicService.createRenderersFactory inside buildAudioSink).
            for (chainName in Compat.audioChainCandidates()) {
                val chainClass = findClass(chainName, true) ?: continue
                try {
                    strong += hookProcessorArrayTargets(chainClass, audioProcessor, "ctor", details)
                } catch (t: Throwable) {
                    hookErrors.add("Audio chain ($chainName): ${EchoPlusLog.throwableText(t)}")
                }
            }

            // 2. DefaultAudioSink / Builder wiring. Handles renamed nested chain classes and
            //    builds that call setAudioProcessorChain or setAudioProcessors directly.
            for (sinkName in Compat.audioSinkCandidates()) {
                val sinkClass = findClass(sinkName, true) ?: continue
                try {
                    strong += hookProcessorArrayTargets(sinkClass, audioProcessor, "method", details)
                    strong += hookChainSetter(sinkClass, audioProcessor, details)
                } catch (t: Throwable) {
                    hookErrors.add("Audio chain ($sinkName): ${EchoPlusLog.throwableText(t)}")
                }
            }

            // 3. Echo's DSP controller: append to the list it hands out if present. Weak: the
            //    sink chain in MusicService is built from local processors, not from this list.
            weak += hookDspControllerList(audioProcessor, details)
        }

        // 4. Object-graph attach stays armed as the structural fallback even when a named hook
        //    installed. It is idempotent, so our proxy is never added twice.
        audioAttachArmed = true
        audioWeakHookCount = weak
        val total = audioChainHooks + strong + weak
        if (total > 0) {
            audioChainHooks = total
            audioHookInstalled = true
            audioAttachStatus = "installed (${details.joinToString(", ")}) + graph fallback armed"
            note(
                "Audio chain hook",
                "installed $strong strong / $weak weak hook point(s): ${details.joinToString(", ")}",
            )
        } else {
            audioHookInstalled = true
            audioChainHooks = 0
            audioAttachStatus = "armed: attach on player capture (host audio classes not visible by name)"
            note("Audio chain hook", audioAttachStatus)
            EchoPlusLog.i(
                "Audio chain: no named hook point; will attach our AudioProcessor through the player graph",
            )
            audioProcessorApi?.let { EchoPlusLog.d("AudioProcessor interface resolved: ${it.name}") }
        }
        player?.let { p -> runCatching { attachAudioToPlayerGraph(p) } }
    } catch (t: Throwable) {
        fail("Audio chain hook", t)
    }
}

/**
 * Finds the host AudioProcessor interface without its Media3 name: from a processor-array
 * parameter of the chain/sink, or from Echo's DspControllerImpl.getAudioProcessors() generic type.
 */
private fun HookManager.discoverAudioProcessorInterface(): Class<*>? {
    for (chainName in Compat.audioChainCandidates()) {
        val cls = findClass(chainName) ?: continue
        for (ctor in cls.declaredConstructors) {
            val comp = ctor.parameterTypes.firstOrNull { it.isArray }?.componentType ?: continue
            if (isAudioProcessorComponent(comp)) return comp
        }
        for (method in cls.declaredMethods) {
            val comp = method.parameterTypes.firstOrNull { it.isArray }?.componentType ?: continue
            if (isAudioProcessorComponent(comp)) return comp
        }
    }
    for (sinkName in Compat.audioSinkCandidates()) {
        val cls = findClass(sinkName) ?: continue
        for (method in cls.declaredMethods) {
            val comp = method.parameterTypes.firstOrNull { it.isArray }?.componentType ?: continue
            if (isAudioProcessorComponent(comp)) return comp
            if (method.parameterCount == 1) {
                val param = method.parameterTypes[0]
                if (!param.isInterface) continue
                val getter = param.methods.firstOrNull { it.parameterCount == 0 && it.returnType.isArray }
                val retComp = getter?.returnType?.componentType ?: continue
                if (isAudioProcessorComponent(retComp)) return retComp
            }
        }
    }
    for (dspName in Compat.dspControllerCandidates()) {
        val cls = findClass(dspName) ?: continue
        for (method in cls.declaredMethods) {
            if (method.parameterCount != 0 || method.returnType != List::class.java) continue
            val generic = method.genericReturnType as? ParameterizedType ?: continue
            val arg = generic.actualTypeArguments.firstOrNull() as? Class<*> ?: continue
            if (isAudioProcessorComponent(arg)) return arg
        }
    }
    return null
}

/** Hooks Echo's DspController list getter; it appends our proxy to the returned list. */
private fun HookManager.hookDspControllerList(
    audioProcessor: Class<*>,
    details: MutableList<String>,
): Int {
    var installed = 0
    for (dspName in Compat.dspControllerCandidates()) {
        val dspClass = findClass(dspName, true) ?: continue
        val getter =
            dspClass.declaredMethods.firstOrNull { m ->
                m.parameterCount == 0 &&
                    !Modifier.isStatic(m.modifiers) &&
                    m.returnType == List::class.java &&
                    (m.name == "getAudioProcessors" || genericListElementIs(m, audioProcessor))
            } ?: continue
        val key = "dsp:${dspClass.name}#${getter.name}()"
        if (!hookedAudioMembers.add(key)) continue
        try {
            module.hook(getter).intercept { chain ->
                val original = chain.proceed()
                val list = original as? List<*>
                if (list != null) {
                    val ours = audioProxy(audioProcessor)
                    if (list.none { it === ours }) {
                        val copy = ArrayList<Any?>(list)
                        copy.add(ours)
                        copy
                    } else {
                        original
                    }
                } else {
                    original
                }
            }
            installed++
            details.add("${dspClass.name}.${getter.name}()")
            EchoPlusLog.d(
                "Hook OK audio fallback: class=${dspClass.name} method=${getter.name}()",
            )
        } catch (t: Throwable) {
            hookErrors.add("Audio chain ($dspName): ${EchoPlusLog.throwableText(t)}")
        }
    }
    return installed
}

private fun genericListElementIs(method: Method, expected: Class<*>): Boolean {
    val generic = method.genericReturnType as? ParameterizedType ?: return false
    val arg = generic.actualTypeArguments.firstOrNull() ?: return false
    return arg == expected
}

/** Hooks constructors or methods that take an AudioProcessor[] (or vararg array). */
private fun HookManager.hookProcessorArrayTargets(
    cls: Class<*>,
    audioProcessor: Class<*>,
    kind: String,
    details: MutableList<String>,
): Int {
    var installed = 0
    if (kind == "ctor") {
        for (ctor in cls.declaredConstructors) {
            val params = ctor.parameterTypes
            val index = params.indexOfFirst { p -> p.isArray && p.componentType == audioProcessor }
            if (index < 0) continue
            val key = "ctor:${cls.name}#${params.joinToString(",") { it.name }}"
            if (!hookedAudioMembers.add(key)) continue
            try {
                module.hook(ctor).intercept { chain ->
                    val args = chain.args.toMutableList()
                    args[index] = appendOurProcessor(args[index], audioProcessor)
                    chain.proceed(args.toTypedArray())
                }
                installed++
                details.add("${cls.name}.<init>(${params.joinToString(",") { it.simpleName }})")
                EchoPlusLog.d(
                    "Hook OK audio: class=${cls.name} ctor=(${params.joinToString(",") { it.name }})",
                )
            } catch (t: Throwable) {
                hookErrors.add("Audio chain ctor ${cls.name}: ${EchoPlusLog.throwableText(t)}")
            }
        }
    } else {
        for (method in cls.declaredMethods) {
            val params = method.parameterTypes
            val index = params.indexOfFirst { p -> p.isArray && p.componentType == audioProcessor }
            if (index < 0) continue
            val key = "method:${cls.name}#${method.name}(${params.joinToString(",") { it.name }})"
            if (!hookedAudioMembers.add(key)) continue
            try {
                module.hook(method).intercept { chain ->
                    val args = chain.args.toMutableList()
                    args[index] = appendOurProcessor(args[index], audioProcessor)
                    chain.proceed(args.toTypedArray())
                }
                installed++
                details.add("${cls.name}.${method.name}(${params.joinToString(",") { it.simpleName }})")
                EchoPlusLog.d(
                    "Hook OK audio: class=${cls.name} method=${method.name}(${params.joinToString(",") { it.name }})",
                )
            } catch (t: Throwable) {
                hookErrors.add("Audio chain method ${cls.name}.${method.name}: ${EchoPlusLog.throwableText(t)}")
            }
        }
    }
    return installed
}

/**
 * Hooks setAudioProcessorChain(AudioProcessorChain) and any other one-arg setter whose parameter
 * is a chain interface (matched by shape, not by name, so R8-renamed builds still match). Wraps
 * the supplied chain in a dynamic proxy whose processor-array getter returns the original
 * processors plus ours.
 */
private fun HookManager.hookChainSetter(
    cls: Class<*>,
    audioProcessor: Class<*>,
    details: MutableList<String>,
): Int {
    var installed = 0
    val targets = ArrayList<Method>()
    targets.addAll(cls.declaredMethods)
    for (inner in cls.declaredClasses) {
        if (inner.simpleName == "Builder" || inner.name.startsWith(cls.name + "\$Builder")) {
            targets.addAll(inner.declaredMethods)
        }
    }
    for (method in targets) {
        if (method.parameterCount != 1) continue
        val param = method.parameterTypes[0]
        if (!param.isInterface) continue
        val getter =
            param.methods.firstOrNull { m ->
                if (m.parameterCount != 0 || !m.returnType.isArray) return@firstOrNull false
                val comp = m.returnType.componentType ?: return@firstOrNull false
                comp == audioProcessor || isAudioProcessorComponent(comp)
            } ?: continue
        val key = "setter:${cls.name}#${method.name}(${param.name})"
        if (!hookedAudioMembers.add(key)) continue
        try {
            module.hook(method).intercept { chain ->
                val original = chain.args.getOrNull(0)
                if (original == null) {
                    chain.proceed()
                } else {
                    val wrapped =
                        Proxy.newProxyInstance(
                            param.classLoader,
                            arrayOf(param),
                            ChainProxyHandler(this@hookChainSetter, original, audioProcessor, getter),
                        )
                    chain.proceed(arrayOf<Any?>(wrapped))
                }
            }
            installed++
            details.add("${cls.name}.${method.name}(${param.simpleName})")
            EchoPlusLog.d(
                "Hook OK audio chain setter: class=${cls.name} method=${method.name} param=${param.name}",
            )
        } catch (t: Throwable) {
            hookErrors.add("Audio chain setter ${cls.name}.${method.name}: ${EchoPlusLog.throwableText(t)}")
        }
    }
    return installed
}

private class ChainProxyHandler(
    private val manager: HookManager,
    private val original: Any,
    private val audioProcessor: Class<*>,
    private val getter: Method,
) : InvocationHandler {
    override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? {
        if (method.declaringClass == Any::class.java) {
            return when (method.name) {
                "toString" -> "EchoPlusChainProxy($original)"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                else -> null
            }
        }
        if (
            method.name == getter.name &&
                method.parameterCount == 0 &&
                method.returnType.isArray
        ) {
            val base = runCatching { getter.invoke(original) }.getOrNull()
            return manager.appendOurProcessor(base, audioProcessor)
        }
        return runCatching {
                if (args == null) method.invoke(original) else method.invoke(original, *args)
            }
            .getOrElse { defaultValueFor(method.returnType) }
    }
}

internal fun HookManager.audioProxy(iface: Class<*>): Any =
    synchronized(audioProxies) {
        audioProxies.getOrPut(iface) {
            Proxy.newProxyInstance(
                iface.classLoader,
                arrayOf(iface),
                AudioProcessorHandler(processor),
            )
        }
    }

internal fun HookManager.appendOurProcessor(existing: Any?, iface: Class<*>): Any {
    val length = if (existing == null) 0 else ReflectArray.getLength(existing)
    val ours = audioProxy(iface)
    if (existing != null) {
        for (i in 0 until length) {
            if (ReflectArray.get(existing, i) === ours) return existing
        }
    }
    val result = ReflectArray.newInstance(iface, length + 1)
    val names = ArrayList<String>()
    if (existing != null) {
        for (i in 0 until length) {
            val item = ReflectArray.get(existing, i)
            names.add(item?.javaClass?.name ?: "null")
            ReflectArray.set(result, i, item)
        }
    }
    ReflectArray.set(result, length, ours)
    names.add(ours.javaClass.name + " (ours)")
    audioProcessorInserted++
    EchoPlusLog.i(
        "Binaural renderer inserted at index $length of ${length + 1}: [${names.joinToString(", ")}]",
    )
    return result
}

internal fun defaultValueFor(type: Class<*>): Any? =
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

/**
 * Talks to the host's AudioProcessor interface by signature and method name. Obfuscated builds
 * rename configure/isActive/isEnded/queueInput/queueEndOfStream/getOutput, so the handler maps
 * them by descriptors and by call order (configure is followed by isActive; isEnded is called
 * before queueInput).
 */
private class AudioProcessorHandler(
    private val processor: EchoPlusSpatialProcessor,
) : InvocationHandler {
    @Volatile private var formatClass: Class<*>? = null
    @Volatile private var formatCtor: java.lang.reflect.Constructor<*>? = null
    @Volatile private var activeBoolName: String? = null
    @Volatile private var endedBoolName: String? = null
    @Volatile private var justConfigured = false
    @Volatile private var inputQueued = false
    private var blocksSinceLog = 0
    private var lastTelemetryState = ""

    /** Logs the DSP telemetry at every state change and about every 5 seconds after that. */
    private fun logTelemetry() {
        val t = processor.telemetry
        val state = "${t.active}/${t.processing}/${t.bypassActive}"
        if (state != lastTelemetryState) {
            lastTelemetryState = state
            blocksSinceLog = 0
            EchoPlusLog.i(processor.telemetryLine())
        } else {
            blocksSinceLog++
            if (blocksSinceLog >= 300) {
                blocksSinceLog = 0
                EchoPlusLog.i(processor.telemetryLine())
            }
        }
    }

    override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? {
        val name = method.name
        val params = method.parameterTypes
        val ret = method.returnType
        if (method.declaringClass == Any::class.java) {
            return when (name) {
                "toString" -> "EchoPlusSpatialProcessor(proxy)"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                else -> null
            }
        }
        // queueInput(ByteBuffer)
        if (params.size == 1 && params[0] == ByteBuffer::class.java && ret == java.lang.Void.TYPE) {
            val buffer = args?.getOrNull(0) as? ByteBuffer
            if (buffer != null) processor.queueInput(buffer)
            inputQueued = true
            logTelemetry()
            return null
        }
        // getOutput() -> ByteBuffer
        if (params.isEmpty() && ret == ByteBuffer::class.java) {
            return processor.getOutput()
        }
        // configure(AudioFormat) -> AudioFormat
        if (params.size == 1 && ret == params[0] && params[0] != ByteBuffer::class.java) {
            justConfigured = true
            activeBoolName = null
            endedBoolName = null
            return configure(args?.getOrNull(0))
        }
        // getDurationAfterProcessorApplied(long) -> long default method
        if (params.size == 1 && params[0] == java.lang.Long.TYPE && ret == java.lang.Long.TYPE) {
            return args?.getOrNull(0) ?: 0L
        }
        // isActive() / isEnded()
        if (params.isEmpty() && ret == java.lang.Boolean.TYPE) {
            if (name == "isActive") return processor.isActive()
            if (name == "isEnded") return processor.isEnded()
            if (justConfigured) {
                activeBoolName = name
                justConfigured = false
                endedBoolName = null
                EchoPlusLog.d("AudioProcessor boolean mapping: isActive=$name (obfuscated)")
                return processor.isActive()
            }
            if (name == activeBoolName) return processor.isActive()
            if (name == endedBoolName) return processor.isEnded()
            if (activeBoolName != null && endedBoolName == null) {
                endedBoolName = name
                EchoPlusLog.d("AudioProcessor boolean mapping: isEnded=$name (obfuscated)")
                return processor.isEnded()
            }
            // Not mapped yet: isEnded is the safe answer and is false before end of stream.
            return processor.isEnded()
        }
        // flush() / reset() / queueEndOfStream()
        if (params.isEmpty() && ret == java.lang.Void.TYPE) {
            return when {
                name == "flush" -> {
                    processor.flush()
                    justConfigured = false
                    inputQueued = false
                    null
                }
                name == "reset" -> {
                    processor.reset()
                    justConfigured = false
                    activeBoolName = null
                    endedBoolName = null
                    inputQueued = false
                    null
                }
                name == "queueEndOfStream" -> {
                    processor.queueEndOfStream()
                    null
                }
                justConfigured -> {
                    // A no-arg void method after configure is flush in Media3's pipeline.
                    processor.flush()
                    justConfigured = false
                    inputQueued = false
                    null
                }
                inputQueued -> {
                    processor.queueEndOfStream()
                    null
                }
                else -> {
                    processor.flush()
                    inputQueued = false
                    null
                }
            }
        }
        EchoPlusLog.w("AudioProcessor.${method.name}(${params.joinToString { it.name }}) is not handled; returning default")
        return defaultValueFor(ret)
    }

    private fun configure(input: Any?): Any? {
        if (input == null) return null
        val cls = input.javaClass
        val format = readAudioFormat(cls, input)
        if (format == null) {
            EchoPlusLog.w("AudioFormat fields could not be read from ${cls.name}; spatial stage disabled")
            processor.disable()
            return input
        }
        val (rate, channels, encoding) = format
        val out =
            runCatching { processor.configure(rate, channels, encoding) }
                .getOrElse {
                    EchoPlusLog.e("Spatial configure failed; stage disabled", it)
                    processor.disable()
                    return input
                }
        EchoPlusLog.i(
            "AudioProcessor.configure: in=${rate}Hz/${channels}ch/enc$encoding " +
                "out=${out[0]}Hz/${out[1]}ch/enc${out[2]} active=${processor.isActive()} " +
                "processing=${processor.isProcessing()} (live switch)",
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

    private fun readAudioFormat(cls: Class<*>, input: Any): Triple<Int, Int, Int>? {
        // Plain names first.
        val direct =
            runCatching {
                Triple(
                    cls.getField("sampleRate").getInt(input),
                    cls.getField("channelCount").getInt(input),
                    cls.getField("encoding").getInt(input),
                )
            }
                .getOrNull()
        if (direct != null) return direct
        // Obfuscated names: identify by values and the bytesPerFrame relationship.
        val ints = ArrayList<Pair<java.lang.reflect.Field, Int>>()
        for (f in cls.declaredFields) {
            if (f.type != Int::class.javaPrimitiveType) continue
            runCatching {
                f.isAccessible = true
                ints.add(f to f.getInt(input))
            }
        }
        if (ints.isEmpty()) return null
        for (iRate in ints.indices) {
            val rate = ints[iRate].second
            if (rate !in 8000..768000) continue
            for (iCh in ints.indices) {
                if (iCh == iRate) continue
                val ch = ints[iCh].second
                if (ch !in 1..8) continue
                for (iEnc in ints.indices) {
                    if (iEnc == iRate || iEnc == iCh) continue
                    val enc = ints[iEnc].second
                    if (
                        enc != EchoPlusSpatialProcessor.ENCODING_PCM_16BIT &&
                            enc != EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT
                    ) {
                        continue
                    }
                    val bpf = ch * (if (enc == EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT) 4 else 2)
                    for (iBpf in ints.indices) {
                        if (iBpf == iRate || iBpf == iCh || iBpf == iEnc) continue
                        if (ints[iBpf].second == bpf) {
                            return Triple(rate, ch, enc)
                        }
                    }
                }
            }
        }
        val rate = ints.firstOrNull { it.second in 8000..768000 }?.second ?: return null
        val enc =
            if (ints.any { it.second == EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT && it.second != rate })
                EchoPlusSpatialProcessor.ENCODING_PCM_FLOAT
            else EchoPlusSpatialProcessor.ENCODING_PCM_16BIT
        val ch =
            ints.firstOrNull { it.second in 1..8 && it.second != enc && it.second != rate }?.second ?: 2
        return Triple(rate, ch, enc)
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
}
