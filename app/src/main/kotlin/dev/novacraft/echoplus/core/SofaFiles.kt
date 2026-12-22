package dev.novacraft.echoplus.core

import android.os.ParcelFileDescriptor
import dev.novacraft.echoplus.audio.SofaRegistry
import io.github.libxposed.api.XposedModule
import java.io.File

/**
 * SOFA file discovery for both sides of the module.
 *
 * - The bundled test HRTF is a Java resource inside this APK (`app/src/main/resources/hrtf`),
 *   so the dashboard and the injected module can load it the same way.
 * - Imported files live in the dashboard's files directory; in Echo's process the same list
 *   is read through libxposed's remote-file API (`listRemoteFiles` / `openRemoteFile`).
 *
 * Everything is defensive: a missing resource or an unavailable remote-file API leaves the
 * registry unchanged and the measured-HRTF path falls back to the estimated model.
 */
object SofaFiles {

    /** Registry id of the bundled test HRTF. */
    const val BUNDLED_ID = "echo-test-hrtf.sofa"

    private const val BUNDLED_RESOURCE = "hrtf/testfile.sofa"

    private var bundledLoaded = false
    private val remoteSeen = HashSet<String>()

    /** Registers the bundled SOFA resource once. Works in both processes. */
    @Synchronized
    fun loadBundled() {
        if (bundledLoaded) return
        val bytes =
            runCatching {
                SofaFiles::class.java.classLoader
                    ?.getResourceAsStream(BUNDLED_RESOURCE)
                    ?.use { it.readBytes() }
            }.getOrNull()
        if (bytes != null && bytes.isNotEmpty()) {
            SofaRegistry.put(BUNDLED_ID, bytes)
            bundledLoaded = true
        }
    }

    /** Registers every `.sofa` file in [dir] (the dashboard's files directory). */
    fun loadDirectory(dir: File?) {
        if (dir == null || !dir.isDirectory) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".sofa", ignoreCase = true)) {
                runCatching { file.readBytes() }
                    .getOrNull()
                    ?.let { SofaRegistry.put(file.name, it) }
            }
        }
    }

    /**
     * Registers `.sofa` files from the module's shared data directory. Called from the
     * injected process; when the remote-file API is unavailable this does nothing.
     */
    @Synchronized
    fun loadRemote(module: XposedModule?) {
        if (module == null) return
        val names = runCatching { module.listRemoteFiles() }.getOrNull() ?: return
        for (name in names) {
            if (!name.endsWith(".sofa", ignoreCase = true)) continue
            if (!remoteSeen.add(name)) continue
            val bytes =
                runCatching {
                    val descriptor = module.openRemoteFile(name)
                    ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
                }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                SofaRegistry.put(name, bytes)
            } else {
                // Allow a retry on the next poll (file may be mid-write).
                remoteSeen.remove(name)
            }
        }
    }

    /** Ids currently available in this process. */
    fun ids(): List<String> = SofaRegistry.ids()
}
