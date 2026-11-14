package com.tubo.android.player

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.tubo.android.net.Http
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray

/** Um trecho de legenda: tempo e linhas de texto (já sem marcações). */
data class SubtitleCue(val startMs: Long, val endMs: Long, val lines: List<String>)

/** Leitura de legendas WebVTT e motores de tradução (Google online e ML Kit no celular). */
object SubtitleTranslator {

    private val tagRegex = Regex("<[^>]+>")
    private val timeRegex = Regex("""(\d+:)?(\d{1,2}):(\d{2})[.,](\d{3})""")

    // ---------- Leitura ----------

    fun parseVtt(vtt: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val lines = vtt.replace("\r\n", "\n").split("\n")
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.contains("-->")) {
                val parts = line.split("-->")
                val start = parseTime(parts[0].trim())
                val end = parseTime(parts[1].trim().split(Regex("\\s+"))[0])
                val text = mutableListOf<String>()
                i++
                while (i < lines.size && lines[i].isNotBlank()) {
                    lines[i].replace(tagRegex, "").trim().takeIf { it.isNotEmpty() }?.let { text += it }
                    i++
                }
                if (start != null && end != null && text.isNotEmpty()) cues += SubtitleCue(start, end, text)
            } else {
                i++
            }
        }
        return cues.sortedBy { it.startMs }
    }

    private fun parseTime(s: String): Long? {
        val m = timeRegex.find(s) ?: return null
        val h = m.groupValues[1].removeSuffix(":").toLongOrNull() ?: 0
        return ((h * 60 + m.groupValues[2].toLong()) * 60 + m.groupValues[3].toLong()) * 1000 + m.groupValues[4].toLong()
    }

    fun toVtt(cues: List<SubtitleCue>): String = buildString {
        append("WEBVTT\n\n")
        cues.forEach { c -> append(fmt(c.startMs)).append(" --> ").append(fmt(c.endMs)).append('\n'); c.lines.forEach { append(it).append('\n') }; append('\n') }
    }

    private fun fmt(ms: Long) = "%02d:%02d:%02d.%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    fun download(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()
        Http.client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
    }.getOrNull()

    // ---------- Google Tradutor online ----------

    /** Uma frase por linha; null se o Google recusar ou bagunçar as linhas. */
    fun translateOnline(lines: List<String>, from: String, to: String): List<String>? = runCatching {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t&sl=$from&tl=$to"
        val req = Request.Builder().url(url).post(FormBody.Builder().add("q", lines.joinToString("\n")).build())
            .header("User-Agent", Http.USER_AGENT).build()
        Http.client.newCall(req).execute().use { response ->
            // Bloqueio vem como 429 ou redireciona para a página de verificação (HTML)
            if (!response.isSuccessful || response.request.url.host != "translate.googleapis.com") return null
            val sentences = JSONArray(response.body.string()).getJSONArray(0)
            val text = buildString { for (k in 0 until sentences.length()) append(sentences.getJSONArray(k).optString(0)) }
            text.split("\n").map { it.trim() }.takeIf { it.size == lines.size }
        }
    }.getOrNull()

    // ---------- ML Kit no celular ----------

    /** Abre o tradutor do celular (baixa o modelo na primeira vez). null se não der. */
    fun openOnDevice(from: String, to: String): Translator? = runCatching {
        val source = TranslateLanguage.fromLanguageTag(from) ?: return null
        val target = TranslateLanguage.fromLanguageTag(to) ?: TranslateLanguage.PORTUGUESE
        val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build())
        try {
            Tasks.await(translator.downloadModelIfNeeded(DownloadConditions.Builder().build()))
            translator
        } catch (e: Throwable) {
            runCatching { translator.close() }
            null
        }
    }.getOrNull()

    fun translateOnDevice(translator: Translator, lines: List<String>): List<String>? = runCatching {
        val joined = Tasks.await(translator.translate(lines.joinToString("\n")))
        val parts = joined.split("\n").map { it.trim() }
        if (parts.size == lines.size) parts else lines.map { Tasks.await(translator.translate(it)).trim() }
    }.getOrNull()
}
