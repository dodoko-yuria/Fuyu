// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal fun recommendationNetworkAllowed(wifiOnly: Boolean, internet: Boolean, wifi: Boolean) =
    internet && (!wifiOnly || wifi)

internal class RecommendationNetwork(context: Context) {
    private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    fun allowed(wifiOnly: Boolean): Boolean {
        val network = manager?.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return recommendationNetworkAllowed(wifiOnly, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }
    fun changes() = callbackFlow<Boolean> {
        fun send() { trySend(allowed(true)) }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = send()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = send()
            override fun onLost(network: Network) = send()
        }
        send()
        val registered = runCatching { manager?.registerDefaultNetworkCallback(callback); manager != null }.getOrDefault(false)
        awaitClose { if (registered) runCatching { manager?.unregisterNetworkCallback(callback) } }
    }
    suspend fun <T> guarded(wifiOnly: Boolean, block: suspend () -> T): T = coroutineScope {
        if (!allowed(wifiOnly)) throw CancellationException("Recommendation network unavailable")
        val watch = if (wifiOnly) launch {
            changes().collect { if (!it || !allowed(true)) this@coroutineScope.cancel(CancellationException("Wi-Fi disconnected")) }
        } else null
        try { block() } finally { watch?.cancel() }
    }
}
