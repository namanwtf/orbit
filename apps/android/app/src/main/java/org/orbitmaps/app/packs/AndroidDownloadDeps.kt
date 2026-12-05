package org.orbitmaps.app.packs

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.StatFs
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File

/**
 * The default network through ConnectivityManager (ACCESS_NETWORK_STATE).
 * A network without NOT_METERED (mobile data, a metered hotspot) counts as
 * mobile data. The callback is registered only while [changes] is collected,
 * i.e. while a download waits for a network; nothing listens otherwise.
 */
class ConnectivityNetworkWatch(context: Context) : NetworkWatch {
    private val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun current(): NetworkKind {
        val manager = cm ?: return NetworkKind.UNMETERED
        val network = manager.activeNetwork ?: return NetworkKind.NONE
        return kind(manager.getNetworkCapabilities(network))
    }

    override fun changes(): Flow<NetworkKind> = callbackFlow {
        val manager = cm
        if (manager == null) {
            trySend(NetworkKind.UNMETERED)
            awaitClose { }
            return@callbackFlow
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(current())
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(kind(caps))
            }

            override fun onLost(network: Network) {
                trySend(current())
            }
        }
        trySend(current())
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged()

    private fun kind(caps: NetworkCapabilities?): NetworkKind = when {
        caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkKind.NONE
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> NetworkKind.UNMETERED
        // Some phones report a temporarily unmetered network (e.g. an unlimited plan) only through this capability.
        android.os.Build.VERSION.SDK_INT >= 30 && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED) -> NetworkKind.UNMETERED
        else -> NetworkKind.METERED
    }
}

/** Free bytes on the volume of [dir] (StatFs), for the storage check before a download. */
class StatFsSpace(private val dir: () -> File) : FreeSpace {
    constructor(dir: File) : this({ dir })

    override fun availableBytes(): Long {
        val d = dir()
        d.mkdirs()
        return runCatching { StatFs(d.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
    }
}
