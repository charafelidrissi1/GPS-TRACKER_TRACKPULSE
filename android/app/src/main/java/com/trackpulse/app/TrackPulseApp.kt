package com.trackpulse.app

import android.app.Application
import com.trackpulse.app.data.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TrackPulseApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val (store, _) = ServiceLocator.init(this)
        scope.launch { store.load() }
    }
}
