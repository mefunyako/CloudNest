package com.cloudnest.app.transfer

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

internal class WifiNetworks(connectivity: ConnectivityManager) {
    private val connected = MutableStateFlow(emptySet<Network>())
    val networks = connected.asStateFlow()

    init {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                connected.update {
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) it + network else it - network
                }
            }

            override fun onLost(network: Network) { connected.update { it - network } }
        })
    }

    suspend fun awaitNetwork(preferred: Network?): Network? = withTimeoutOrNull(90_000L) {
        val available = networks.first { it.isNotEmpty() }
        preferred?.takeIf { it in available } ?: available.first()
    }

    suspend fun <T> whileConnected(network: Network, action: suspend () -> T): T? = coroutineScope {
        if (network !in networks.value) return@coroutineScope null
        val disconnected = async { networks.first { network !in it }; null }
        val result = async { action() }
        try {
            select {
                disconnected.onAwait { it }
                result.onAwait { it }
            }
        } finally {
            disconnected.cancel()
            result.cancel()
        }
    }
}
