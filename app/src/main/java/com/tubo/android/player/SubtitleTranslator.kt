package com.tubo.android.player

import com.tubo.android.net.Http
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray

/**
 * Traduz uma legenda WebVTT inteira para português pelo Google Tradutor
 * (endpoint gratuito, sem conta), mantendo os tempos originais.
 */
object SubtitleTranslator {

    private const val MAX_CHARS = 4000
    private val tagRegex = Regex("<[^>]+>")

    fun translateVtt(vtt: String, from: String, to: String = "pt"): String? {
        val lines = vtt.replace("\r\n", "\n").split("\n")
        // Índices das linhas de texto (as que vêm depois de uma linha de tempo "-->")
        val textIdx = mutableListOf<Int>()
        var inCue = false
        lines.forEachIndexed { i, line ->
            when {
                line.contains("-->") -> inCue = true
                line.isBlank() -> inCue = false
                inCue -> textIdx += i
            }
        }
        if (textIdx.isEmpty()) return null

        val cleaned = textIdx.map { lines[it].replace(tagRegex, "").trim() }
        val unique = cleaned.filter { it.isNotEmpty() }.distinct()
        val translated = translateAll(unique, from, to) ?: return null
        val map = unique.zip(translated).toMap()

        val out = lines.toMutableList()
        textIdx.forEachIndexed { k, i ->
            val src = cleaned[k]
            out[i] = if (src.isEmpty()) "" else map[src] ?: src
        }
        // Linhas de tempo do YouTube às vezes trazem posição "align:start position:0%": mantém
        return out.joinToString("\n")
    }

    /** Traduz em lotes (4 ao mesmo tempo), uma frase por linha. */
    private fun translateAll(texts: List<String>, from: String, to: String): List<String>? {
        val batches = mutableListOf<List<String>>()
        var batch = mutableListOf<String>()
        var size = 0
        for (t in texts) {
            val line = t.replace("\n", " ")
            if (size + line.length + 1 > MAX_CHARS && batch.isNotEmpty()) {
                batches += batch; batch = mutableListOf(); size = 0
            }
            batch += line
            size += line.length + 1
        }
        if (batch.isNotEmpty()) batches += batch

        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        return try {
            batches.map { b -> pool.submit<List<String>> { translateBatch(b, from, to, depth = 0) } }
                .flatMap { it.get() }
                .takeIf { it.size == texts.size }
        } catch (e: Exception) {
            null
        } finally {
            pool.shutdown()
        }
    }

    /**
     * Se o número de linhas não bater, divide o lote ao meio (em vez de traduzir
     * linha por linha, que levava minutos em vídeos longos).
     */
    private fun translateBatch(batch: List<String>, from: String, to: String, depth: Int): List<String> {
        val got = request(batch.joinToString("\n"), from, to)?.split("\n")?.map { it.trim() }
        if (got != null && got.size == batch.size) return got
        if (batch.size == 1 || depth > 6) return got?.takeIf { batch.size == 1 }?.let { listOf(it.joinToString(" ")) } ?: batch
        val half = batch.size / 2
        return translateBatch(batch.subList(0, half), from, to, depth + 1) +
            translateBatch(batch.subList(half, batch.size), from, to, depth + 1)
    }

    /**
     * Prepara a legenda em português num arquivo: tenta a tradução do YouTube;
     * se vier vazia, baixa a original e traduz aqui. null se não der.
     */
    fun translateToFile(sourceUri: String, from: String, outFile: java.io.File): java.io.File? {
        val base = sourceUri.replace(Regex("&fmt=[^&#]*"), "").replace(Regex("&tlang=[^&#]*"), "") + "&fmt=vtt"
        val vtt = download("$base&tlang=pt")?.takeIf { it.contains("-->") }
            ?: download(base)?.takeIf { it.contains("-->") }?.let { translateVtt(it, from) }
            ?: return null
        outFile.parentFile?.mkdirs()
        outFile.writeText(vtt)
        return outFile
    }

    private fun download(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()
        Http.client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
    }.getOrNull()

    private fun request(text: String, from: String, to: String): String? = runCatching {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t&sl=${from.ifEmpty { "auto" }}&tl=$to"
        val req = Request.Builder().url(url).post(FormBody.Builder().add("q", text).build())
            .header("User-Agent", Http.USER_AGENT).build()
        Http.client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) return null
            val sentences = JSONArray(response.body.string()).getJSONArray(0)
            buildString { for (i in 0 until sentences.length()) append(sentences.getJSONArray(i).optString(0)) }
        }
    }.getOrNull()
}
