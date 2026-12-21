package dev.novacraft.echoplus

import android.app.Application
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
    }

    override fun onServiceBind(service: XposedService) {
        RemotePrefsBridge.bind(service)
    }

    override fun onServiceDied(service: XposedService) {
        RemotePrefsBridge.unbind(service)
    }
}
