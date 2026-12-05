package com.tubo.android.player

import com.tubo.android.cast.LocalStreamServer

/**
 * Velocidade da internet, para a qualidade automática: usa o que o servidor local acabou de
 * baixar do YouTube (medida real); sem isso, faz um teste curto.
 */
object Bandwidth {
    @Volatile private var lastProbeBps: Long? = null
    @Volatile private var lastProbeAt = 0L

    /** Bits por segundo; null se não deu para medir. */
    fun bitsPerSecond(): Long? {
        LocalStreamServer.throughputBps()?.let { return it }
        val now = System.currentTimeMillis()
        if (now - lastProbeAt < 60_000) return lastProbeBps
        lastProbeAt = now
        lastProbeBps = runCatching { probe() }.getOrNull()
        return lastProbeBps
    }

    /** Baixa um arquivo de teste do próprio Google (~1 MB) e mede. */
    private fun probe(): Long? {
        val req = okhttp3.Request.Builder().url("https://www.gstatic.com/generate_204").build()
        val client = com.tubo.android.net.Http.client
        // Resposta vazia não serve para medir banda; usa um recurso estático maior do Google
        val big = okhttp3.Request.Builder().url("https://www.gstatic.com/images/branding/googlelogo/2x/googlelogo_color_272x92dp.png").build()
        client.newCall(req).execute().close()
        val start = System.nanoTime()
        var bytes = 0L
        client.newCall(big).execute().use { r ->
            if (!r.isSuccessful) return null
            val input = r.body.byteStream()
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; bytes += n }
        }
        val secs = (System.nanoTime() - start) / 1e9
        if (bytes < 5_000 || secs <= 0) return null
        // Arquivo pequeno mede mal a banda cheia: tratamos como piso, não como teto
        return maxOf((bytes * 8 / secs).toLong(), 8_000_000L)
    }
}
