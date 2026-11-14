package com.tubo.android.lumia

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import com.tubo.android.data.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * Conversa com o Tubo do Lumia pela rede Wi-Fi (sem servidor). O app do Lumia
 * precisa estar aberto. Descoberta por UDP (47823) e pedidos por TCP (47824).
 */
object LumiaBridge {
    private const val PORTA_DESCOBERTA = 47823
    private const val PORTA_PEDIDOS = 47824

    data class Lumia(val name: String, val address: String)

    /** Procura o Tubo do Lumia no Wi-Fi por alguns segundos. */
    suspend fun discover(context: Context, millis: Long = 2500): List<Lumia> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, Lumia>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 500
                val msg = "TUBO?".toByteArray()
                val targets = broadcastAddresses(context) + InetAddress.getByName("255.255.255.255")
                val end = System.currentTimeMillis() + millis
                var lastSend = 0L
                val buf = ByteArray(512)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() - lastSend > 800) {
                        targets.forEach { runCatching { socket.send(DatagramPacket(msg, msg.size, it, PORTA_DESCOBERTA)) } }
                        lastSend = System.currentTimeMillis()
                    }
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        val text = String(p.data, 0, p.length)
                        if (text.startsWith("TUBO!")) {
                            val ip = p.address.hostAddress ?: continue
                            found[ip] = Lumia(text.removePrefix("TUBO!").trim().ifEmpty { "Lumia" }, ip)
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        }
        found.values.toList()
    }

    private fun broadcastAddresses(context: Context): List<InetAddress> {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val props = cm.getLinkProperties(cm.activeNetwork) ?: return emptyList()
        return props.linkAddresses.mapNotNull { la ->
            val addr = la.address as? Inet4Address ?: return@mapNotNull null
            val prefix = la.prefixLength
            val ip = addr.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xff) }
            val mask = if (prefix == 0) 0 else -1 shl (32 - prefix)
            val bc = ip or mask.inv()
            InetAddress.getByAddress(byteArrayOf((bc shr 24).toByte(), (bc shr 16).toByte(), (bc shr 8).toByte(), bc.toByte()))
        }
    }

    private suspend fun request(lumia: Lumia, body: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(lumia.address, PORTA_PEDIDOS), 4000)
                s.soTimeout = 10_000
                s.getOutputStream().apply { write((body.toString() + "\n").toByteArray()); flush() }
                val line = s.getInputStream().bufferedReader().readLine() ?: return@use null
                JSONObject(line)
            }
        }.getOrNull()
    }

    /** Abre o vídeo no Lumia, no mesmo ponto. */
    suspend fun open(lumia: Lumia, videoUrl: String, title: String, positionMs: Long): Boolean {
        val id = Uri.parse(videoUrl).getQueryParameter("v") ?: return false
        val r = request(lumia, JSONObject().put("acao", "abrir").put("id", id).put("titulo", title).put("pos", positionMs / 1000))
        return r?.optBoolean("ok") == true
    }

    data class SyncResult(val toAndroid: Int, val toLumia: Int)

    /** Junta as inscrições dos dois aparelhos (não apaga nada). null se não deu. */
    suspend fun syncSubscriptions(lumia: Lumia): SyncResult? {
        val remote = request(lumia, JSONObject().put("acao", "inscricoes")) ?: return null
        val arr = remote.optJSONArray("canais") ?: JSONArray()
        val lumiaChannels = (0 until arr.length()).map { arr.getJSONObject(it) }
            .map { Triple(it.optString("id"), it.optString("nome"), it.optString("avatar")) }
            .filter { it.first.startsWith("UC") }

        val local = Library.subscriptions.first()
        val localIds = local.mapNotNull { channelId(it.url) }.toSet()

        // Lumia → Android
        val toAndroid = lumiaChannels.filter { it.first !in localIds }
            .map { "https://www.youtube.com/channel/${it.first}" to it.second.ifEmpty { it.first } }
        val added = Library.addSubscriptions(toAndroid)

        // Android → Lumia
        val lumiaIds = lumiaChannels.map { it.first }.toSet()
        val toLumia = JSONArray()
        local.forEach { s ->
            val id = channelId(s.url) ?: return@forEach
            if (id !in lumiaIds) toLumia.put(JSONObject().put("id", id).put("nome", s.name).put("avatar", s.avatar ?: ""))
        }
        val sent = if (toLumia.length() == 0) 0
        else request(lumia, JSONObject().put("acao", "inscrever").put("canais", toLumia))?.optInt("adicionados") ?: return null
        return SyncResult(added, sent)
    }

    private fun channelId(url: String): String? =
        Regex("/channel/(UC[\\w-]{22})").find(url)?.groupValues?.get(1)
}
