package dev.novacraft.echoplus.hooks

import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import java.lang.reflect.Method

/**
 * Navigation hook. Navigation is optional: a missing, shrunk or relocated NavController logs one
 * informational line and leaves all other hooks untouched. Compose/custom routers simply skip it.
 */
internal fun HookManager.installNavigationHook() {
    try {
        val found = ArrayList<Pair<String, Class<*>>>()
        for (name in Compat.navControllerCandidates()) {
            val cls = findClass(name, true)
            if (cls != null) found.add(name to cls)
        }
        if (found.isEmpty()) {
            // Echo 1.4.12 uses Compose Navigation (rememberNavController / NavHost). If the
            // NavController class is renamed or not visible through any loader, skip this hook.
            val msg =
                "skipped: NavController not visible in any loader (optional; Compose/custom " +
                    "navigation or a shrunk class name); other hooks stay installed"
            classStatus["Navigation hook"] = msg
            EchoPlusLog.i("Navigation hook $msg")
            return
        }
        EchoPlusLog.d(
            "Navigation classes found: ${found.joinToString(", ") { "${it.first} -> ${it.second.name}" }}",
        )
        val methods = LinkedHashMap<String, Method>()
        for ((_, cls) in found) {
            var current: Class<*>? = cls
            var depth = 0
            while (current != null && current != Any::class.java && depth < 8) {
                for (m in current.declaredMethods) {
                    if (m.name != "navigate") continue
                    if (m.parameterTypes.firstOrNull() != String::class.java) continue
                    if (java.lang.reflect.Modifier.isStatic(m.modifiers)) continue
                    val key =
                        "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString(",") { it.name }})"
                    methods[key] = m
                }
                current = current.superclass
                depth++
            }
        }
        if (methods.isEmpty()) {
            val msg = "skipped: NavController found but has no navigate(String) overload"
            classStatus["Navigation hook"] = msg
            EchoPlusLog.i("Navigation hook $msg")
            return
        }
        var installed = 0
        val hookedNames = ArrayList<String>()
        for (method in methods.values) {
            try {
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
                installed++
                hookedNames.add("${method.declaringClass.simpleName}.${method.name}(${method.parameterTypes.joinToString(",") { it.simpleName }})")
                EchoPlusLog.d(
                    "Hook OK navigation: class=${method.declaringClass.name} " +
                        "method=${method.name}(${method.parameterTypes.joinToString(",") { it.name }})",
                )
            } catch (t: Throwable) {
                hookErrors.add(
                    "Navigation ${method.declaringClass.name}.${method.name}: ${EchoPlusLog.throwableText(t)}",
                )
            }
        }
        if (installed > 0) {
            navHookInstalled = true
            note("Navigation hook", "installed on $installed overload(s): ${hookedNames.joinToString(", ")}")
        } else {
            classStatus["Navigation hook"] = "skipped: navigate(String) hook installation failed"
            EchoPlusLog.w("Navigation hook: no overload could be hooked")
        }
    } catch (t: Throwable) {
        // Navigation is optional. A broken or missing router must not affect other hooks.
        classStatus["Navigation hook"] = "skipped: ${t.javaClass.simpleName}: ${t.message}"
        EchoPlusLog.w("Navigation hook skipped; Echo stays unchanged", t)
    }
}
