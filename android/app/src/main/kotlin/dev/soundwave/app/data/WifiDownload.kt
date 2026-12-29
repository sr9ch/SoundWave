package dev.soundwave.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class WifiRequired : Exception()

/** Do not bind the process: a download must never change routing for account or playback calls. */
internal suspend fun <T> downloadOnWifi(context: Context?, download: suspend () -> T): T = coroutineScope {
    val manager = context?.getSystemService(ConnectivityManager::class.java) ?: throw WifiRequired()
    fun wifi() = manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    if (!wifi()) throw WifiRequired()
    val transfer = async(start = kotlinx.coroutines.CoroutineStart.LAZY) { download() }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transfer.cancel()
        }
        override fun onLost(network: Network) { transfer.cancel() }
    }
    manager.registerDefaultNetworkCallback(callback)
    try {
        if (!wifi()) throw WifiRequired()
        transfer.await()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive() // Logout or ViewModel cancellation is not a Wi-Fi error.
        throw WifiRequired()
    } finally {
        manager.unregisterNetworkCallback(callback)
    }
}
