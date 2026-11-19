package com.tubo.android.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Avisos de estreia: a pessoa toca no sino de uma estreia e, quando o vídeo for ao ar,
 * recebe uma notificação. Antes de avisar, o app confere se o vídeo já está disponível.
 */
object PremiereReminders {
    private const val TAG = "PremiereReminders"
    private const val CHANNEL = "estreias"
    /** Quantas vezes tentar de novo (a cada 15 min) se a estreia atrasar: ~3 horas. */
    const val MAX_DELAY_CHECKS = 12

    data class Reminder(val url: String, val title: String, val channel: String?, val thumbnail: String?, val at: Long)

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null
    private val _reminders = MutableStateFlow<Map<String, Reminder>>(emptyMap())
    val reminders: StateFlow<Map<String, Reminder>> = _reminders.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = context.getSharedPreferences("estreias", Context.MODE_PRIVATE)
        _reminders.value = runCatching { load() }.getOrDefault(emptyMap())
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
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(workName(url)) }
        prefs?.edit()?.remove(url)?.apply()
        _reminders.value = _reminders.value - url
    }

    fun isSet(url: String) = url in _reminders.value

    /** Pede aviso para uma estreia. Devolve false se não deu para agendar. */
    fun add(context: Context, video: VideoItem, premiereAt: Long): Boolean {
        val r = Reminder(video.url, video.title, video.channelName, video.thumbnail, premiereAt)
        return runCatching {
            schedule(context, r, attempt = 0, delayMs = premiereAt - System.currentTimeMillis())
            save(r)
            true
        }.getOrElse { Log.w(TAG, "não deu para agendar", it); false }
    }

    /** O canal mudou o horário da estreia: reagenda o aviso (se houver). */
    fun onPremiereTimeKnown(url: String, at: Long) {
        val r = _reminders.value[url] ?: return
        if (r.at == at) return
        val ctx = appContext ?: return
        val updated = r.copy(at = at)
        runCatching { schedule(ctx, updated, attempt = 0, delayMs = at - System.currentTimeMillis()) }
        save(updated)
    }

    /** As notificações estão liberadas? (No Android 13+ precisa de permissão.) */
    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    internal fun schedule(context: Context, r: Reminder, attempt: Int, delayMs: Long) {
        val request = OneTimeWorkRequestBuilder<PremiereWorker>()
            // Um minuto de folga: o YouTube às vezes libera o vídeo com atraso
            .setInitialDelay(delayMs.coerceAtLeast(0) + 60_000, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setInputData(workDataOf("url" to r.url, "attempt" to attempt))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(r.url), ExistingWorkPolicy.REPLACE, request)
    }

    internal fun reminder(url: String) = _reminders.value[url]

    internal fun done(url: String) {
        prefs?.edit()?.remove(url)?.apply()
        _reminders.value = _reminders.value - url
    }

    internal fun notify(context: Context, r: Reminder, title: String, text: String, openVideo: Boolean) {
        if (!canNotify(context)) {
            Log.i(TAG, "notificações desligadas; aviso não mostrado: $title")
            return
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Estreias", NotificationManager.IMPORTANCE_DEFAULT))
        }
        // Abre o vídeo no próprio Tubo (pacote explícito para não cair no YouTube)
        val intent = if (openVideo) {
            Intent(Intent.ACTION_VIEW, Uri.parse(r.url)).setPackage(context.packageName)
        } else {
            Intent(context, com.tubo.android.MainActivity::class.java)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(context, r.url.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(r.url.hashCode(), n) }.onFailure { Log.w(TAG, "notificação falhou", it) }
    }

    private fun workName(url: String) = "estreia:$url"
}

/**
 * Roda na hora da estreia: confere se o vídeo já está no ar e avisa.
 * - Ainda não estreou (atrasou): tenta de novo em 15 min, até [PremiereReminders.MAX_DELAY_CHECKS] vezes.
 * - Sem internet / erro passageiro: o WorkManager tenta de novo mais tarde.
 * - Removido, privado ou indisponível: avisa que a estreia não aconteceu.
 */
class PremiereWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val url = inputData.getString("url") ?: return Result.failure()
        val attempt = inputData.getInt("attempt", 0)
        // A pessoa desligou o sino nesse meio-tempo
        val r = PremiereReminders.reminder(url) ?: return Result.success()

        val outcome = runCatching { YouTubeRepository.video(url) }
        outcome.onSuccess { d ->
            if (d.isLive || d.durationSeconds > 0 || d.viewCount > 0) {
                PremiereReminders.notify(applicationContext, r, "estreou agora: ${r.title}", r.channel ?: "toque para assistir", openVideo = true)
                PremiereReminders.done(url)
                return Result.success()
            }
        }
        val error = outcome.exceptionOrNull()
        val name = error?.let { it::class.java.simpleName }.orEmpty()
        val message = error?.message.orEmpty().lowercase()

        // Falha de rede: deixa o WorkManager tentar de novo (até 5 vezes)
        if (error is java.io.IOException && name != "ReCaptchaException") {
            return if (runAttemptCount < 5) Result.retry() else retryLater(r, attempt)
        }
        // Removido / privado / bloqueado: não vai estrear
        if (name.contains("Private") || name.contains("Geographic") || name.contains("Paid") ||
            message.contains("removed") || message.contains("deleted") || message.contains("terminated")
        ) {
            PremiereReminders.notify(applicationContext, r, "estreia indisponível", "${r.title} não está disponível.", openVideo = false)
            PremiereReminders.done(url)
            return Result.success()
        }
        // Ainda não estreou (atrasou) ou resposta inesperada: tenta de novo daqui a pouco
        return retryLater(r, attempt)
    }

    private fun retryLater(r: PremiereReminders.Reminder, attempt: Int): Result {
        if (attempt + 1 >= PremiereReminders.MAX_DELAY_CHECKS) {
            PremiereReminders.notify(applicationContext, r, "a estreia atrasou", "${r.title} ainda não está no ar. Confira mais tarde na aba estreias.", openVideo = false)
            PremiereReminders.done(r.url)
            return Result.success()
        }
        runCatching { PremiereReminders.schedule(applicationContext, r, attempt + 1, 15 * 60_000L - 60_000L) }
        return Result.success()
    }
}
