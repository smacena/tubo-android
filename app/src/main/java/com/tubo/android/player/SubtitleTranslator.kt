package com.tubo.android.player

import com.tubo.android.net.Http
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import okhttp3.Request

/**
 * Traduz uma legenda WebVTT inteira para português no próprio celular
 * (ML Kit), mantendo os tempos originais.
 */
object SubtitleTranslator {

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

    /**
     * Traduz no próprio celular (ML Kit). Na primeira vez baixa o modelo do idioma
     * (~30 MB cada). Lotes de linhas unidas por quebra de linha; se o número de
     * linhas não bater, traduz o lote linha por linha (é rápido, roda local).
     */
    private fun translateAll(texts: List<String>, from: String, to: String): List<String>? {
        val source = TranslateLanguage.fromLanguageTag(from) ?: return null
        val target = TranslateLanguage.fromLanguageTag(to) ?: TranslateLanguage.PORTUGUESE
        if (source == target) return texts
        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build(),
        )
        return try {
            onStatus?.invoke("baixando tradutor…")
            Tasks.await(translator.downloadModelIfNeeded(DownloadConditions.Builder().build()))
            onStatus?.invoke("traduzindo…")
            val out = ArrayList<String>(texts.size)
            texts.chunked(25).forEach { batch ->
                val joined = Tasks.await(translator.translate(batch.joinToString("\n")))
                val parts = joined.split("\n").map { it.trim() }
                if (parts.size == batch.size) out += parts
                else batch.forEach { out += Tasks.await(translator.translate(it)).trim() }
            }
            out
        } catch (e: Exception) {
            android.util.Log.w("SubtitleTranslator", "tradução falhou", e)
            null
        } finally {
            translator.close()
        }
    }

    /** Recebe mensagens de andamento ("baixando tradutor…") para a interface. */
    @Volatile var onStatus: ((String) -> Unit)? = null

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


}
