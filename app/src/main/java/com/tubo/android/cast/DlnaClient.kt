package com.tubo.android.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Smart TVs (DLNA/UPnP): descoberta na rede Wi-Fi e controle da reprodução. */
object DlnaClient {
    private const val TAG = "DlnaClient"
    private const val AVT = "urn:schemas-upnp-org:service:AVTransport:1"

    data class Device(val name: String, val controlUrl: String, val location: String, val renderingUrl: String? = null)

    private val http = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).build()

    /** Procura TVs por alguns segundos (SSDP). */
    suspend fun discover(context: Context, seconds: Int = 4): List<Device> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wifi.createMulticastLock("tubo-dlna").apply { setReferenceCounted(false); acquire() }
        val locations = LinkedHashSet<String>()
        try {
            MulticastSocket().use { socket ->
                socket.soTimeout = 800
                val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\nST: $AVT\r\n\r\n").toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                val end = System.currentTimeMillis() + seconds * 1000
                var lastSend = 0L
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() - lastSend > 1500) {
                        socket.send(DatagramPacket(msg, msg.size, group, 1900))
                        lastSend = System.currentTimeMillis()
                    }
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length)
                        Regex("(?im)^location:\\s*(\\S+)").find(text)?.groupValues?.get(1)?.let { locations += it }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "descoberta falhou", e)
        } finally {
            runCatching { lock.release() }
        }
        locations.mapNotNull { runCatching { describe(it) }.getOrNull() }.distinctBy { it.controlUrl }
    }

    private fun describe(location: String): Device? {
        val xml = http.newCall(Request.Builder().url(location).build()).execute().use { it.body.string() }
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(xml.byteInputStream())
        val name = doc.getElementsByTagNameNS("*", "friendlyName").item(0)?.textContent?.trim() ?: "TV"
        val base = doc.getElementsByTagNameNS("*", "URLBase").item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() } ?: location
        val services = doc.getElementsByTagNameNS("*", "service")
        var transport: String? = null
        var rendering: String? = null
        for (i in 0 until services.length) {
            val s = services.item(i) as Element
            val type = s.getElementsByTagNameNS("*", "serviceType").item(0)?.textContent ?: continue
            val control = s.getElementsByTagNameNS("*", "controlURL").item(0)?.textContent?.trim() ?: continue
            val url = URL(URL(base), control).toString()
            if (type.contains("AVTransport")) transport = url
            // Volume da TV fica em outro serviço
            if (type.contains("RenderingControl")) rendering = url
        }
        return transport?.let { Device(name, it, location, rendering) }
    }

    // ---------- Controle (SOAP) ----------

    private const val RCS = "urn:schemas-upnp-org:service:RenderingControl:1"

    private fun soap(device: Device, action: String, args: String, service: String = AVT, url: String = device.controlUrl): String? = runCatching {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:$action xmlns:u="$service"><InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"""
        val req = Request.Builder().url(url)
            .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .header("SOAPACTION", "\"$service#$action\"")
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) { Log.w(TAG, "$action falhou: ${r.code} $text"); null } else text
        }
    }.getOrNull()

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    suspend fun load(device: Device, url: String, title: String, contentType: String): Boolean = withContext(Dispatchers.IO) {
        val protocol = "http-get:*:$contentType:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
            """<item id="0" parentID="-1" restricted="1"><dc:title>${esc(title)}</dc:title><upnp:class>object.item.videoItem</upnp:class>""" +
            """<res protocolInfo="$protocol">${esc(url)}</res></item></DIDL-Lite>"""
        soap(device, "Stop", "")
        val ok = soap(device, "SetAVTransportURI", "<CurrentURI>${esc(url)}</CurrentURI><CurrentURIMetaData>${esc(didl)}</CurrentURIMetaData>") != null
        ok && soap(device, "Play", "<Speed>1</Speed>") != null
    }

    suspend fun play(device: Device) = withContext(Dispatchers.IO) { soap(device, "Play", "<Speed>1</Speed>") != null }
    suspend fun pause(device: Device) = withContext(Dispatchers.IO) { soap(device, "Pause", "") != null }
    suspend fun stop(device: Device) = withContext(Dispatchers.IO) { soap(device, "Stop", "") != null }

    suspend fun seek(device: Device, positionMs: Long) = withContext(Dispatchers.IO) {
        val s = positionMs / 1000
        soap(device, "Seek", "<Unit>REL_TIME</Unit><Target>%d:%02d:%02d</Target>".format(s / 3600, s / 60 % 60, s % 60)) != null
    }

    /** Volume da TV (0 a 100), ou null se a TV não informar. */
    suspend fun getVolume(device: Device): Int? = withContext(Dispatchers.IO) {
        val url = device.renderingUrl ?: return@withContext null
        val r = soap(device, "GetVolume", "<Channel>Master</Channel>", RCS, url) ?: return@withContext null
        Regex("<CurrentVolume>(\\d+)<").find(r)?.groupValues?.get(1)?.toIntOrNull()
    }

    suspend fun setVolume(device: Device, volume: Int) = withContext(Dispatchers.IO) {
        val url = device.renderingUrl ?: return@withContext false
        soap(device, "SetVolume", "<Channel>Master</Channel><DesiredVolume>${volume.coerceIn(0, 100)}</DesiredVolume>", RCS, url) != null
    }

    data class Status(val playing: Boolean, val stopped: Boolean, val positionMs: Long, val durationMs: Long)

    suspend fun status(device: Device): Status? = withContext(Dispatchers.IO) {
        val pos = soap(device, "GetPositionInfo", "") ?: return@withContext null
        val transport = soap(device, "GetTransportInfo", "") ?: return@withContext null
        val state = Regex("<CurrentTransportState>([^<]*)<").find(transport)?.groupValues?.get(1).orEmpty()
        Status(
            playing = state == "PLAYING" || state == "TRANSITIONING",
            stopped = state == "STOPPED" || state == "NO_MEDIA_PRESENT",
            positionMs = parseTime(Regex("<RelTime>([^<]*)<").find(pos)?.groupValues?.get(1)),
            durationMs = parseTime(Regex("<TrackDuration>([^<]*)<").find(pos)?.groupValues?.get(1)),
        )
    }

    private fun parseTime(t: String?): Long {
        val p = t?.substringBefore('.')?.split(':')?.mapNotNull { it.toLongOrNull() } ?: return 0
        return if (p.size == 3) (p[0] * 3600 + p[1] * 60 + p[2]) * 1000 else 0
    }
}
