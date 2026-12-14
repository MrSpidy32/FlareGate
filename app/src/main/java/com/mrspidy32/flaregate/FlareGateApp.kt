package com.mrspidy32.flaregate

import android.app.Application
import com.mrspidy32.flaregate.data.TunnelPreferencesRepository
import com.mrspidy32.flaregate.tunnel.TunnelRuntimeController

class FlareGateApp : Application() {

    lateinit var preferencesRepository: TunnelPreferencesRepository
        private set

    lateinit var runtimeController: TunnelRuntimeController
        private set

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = TunnelPreferencesRepository(this)
        runtimeController = TunnelRuntimeController(this)
    }
}
