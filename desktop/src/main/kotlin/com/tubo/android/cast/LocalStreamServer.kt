package com.tubo.android.cast

import com.tubo.android.platform.Context
import com.tubo.android.player.YoutubeStreamInterceptor
import com.tubo.android.platform.Log
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Servidor HTTP mínimo na rede Wi-Fi: a TV pede o vídeo ao celular, e o celular
 * busca no YouTube (do jeito que o YouTube aceita) e repassa. Também entrega
 * manifestos e arquivos baixados.
 */
object LocalStreamServer {
    private const val TAG = "LocalStreamServer"
    private const val CHUNK = 4L * 1024 * 1024

    sealed interface Route {
        /** Texto fixo (manifesto DASH). */
        data class Text(val body: String, val contentType: String) : Route
        /** Repassa um link do YouTube, com pedidos em pedaços. */
        data class Proxy(val url: String, val contentType: String, val length: Long) : Route
        /** Arquivo baixado no celular. */
        data class FileRoute(val file: File, val contentType: String) : Route
    }

    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val routes = ConcurrentHashMap<String, Route>()
    /** Prefixo aleatório: outros aparelhos da rede não adivinham os endereços. */
    private var token = UUID.randomUUID().toString().take(12)

    val port: Int get() = server?.localPort ?: 0

    @Synchronized
    fun start() {
        if (server != null) return
        val s = ServerSocket(0)
        server = s
        pool.execute {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { handle(client) }.onFailure { Log.d(TAG, "conexão: ${it.message}") } }
            }
        }
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        routes.clear()
        token = UUID.randomUUID().toString().take(12)
    }

    /** Registra um caminho e devolve a URL completa que a TV vai usar. */
    fun publish(context: Context, name: String, route: Route): String {
        start()
        routes[name] = route
        return "http://${localIp(context)}:$port/$token/$name"
    }

    fun unpublish(name: String) { routes.remove(name) }

    fun clearRoutes() {
        routes.clear()
        requested.clear()
    }

    /** Registra um caminho para o player do próprio app (VLC) e devolve a URL local. */
    fun publishLocal(name: String, route: Route): String {
        start()
        routes[name] = route
        return "http://127.0.0.1:$port/$token/$name"
    }

    /**
     * Endereço do computador que a TV vai usar: o da rede local (Wi-Fi ou cabo), nunca o de
     * Docker, máquinas virtuais ou VPN.
     */
    fun localIp(context: Context): String {
        val candidates = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .filter { n -> listOf("docker", "veth", "virbr", "br-", "vmnet", "vboxnet", "lxc", "lxd", "tun", "tap").none { n.name.startsWith(it) } }
                .sortedBy { n -> if (n.name.startsWith("wl")) 0 else if (n.name.startsWith("en") || n.name.startsWith("eth")) 1 else 2 }
                .flatMap { it.inetAddresses.toList() }
                .filter { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
        }.getOrDefault(emptyList())
        return candidates.firstOrNull()?.hostAddress ?: "127.0.0.1"
    }

    // ---------- Velocidade medida (qualidade automática) ----------

    private class Sample(val at: Long, val bytes: Long, val nanos: Long)
    private val samples = java.util.ArrayDeque<Sample>()

    private fun recordSample(bytes: Long, nanos: Long) {
        if (bytes < 64 * 1024 || nanos <= 0) return
        synchronized(samples) {
            samples.addLast(Sample(System.currentTimeMillis(), bytes, nanos))
            while (samples.size > 12) samples.removeFirst()
        }
    }

    /** Bits por segundo baixados do YouTube nos últimos 40 s; null se não houve download. */
    fun throughputBps(): Long? = synchronized(samples) {
        val recent = samples.filter { System.currentTimeMillis() - it.at < 40_000 }
        if (recent.isEmpty()) return null
        val bytes = recent.sumOf { it.bytes }
        val nanos = recent.sumOf { it.nanos }
        (bytes * 8 * 1e9 / nanos).toLong()
    }

    /** Rotas que a TV já pediu (para saber se ela conseguiu chegar no celular). */
    val requested: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** A TV chegou a pedir alguma coisa desde o começo da transmissão. */
    @Volatile var tvReached = false

    // ---------- Atendimento ----------

    private fun handle(socket: Socket) = socket.use { s ->
        s.soTimeout = 30_000
        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
        val requestLine = reader.readLine() ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val parts = requestLine.split(" ")
        val method = parts.getOrNull(0) ?: return
        val path = parts.getOrNull(1)?.substringBefore('?') ?: return
        val out = s.getOutputStream()

        if (method == "OPTIONS") {
            writeHead(out, 204, "No Content", mapOf("Content-Length" to "0"))
            return
        }
        val segs = path.trim('/').split('/')
        val route = if (segs.size == 2 && segs[0] == token) routes[segs[1]] else null
        if (route == null) {
            writeHead(out, 404, "Not Found", mapOf("Content-Length" to "0"))
            return
        }
        if (!s.inetAddress.isLoopbackAddress) {
            tvReached = true
            if (requested.add(segs[1])) CastLog.add("a TV pediu ${segs[1]}")
        }
        val range = headers["range"]?.let(::parseRange)
        val headOnly = method == "HEAD"
        when (route) {
            is Route.Text -> {
                val bytes = route.body.toByteArray()
                writeHead(out, 200, "OK", mapOf("Content-Type" to route.contentType, "Content-Length" to bytes.size.toString()))
                if (!headOnly) out.write(bytes)
            }
            is Route.FileRoute -> serveFile(out, route, range, headOnly)
            is Route.Proxy -> serveProxy(out, route, range, headOnly)
        }
        out.flush()
    }

    private fun parseRange(h: String): Pair<Long, Long?>? {
        val m = Regex("""bytes=(\d*)-(\d*)""").find(h) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        return start to m.groupValues[2].toLongOrNull()
    }

    private fun mediaHeaders(type: String) = mapOf(
        "Content-Type" to type,
        "Accept-Ranges" to "bytes",
        // Smart TVs (DLNA) pedem estes cabeçalhos para tocar enquanto baixa
        "transferMode.dlna.org" to "Streaming",
        "contentFeatures.dlna.org" to "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000",
    )

    private fun serveFile(out: OutputStream, route: Route.FileRoute, range: Pair<Long, Long?>?, headOnly: Boolean) {
        val total = route.file.length()
        val start = range?.first ?: 0
        val end = (range?.second ?: (total - 1)).coerceAtMost(total - 1)
        val h = mediaHeaders(route.contentType) + mapOf("Content-Length" to (end - start + 1).toString()) +
            (if (range != null) mapOf("Content-Range" to "bytes $start-$end/$total") else emptyMap())
        writeHead(out, if (range != null) 206 else 200, if (range != null) "Partial Content" else "OK", h)
        if (headOnly) return
        RandomAccessFile(route.file, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(256 * 1024)
            var left = end - start + 1
            while (left > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
        }
    }

    /** Busca no YouTube em pedaços de 4 MB (pedidos muito grandes são cortados). */
    private fun serveProxy(out: OutputStream, route: Route.Proxy, range: Pair<Long, Long?>?, headOnly: Boolean) {
        var total = route.length
        if (total <= 0) total = probeLength(route.url)
        if (total <= 0) {
            writeHead(out, 502, "Bad Gateway", mapOf("Content-Length" to "0"))
            return
        }
        val start = range?.first ?: 0
        val end = (range?.second ?: (total - 1)).coerceAtMost(total - 1)
        val h = mediaHeaders(route.contentType) + mapOf("Content-Length" to (end - start + 1).toString()) +
            (if (range != null) mapOf("Content-Range" to "bytes $start-$end/$total") else emptyMap())
        writeHead(out, if (range != null) 206 else 200, if (range != null) "Partial Content" else "OK", h)
        if (headOnly) return
        var pos = start
        val buf = ByteArray(256 * 1024)
        while (pos <= end) {
            val chunkEnd = minOf(end, pos + CHUNK - 1)
            val req = Request.Builder().url(route.url).header("Range", "bytes=$pos-$chunkEnd").build()
            val chunkStart = pos
            val t0 = System.nanoTime()
            YoutubeStreamInterceptor.mediaClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    CastLog.add("YouTube respondeu ${resp.code} ao buscar o vídeo para a TV")
                    throw IllegalStateException("YouTube respondeu ${resp.code}")
                }
                val input = resp.body.byteStream()
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    pos += n
                }
                recordSample(pos - chunkStart, System.nanoTime() - t0)
            }
        }
    }

    private fun probeLength(url: String): Long = runCatching {
        val req = Request.Builder().url(url).header("Range", "bytes=0-0").build()
        YoutubeStreamInterceptor.mediaClient.newCall(req).execute().use { r ->
            r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
        }
    }.getOrDefault(-1L)

    private fun writeHead(out: OutputStream, code: Int, reason: String, headers: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 $code $reason\r\n")
        // A TV (Chromecast) roda uma página web: precisa de CORS
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Headers: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
        sb.append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
        sb.append("Connection: close\r\n")
        headers.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
    }
}
