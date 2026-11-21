package com.tubo.android.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Saber se há internet e esperar ela voltar (túnel, elevador, troca de rede). */
object Connectivity {

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun hasWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@any false
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }
    }

    /** Suspende até aparecer uma rede com internet (ou só Wi-Fi, se [wifiOnly]). */
    suspend fun awaitNetwork(context: Context, wifiOnly: Boolean = false) {
        if (if (wifiOnly) hasWifi(context) else isOnline(context)) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        suspendCancellableCoroutine { cont ->
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val ok = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        (!wifiOnly || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
                    if (ok && cont.isActive) {
                        runCatching { cm.unregisterNetworkCallback(this) }
                        cont.resume(Unit)
                    }
                }
            }
            val request = android.net.NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .apply {
                    if (wifiOnly) {
                        addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                    }
                }
                .build()
            runCatching { cm.registerNetworkCallback(request, callback) }
                .onFailure { if (cont.isActive) cont.resume(Unit) }
            cont.invokeOnCancellation { runCatching { cm.unregisterNetworkCallback(callback) } }
        }
    }
}

/** Se há algo tocando ou transmitindo (para a atualização automática não interromper). */
object PlaybackActivity {
    @Volatile var playing = false
    val busy: Boolean get() = playing || com.tubo.android.cast.CastController.state.value != null
}
