package com.tubo.android.data

import com.tubo.android.platform.Context
import com.tubo.android.platform.Log
import com.tubo.android.platform.Notifier
import com.tubo.android.platform.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Avisos de estreia: a pessoa clica no sino de uma estreia e, quando o vídeo for ao ar,
 * recebe uma notificação. Antes de avisar, o app confere se o vídeo já está disponível.
 * Os avisos ficam salvos e são retomados quando o Tubo abre (ele pode ficar na bandeja).
 */
object PremiereReminders {
    private const val TAG = "PremiereReminders"
    /** Quantas vezes tentar de novo (a cada 15 min) se a estreia atrasar: ~3 horas. */
    const val MAX_DELAY_CHECKS = 12

    data class Reminder(val url: String, val title: String, val channel: String?, val thumbnail: String?, val at: Long)

    private var prefs: SharedPreferences? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val _reminders = MutableStateFlow<Map<String, Reminder>>(emptyMap())
    val reminders: StateFlow<Map<String, Reminder>> = _reminders.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("estreias", Context.MODE_PRIVATE)
        _reminders.value = runCatching { load() }.getOrDefault(emptyMap())
        // Retoma os avisos que ficaram pendentes
        _reminders.value.values.forEach { schedule(it, attempt = 0, delayMs = it.at - System.currentTimeMillis()) }
    }

    private fun load(): Map<String, Reminder> = prefs?.all.orEmpty().mapNotNull { (url, v) ->
        runCatching {
            val o = JSONObject(v as String)
            url to Reminder(url, o.optString("title"), o.optString("channel").ifEmpty { null }, o.optString("thumb").ifEmpty { null }, o.optLong("at"))
        }.getOrNull()
    }.toMap()

    private fun save(r: Reminder) {
        prefs?.edit()?.putString(
            r.url,
            JSONObject().put("title", r.title).put("channel", r.channel ?: "").put("thumb", r.thumbnail ?: "").put("at", r.at).toString(),
        )?.apply()
        _reminders.value = _reminders.value + (r.url to r)
    }

    fun remove(context: Context, url: String) {
        jobs.remove(url)?.cancel()
        prefs?.edit()?.remove(url)?.apply()
        _reminders.value = _reminders.value - url
    }

    fun isSet(url: String) = url in _reminders.value

    /** Pede aviso para uma estreia. Devolve false se não deu para agendar. */
    fun add(context: Context, video: VideoItem, premiereAt: Long): Boolean {
        val r = Reminder(video.url, video.title, video.channelName, video.thumbnail, premiereAt)
        return runCatching {
            schedule(r, attempt = 0, delayMs = premiereAt - System.currentTimeMillis())
            save(r)
            true
        }.getOrElse { Log.w(TAG, "não deu para agendar", it); false }
    }

    /** O canal mudou o horário da estreia: reagenda o aviso (se houver). */
    fun onPremiereTimeKnown(url: String, at: Long) {
        val r = _reminders.value[url] ?: return
        if (r.at == at) return
        val updated = r.copy(at = at)
        runCatching { schedule(updated, attempt = 0, delayMs = at - System.currentTimeMillis()) }
        save(updated)
    }

    /** As notificações do sistema estão disponíveis? */
    fun canNotify(context: Context): Boolean = Notifier.available()

    private fun schedule(r: Reminder, attempt: Int, delayMs: Long) {
        jobs.remove(r.url)?.cancel()
        jobs[r.url] = scope.launch {
            // Um minuto de folga: o YouTube às vezes libera o vídeo com atraso
            delay(delayMs.coerceAtLeast(0) + 60_000)
            check(r.url, attempt)
        }
    }

    private fun done(url: String) {
        jobs.remove(url)
        prefs?.edit()?.remove(url)?.apply()
        _reminders.value = _reminders.value - url
    }

    private fun notify(title: String, text: String) {
        Notifier.show(title, text)
    }

    /**
     * Roda na hora da estreia: confere se o vídeo já está no ar e avisa.
     * - Ainda não estreou (atrasou): tenta de novo em 15 min, até [MAX_DELAY_CHECKS] vezes.
     * - Sem internet / erro passageiro: tenta de novo em alguns minutos.
     * - Removido, privado ou indisponível: avisa que a estreia não aconteceu.
     */
    private suspend fun check(url: String, attempt: Int) {
        // A pessoa desligou o sino nesse meio-tempo
        val r = _reminders.value[url] ?: return
        var networkTries = 0
        while (true) {
            val outcome = runCatching { YouTubeRepository.video(url) }
            outcome.onSuccess { d ->
                if (d.isLive || d.durationSeconds > 0 || d.viewCount > 0) {
                    notify("estreou agora: ${r.title}", r.channel ?: "abra o Tubo para assistir")
                    done(url)
                    return
                }
            }
            val error = outcome.exceptionOrNull()
            val name = error?.let { it::class.java.simpleName }.orEmpty()
            val message = error?.message.orEmpty().lowercase()

            // Falha de rede: tenta de novo em alguns minutos (até 5 vezes)
            if (error is java.io.IOException && name != "ReCaptchaException" && networkTries < 5) {
                networkTries++
                delay(60_000L * (1L shl networkTries))
                if (_reminders.value[url] == null) return
                continue
            }
            // Removido / privado / bloqueado: não vai estrear
            if (name.contains("Private") || name.contains("Geographic") || name.contains("Paid") ||
                message.contains("removed") || message.contains("deleted") || message.contains("terminated")
            ) {
                notify("estreia indisponível", "${r.title} não está disponível.")
                done(url)
                return
            }
            // Ainda não estreou (atrasou) ou resposta inesperada: tenta de novo daqui a pouco
            if (attempt + 1 >= MAX_DELAY_CHECKS) {
                notify("a estreia atrasou", "${r.title} ainda não está no ar. Confira mais tarde na aba estreias.")
                done(url)
            } else {
                schedule(r, attempt + 1, 15 * 60_000L - 60_000L)
            }
            return
        }
    }
}
