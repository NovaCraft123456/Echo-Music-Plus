package dev.novacraft.echoplus

import android.app.Application
import dev.novacraft.echoplus.core.SofaFiles
import dev.novacraft.echoplus.data.RemotePrefsBridge
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

/**
 * Module app entry. The framework binds its service here; the service is the only writer of the
 * remote preferences that the injected module reads inside Echo Music.
 */
class EchoPlusApp : Application(), XposedServiceHelper.OnServiceListener {

    override fun onCreate() {
        super.onCreate()
        RemotePrefsBridge.attach(this)
        XposedServiceHelper.registerListener(this)
        // SOFA HRTFs for the preview: the bundled test file plus imported files.
        SofaFiles.loadBundled()
        SofaFiles.loadDirectory(filesDir)
    }

    override fun onServiceBind(service: XposedService) {
        RemotePrefsBridge.bind(service)
    }

    override fun onServiceDied(service: XposedService) {
        RemotePrefsBridge.unbind(service)
    }
}
