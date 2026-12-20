package com.photobooth.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network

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
            try {
                QrUploadQueue.resumePending(app)
            } catch (_: Exception) {
            }
        }, "selphy-lut-preload").apply {
            isDaemon = true
            start()
        }
        watchConnectivity()
    }

    /**
     * Whenever the internet comes back, make sure every waiting upload is running again (a backed-off or
     * parked upload would otherwise sit idle for a long time after the connection returns).
     */
    private fun watchConnectivity() {
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Thread({
                        try {
                            QrUploadQueue.kick(this@PhotoboothApp)
                        } catch (_: Exception) {
                        }
                    }, "qr-queue-kick").apply {
                        isDaemon = true
                        start()
                    }
                }
            })
        } catch (_: Exception) {
        }
    }
}
