package com.photobooth.app

import android.app.Application

/** Process-wide startup: parse assigned filter LUTs off the UI thread. */
class PhotoboothApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SessionIdleWatchdog.install(this)
        val app = this
        Thread({
            try {
                SelphyFilterLutStore.preloadAssigned(app)
            } catch (_: Exception) {
            }
        }, "selphy-lut-preload").apply {
            isDaemon = true
            start()
        }
    }
}
