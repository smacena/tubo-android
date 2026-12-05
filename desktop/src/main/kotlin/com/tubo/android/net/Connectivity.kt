package com.tubo.android.net

import com.tubo.android.platform.Context
import kotlinx.coroutines.delay
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

/** Saber se há internet e esperar ela voltar (queda de Wi-Fi, troca de rede). */
object Connectivity {

    /** Interfaces de rede reais (ignora loopback, Docker, máquinas virtuais, VPN de túnel). */
    private fun realInterfaces(): List<NetworkInterface> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { n ->
            n.isUp && !n.isLoopback && !n.isVirtual &&
                listOf("docker", "veth", "virbr", "br-", "vmnet", "vboxnet", "lxc", "lxd", "tun", "tap").none { n.name.startsWith(it) } &&
                n.inetAddresses.toList().any { it is Inet4Address && !it.isLinkLocalAddress }
        }
    }.getOrDefault(emptyList())

    fun isOnline(context: Context): Boolean = realInterfaces().isNotEmpty()

    /** Há Wi-Fi ou cabo (rede local), onde a TV também pode estar. */
    fun hasWifi(context: Context): Boolean = realInterfaces().isNotEmpty()

    /** Suspende até aparecer uma rede (a conferência é a cada 2 segundos). */
    suspend fun awaitNetwork(context: Context, wifiOnly: Boolean = false) {
        while (!(if (wifiOnly) hasWifi(context) else isOnline(context))) delay(2_000)
    }

    private var meteredAt = 0L
    private var meteredValue = false

    /**
     * Rede "medida" (ex.: celular como roteador, marcada no NetworkManager).
     * Sem NetworkManager, considera que não é medida.
     */
    fun isMetered(): Boolean {
        val now = System.currentTimeMillis()
        if (now - meteredAt < 30_000) return meteredValue
        meteredAt = now
        meteredValue = runCatching {
            val p = ProcessBuilder("nmcli", "-t", "-g", "GENERAL.METERED", "dev", "show").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(3, TimeUnit.SECONDS)
            out.lines().any { it.trim() == "yes" || it.trim().startsWith("yes") }
        }.getOrDefault(false)
        return meteredValue
    }
}

/** Se há algo tocando ou transmitindo (para a atualização automática não interromper). */
object PlaybackActivity {
    @Volatile var playing = false
    val busy: Boolean get() = playing
}
