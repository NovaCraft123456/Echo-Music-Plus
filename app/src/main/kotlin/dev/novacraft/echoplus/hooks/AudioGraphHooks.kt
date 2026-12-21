package dev.novacraft.echoplus.hooks

import android.content.Context
import dev.novacraft.echoplus.core.EchoPlusLog
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Runtime object-graph attach for R8-obfuscated builds.
 *
 * The official Echo 1.4.12 APK renames or merges every Media3 audio class, so no name-based hook
 * point exists. From the captured player we walk its fields (renderer array -> AudioRenderer ->
 * AudioSink -> chain -> AudioProcessor[]), identify the host AudioProcessor interface by method
 * signatures, and replace the array with original processors plus our dynamic proxy.
 */
internal fun HookManager.attachAudioToPlayerGraph(player: Any) {
    // Never gated on a flag: the named chain hooks may have been skipped or only partially
    // installed. The array update is idempotent, so attaching is safe after a named hook too.
    synchronized(audioAttachLock) {
        if (attachedPlayers.contains(player)) return
        try {
            val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
            val queue = ArrayDeque<Pair<Any, Int>>()
            queue.add(player to 0)
            var attached = 0
            var arraysSeen = 0
            while (queue.isNotEmpty() && visited.size < 4000) {
                val (obj, depth) = queue.removeFirst()
                if (!visited.add(obj)) continue
                if (obj is String || obj is Class<*>) continue
                val fields = instanceFields(obj.javaClass)
                for (field in fields) {
                    if (field.type.isPrimitive) continue
                    val value = runCatching { field.get(obj) }.getOrNull() ?: continue
                    if (value.javaClass.isArray) {
                        val comp = value.javaClass.componentType ?: continue
                        if (isAudioProcessorComponent(comp)) {
                            arraysSeen++
                            val iface = comp as? Class<*>
                            if (iface != null) {
                                val updated = appendOurProcessor(value, iface)
                                if (updated !== value) {
                                    runCatching { field.set(obj, updated) }
                                        .onSuccess {
                                            attached++
                                            EchoPlusLog.i(
                                                "Attached binaural processor through graph: " +
                                                    "${obj.javaClass.name}.${field.name} " +
                                                    "(interface ${iface.name}, length ${ReflectArray.getLength(value)} -> ${ReflectArray.getLength(updated)})",
                                            )
                                            EchoPlusLog.d(
                                                "Matched audio array: class=${obj.javaClass.name} field=${field.name} " +
                                                    "interface=${iface.name}",
                                            )
                                        }
                                        .onFailure {
                                            EchoPlusLog.e(
                                                "Could not set audio processor array ${obj.javaClass.name}.${field.name}",
                                                it,
                                            )
                                        }
                                }
                            }
                        } else if (depth < 6 && !comp.isPrimitive) {
                            val len = ReflectArray.getLength(value)
                            // Renderer arrays lead straight to the audio sink; visit them first.
                            for (i in minOf(len, 12) - 1 downTo 0) {
                                val item = ReflectArray.get(value, i) ?: continue
                                if (isTraversable(item)) queue.addFirst(item to depth + 2)
                            }
                        }
                    } else if (depth < 10 && isTraversable(value)) {
                        if (isAudioSinkLike(value)) queue.addFirst(value to depth + 1)
                        else queue.addLast(value to depth + 1)
                    }
                }
            }
            if (attached > 0) {
                attachedPlayers.add(player)
                audioHookInstalled = true
                audioAttachArmed = true
                audioAttachStatus = "attached via player graph ($attached array(s))"
                classStatus["Audio chain hook"] = audioAttachStatus
            } else if (arraysSeen > 0) {
                EchoPlusLog.w("Audio graph scan saw $arraysSeen processor arrays but could not update them")
            } else {
                EchoPlusLog.w(
                    "Audio graph scan found no AudioProcessor array from ${player.javaClass.name} " +
                        "(visited=${visited.size})",
                )
            }
        } catch (t: Throwable) {
            EchoPlusLog.e("Audio graph attach failed; Echo stays unchanged", t)
            hookErrors.add("Audio chain graph attach: ${EchoPlusLog.throwableText(t)}")
        }
    }
}

private fun HookManager.instanceFields(cls: Class<*>): List<Field> =
    fieldCache.getOrPut(cls) {
        val list = ArrayList<Field>()
        var current: Class<*>? = cls
        var depth = 0
        while (current != null && current != Any::class.java && depth < 10) {
            for (f in current.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (f.type.isPrimitive) continue
                runCatching { f.isAccessible = true }
                list.add(f)
            }
            current = current.superclass
            depth++
        }
        list
    }

private fun isTraversable(value: Any): Boolean {
    val cls = value.javaClass
    if (cls.isPrimitive || cls.isArray) return false
    val name = cls.name
    if (
        name.startsWith("java.") ||
            name.startsWith("javax.") ||
            name.startsWith("android.") ||
            name.startsWith("kotlin.") ||
            name.startsWith("kotlinx.") ||
            name.startsWith("dalvik.") ||
            name.startsWith("sun.")
    ) {
        return false
    }
    if (
        value is Context ||
            value is android.os.Looper ||
            value is android.os.Handler ||
            value is Thread ||
            value is ClassLoader ||
            value is java.lang.reflect.AccessibleObject ||
            value is Collection<*> ||
            value is Map<*, *> ||
            value is Throwable
    ) {
        return false
    }
    return true
}

private fun HookManager.isAudioSinkLike(value: Any): Boolean =
    audioSinkCache.getOrPut(value.javaClass) {
        var cls: Class<*>? = value.javaClass
        var found = false
        while (cls != null && !found) {
            for (iface in cls.interfaces) {
                if (
                    iface.methods.any { m ->
                        m.parameterCount == 3 &&
                            m.parameterTypes[0] == ByteBuffer::class.java &&
                            m.parameterTypes[1] == java.lang.Long.TYPE &&
                            m.parameterTypes[2] == java.lang.Integer.TYPE &&
                            m.returnType == java.lang.Boolean.TYPE
                    }
                ) {
                    found = true
                    break
                }
            }
            cls = cls.superclass
        }
        found
    }

internal fun HookManager.isAudioProcessorComponent(comp: Class<*>): Boolean =
    audioComponentCache.getOrPut(comp) {
        if (!comp.isInterface) return@getOrPut false
        val methods = comp.methods
        val hasQueue =
            methods.any {
                it.parameterCount == 1 &&
                    it.parameterTypes[0] == ByteBuffer::class.java &&
                    it.returnType == java.lang.Void.TYPE
            }
        val hasOutput =
            methods.any { it.parameterCount == 0 && it.returnType == ByteBuffer::class.java }
        val hasBool =
            methods.any { it.parameterCount == 0 && it.returnType == java.lang.Boolean.TYPE }
        hasQueue && hasOutput && hasBool
    }
