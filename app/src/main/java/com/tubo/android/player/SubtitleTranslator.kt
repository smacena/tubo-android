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

    /** Traduz em lotes, uma frase por linha; confere se voltou o mesmo número de linhas. */
    private fun translateAll(texts: List<String>, from: String, to: String): List<String>? {
        val result = mutableListOf<String>()
        var batch = mutableListOf<String>()
        var size = 0
        fun flush(): Boolean {
            if (batch.isEmpty()) return true
            val got = request(batch.joinToString("\n"), from, to)?.split("\n")?.map { it.trim() }
            if (got != null && got.size == batch.size) {
                result += got
            } else {
                // Número de linhas não bateu: traduz uma por uma
                batch.forEach { result += (request(it, from, to)?.trim() ?: it) }
            }
            batch = mutableListOf()
            size = 0
            return true
        }
        for (t in texts) {
            if (size + t.length + 1 > MAX_CHARS) flush()
            batch += t.replace("\n", " ")
            size += t.length + 1
        }
        flush()
        return result.takeIf { it.size == texts.size }
    }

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
