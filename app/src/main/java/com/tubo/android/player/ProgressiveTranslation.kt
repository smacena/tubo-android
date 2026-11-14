package com.tubo.android.player

import android.util.Log
import com.google.mlkit.nl.translate.Translator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Legenda em português traduzida aos poucos: começa pelo trecho que está passando,
 * segue para frente e depois volta ao começo. Se a pessoa pular no vídeo, a tradução
 * vai junto. O app desenha a legenda por cima do vídeo (sem recarregar o player).
 */
class ProgressiveTranslation(
    val videoUrl: String,
    private val sourceUri: String,
    private val from: String,
    private val cacheFile: File,
    private val positionMs: () -> Long,
) {
    data class State(
        val cues: List<SubtitleCue> = emptyList(),
        /** Texto traduzido de cada trecho (null = ainda não traduzido). */
        val translated: List<List<String>?> = emptyList(),
        val status: String = "preparando…",
        val done: Boolean = false,
        val failed: Boolean = false,
    ) {
        val progress: Float get() = if (translated.isEmpty()) 0f else translated.count { it != null }.toFloat() / translated.size
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    private val translatedLines = HashMap<String, String>()
    private var onlineAllowed = true
    private var device: Translator? = null

    fun start(scope: CoroutineScope) {
        job = scope.launch(Dispatchers.IO) { run() }
    }

    fun cancel() {
        job?.cancel()
        runCatching { device?.close() }
    }

    /** Texto em português para a posição atual (ou null). */
    fun textAt(positionMs: Long): String? {
        val s = _state.value
        // Pode haver trechos sobrepostos (legenda automática): mostra o último que começou
        var lo = 0
        var hi = s.cues.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (s.cues[mid].startMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        var i = found
        while (i >= 0 && i > found - 5) {
            val c = s.cues[i]
            if (positionMs < c.endMs) return s.translated.getOrNull(i)?.joinToString("\n")
            i--
        }
        return null
    }

    private suspend fun run() {
        // Já traduzida antes: carrega tudo de uma vez
        if (cacheFile.length() > 0) {
            val cues = SubtitleTranslator.parseVtt(cacheFile.readText())
            if (cues.isNotEmpty()) {
                _state.value = State(cues, cues.map { it.lines }, "pronta", done = true)
                return
            }
        }
        val base = sourceUri.replace(Regex("&fmt=[^&#]*"), "").replace(Regex("&tlang=[^&#]*"), "") + "&fmt=vtt"
        // A tradução do YouTube, quando funciona, vem completa
        SubtitleTranslator.download("$base&tlang=pt")?.let(SubtitleTranslator::parseVtt)?.takeIf { it.isNotEmpty() }?.let { cues ->
            _state.value = State(cues, cues.map { it.lines }, "pronta", done = true)
            runCatching { cacheFile.parentFile?.mkdirs(); cacheFile.writeText(SubtitleTranslator.toVtt(cues)) }
            return
        }
        val cues = SubtitleTranslator.download(base)?.let(SubtitleTranslator::parseVtt).orEmpty()
        if (cues.isEmpty()) {
            _state.value = State(status = "sem legenda para traduzir", failed = true)
            return
        }
        val translated = MutableList<List<String>?>(cues.size) { null }
        _state.value = State(cues, translated.toList(), "traduzindo…")

        // Legendas longas vão direto para o celular (o Google bloqueia muitos pedidos)
        val totalChars = cues.sumOf { c -> c.lines.sumOf { it.length + 1 } }
        if (totalChars > 30_000) onlineAllowed = false

        var firstBatch = true
        while (coroutineContextActive()) {
            val next = nextBatch(cues, translated, if (firstBatch) 8 else 30) ?: break
            val ok = translateBatch(cues, translated, next)
            if (!ok) {
                _state.value = _state.value.copy(status = "não foi possível traduzir", failed = true)
                return
            }
            firstBatch = false
            _state.value = State(cues, translated.toList(), "traduzindo… ${(translated.count { it != null } * 100 / cues.size)}%")
            if (onlineAllowed) delay(1_200) // pausa entre pedidos ao Google
        }
        _state.value = State(cues, translated.toList(), "pronta", done = true)
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(SubtitleTranslator.toVtt(cues.mapIndexed { i, c -> c.copy(lines = translated[i] ?: c.lines) }))
        }
        runCatching { device?.close() }
    }

    private suspend fun coroutineContextActive() = kotlin.coroutines.coroutineContext.isActive

    /** Próximos trechos a traduzir: a partir da posição atual; depois, os que ficaram para trás. */
    private fun nextBatch(cues: List<SubtitleCue>, translated: List<List<String>?>, size: Int): List<Int>? {
        val pos = positionMs()
        val startIdx = cues.indexOfFirst { it.endMs >= pos }.takeIf { it >= 0 } ?: 0
        val ahead = (startIdx until cues.size).filter { translated[it] == null }.take(size)
        if (ahead.isNotEmpty()) return ahead
        return (0 until startIdx).filter { translated[it] == null }.take(size).ifEmpty { null }
    }

    private fun translateBatch(cues: List<SubtitleCue>, translated: MutableList<List<String>?>, idx: List<Int>): Boolean {
        val pending = idx.flatMap { cues[it].lines }.filter { it !in translatedLines }.distinct()
        if (pending.isNotEmpty()) {
            var result: List<String>? = null
            if (onlineAllowed) {
                result = SubtitleTranslator.translateOnline(pending, from, "pt")
                if (result == null) onlineAllowed = false // Google recusou: segue no celular
            }
            if (result == null) {
                if (device == null) {
                    _state.value = _state.value.copy(status = "baixando tradutor…")
                    device = SubtitleTranslator.openOnDevice(from, "pt")
                }
                result = device?.let { SubtitleTranslator.translateOnDevice(it, pending) }
            }
            if (result == null) {
                Log.w("ProgressiveTranslation", "falhou em ${pending.size} linhas")
                return false
            }
            pending.zip(result).forEach { (a, b) -> translatedLines[a] = b }
        }
        idx.forEach { i -> translated[i] = cues[i].lines.map { translatedLines[it] ?: it } }
        return true
    }
}
