package com.aragonite.alexandria.app.notes

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/** Default-route hint, not proof of server reachability. TLS/admission remain authoritative. */
internal class SharedSyncNetworkMonitor(context:Context) {
    private val manager=context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private var callback:ConnectivityManager.NetworkCallback?=null
    @Synchronized fun start(changed:(Boolean)->Unit) {
        if(callback!=null) return
        changed(false)
        val cb=object:ConnectivityManager.NetworkCallback() {
            private var current:Network?=null
            override fun onAvailable(network:Network) = synchronized(this@SharedSyncNetworkMonitor) {
                if(callback===this) {current=network;changed(true)}
            }
            override fun onLost(network:Network) = synchronized(this@SharedSyncNetworkMonitor) {
                if(callback===this && current==network) {current=null;changed(false)}
            }
        }
        callback=cb
        try {checkNotNull(manager).registerDefaultNetworkCallback(cb)}
        catch(_:Exception) {callback=null;changed(false)}
    }
    @Synchronized fun stop() {
        val cb=callback ?: return
        callback=null
        runCatching {manager?.unregisterNetworkCallback(cb)}
    }
}
