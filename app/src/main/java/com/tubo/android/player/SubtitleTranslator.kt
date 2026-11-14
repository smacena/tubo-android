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
        // Tira as posições das linhas de tempo (o YouTube manda "align:start position:0%",
        // que joga a legenda para o canto esquerdo): fica centralizada embaixo
        out.indices.filter { out[it].contains("-->") }.forEach { i ->
            val parts = out[i].trim().split(Regex("\\s+"))
            if (parts.size >= 3) out[i] = "${parts[0]} --> ${parts[2]}"
        }
        textIdx.forEachIndexed { k, i ->
            val src = cleaned[k]
            out[i] = if (src.isEmpty()) "" else map[src] ?: src
        }
        // Linhas de tempo do YouTube às vezes trazem posição "align:start position:0%": mantém
        return out.joinToString("\n")
    }

    /** Até este tamanho tenta o Google Tradutor online primeiro (melhor qualidade). */
    private const val ONLINE_MAX_CHARS = 30_000
    private const val ONLINE_BATCH_CHARS = 4_000
    private const val ONLINE_PAUSE_MS = 1_500L

    /**
     * Legendas curtas/médias: Google Tradutor online, um bloco por vez com pausa
     * (para não parecer robô). Se o Google recusar, o que falta vai para o celular.
     * Legendas longas: direto no celular.
     */
    private fun translateAll(texts: List<String>, from: String, to: String): List<String>? {
        val total = texts.sumOf { it.length + 1 }
        if (total > ONLINE_MAX_CHARS) return translateOnDevice(texts, from, to)

        val batches = mutableListOf<List<String>>()
        var batch = mutableListOf<String>()
        var size = 0
        for (t in texts) {
            if (size + t.length + 1 > ONLINE_BATCH_CHARS && batch.isNotEmpty()) {
                batches += batch; batch = mutableListOf(); size = 0
            }
            batch += t.replace("\n", " "); size += t.length + 1
        }
        if (batch.isNotEmpty()) batches += batch

        onStatus?.invoke("traduzindo…")
        val out = ArrayList<String>(texts.size)
        for ((i, b) in batches.withIndex()) {
            if (i > 0) Thread.sleep(ONLINE_PAUSE_MS)
            val got = requestOnline(b.joinToString("\n"), from, to)?.split("\n")?.map { it.trim() }
            if (got == null || got.size != b.size) {
                // Google recusou (ou bagunçou as linhas): termina no celular
                val rest = translateOnDevice(batches.drop(i).flatten(), from, to) ?: return null
                return out + rest
            }
            out += got
        }
        return out
    }

    private fun requestOnline(text: String, from: String, to: String): String? = runCatching {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t&sl=$from&tl=$to"
        val req = Request.Builder().url(url).post(okhttp3.FormBody.Builder().add("q", text).build())
            .header("User-Agent", Http.USER_AGENT).build()
        Http.client.newCall(req).execute().use { response ->
            // Bloqueio vem como 429 ou redireciona para a página de verificação (HTML)
            if (!response.isSuccessful || response.request.url.host != "translate.googleapis.com") return null
            val sentences = org.json.JSONArray(response.body.string()).getJSONArray(0)
            buildString { for (k in 0 until sentences.length()) append(sentences.getJSONArray(k).optString(0)) }
        }
    }.getOrNull()

    /**
     * Traduz no próprio celular (ML Kit). Na primeira vez baixa o modelo do idioma
     * (~30 MB cada). Lotes de linhas unidas por quebra de linha; se o número de
     * linhas não bater, traduz o lote linha por linha (é rápido, roda local).
     */
    private fun translateOnDevice(texts: List<String>, from: String, to: String): List<String>? {
        val source = TranslateLanguage.fromLanguageTag(from) ?: return null
        val target = TranslateLanguage.fromLanguageTag(to) ?: TranslateLanguage.PORTUGUESE
        if (source == target) return texts
        // Tudo dentro do try: qualquer falha do tradutor vira "não deu", nunca fecha o app
        var translator: com.google.mlkit.nl.translate.Translator? = null
        return try {
            translator = Translation.getClient(
                TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build(),
            )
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
        } catch (e: Throwable) {
            android.util.Log.w("SubtitleTranslator", "tradução falhou", e)
            null
        } finally {
            runCatching { translator?.close() }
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
