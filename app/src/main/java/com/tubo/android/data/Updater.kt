package com.tubo.android.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tubo.android.BuildConfig
import com.tubo.android.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Atualização automática: confere no GitHub se há versão nova, baixa e instala.
 * Procura primeiro no repositório PÚBLICO só de APKs (sem chave nenhuma); se não achar,
 * no privado (com a chave de leitura, se configurada).
 * A partir do Android 12, depois que o próprio Tubo instalou uma versão, as seguintes
 * entram sem perguntar nada.
 */
object Updater {
    private const val PUBLIC_REPO = "smacena/tubo-versoes"
    private const val PRIVATE_REPO = "smacena/tubo-android"
    private const val CHANNEL = "updates"
    private const val NOTIFY_ID = 7001

    data class Release(val versionCode: Int, val name: String, val notes: String, val downloadUrl: String, val needsToken: Boolean)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val progress: Float) : State
        data object Installing : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Agenda a conferência automática (a cada 12 h, com internet). */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("auto-update", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Ao abrir o app: confere uma vez por dia, em silêncio. */
    suspend fun checkDaily() {
        if (System.currentTimeMillis() - Settings.lastUpdateCheck < 24L * 60 * 60 * 1000) return
        check(silent = true)
    }

    suspend fun check(silent: Boolean = false) {
        if (!silent) _state.value = State.Checking
        val result = runCatching { fetchLatest() }
        Settings.lastUpdateCheck = System.currentTimeMillis()
        result.onSuccess { release ->
            _state.value = when {
                release != null && release.versionCode > BuildConfig.VERSION_CODE -> State.Available(release)
                silent -> State.Idle
                else -> State.UpToDate
            }
        }.onFailure {
            if (!silent) _state.value = State.Error(it.localizedMessage ?: "erro ao conferir")
        }
    }

    fun dismiss() { _state.value = State.Idle }

    private fun request(url: String, accept: String, withToken: Boolean): Request {
        val b = Request.Builder().url(url).header("Accept", accept).header("User-Agent", "Tubo")
        val token = Settings.githubToken.value
        if (withToken && token.isNotEmpty()) b.header("Authorization", "Bearer $token")
        return b.build()
    }

    private suspend fun fetchLatest(): Release? = withContext(Dispatchers.IO) {
        fromRepo(PUBLIC_REPO, withToken = false)
            ?: if (Settings.githubToken.value.isNotEmpty()) fromRepo(PRIVATE_REPO, withToken = true) else null
    }

    private fun fromRepo(repo: String, withToken: Boolean): Release? {
        Http.client.newCall(request("https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json", withToken))
            .execute().use { response ->
                if (response.code == 404) return null
                if (!response.isSuccessful) throw IllegalStateException("GitHub respondeu ${response.code}")
                val json = JSONObject(response.body.string())
                val code = json.optString("tag_name").substringAfterLast('.').toIntOrNull() ?: return null
                val assets = json.optJSONArray("assets") ?: return null
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
                return Release(
                    versionCode = code,
                    name = json.optString("name", json.optString("tag_name")),
                    notes = json.optString("body"),
                    // Público: link direto; privado: pela API, com a chave
                    downloadUrl = if (withToken) apk.optString("url") else apk.optString("browser_download_url"),
                    needsToken = withToken,
                )
            }
    }

    /** Baixa e instala (botão "instalar" ou atualização automática). */
    suspend fun downloadAndInstall(context: Context, release: Release, onlyIfIdle: Boolean = false): Boolean {
        _state.value = State.Downloading(0f)
        val file = runCatching { download(context, release) }.getOrElse {
            _state.value = State.Error(it.localizedMessage ?: "erro no download")
            return false
        }
        // Começou a tocar algo enquanto baixava: deixa para depois
        if (onlyIfIdle && com.tubo.android.net.PlaybackActivity.busy) {
            _state.value = State.Available(release)
            return false
        }
        _state.value = State.Installing
        runCatching { install(context, file, release) }
            .onFailure { _state.value = State.Error(it.localizedMessage ?: "erro ao instalar") }
        return true
    }

    private suspend fun download(context: Context, release: Release): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "updates/tubo-${release.versionCode}.apk")
        file.parentFile?.mkdirs()
        if (file.length() > 0) return@withContext file
        val tmp = File(file.path + ".part")
        Http.client.newCall(request(release.downloadUrl, "application/octet-stream", release.needsToken)).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("download falhou (${response.code})")
            val body = response.body
            val total = body.contentLength()
            tmp.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0 && _state.value is State.Downloading) _state.value = State.Downloading(done.toFloat() / total)
                    }
                }
            }
        }
        tmp.renameTo(file)
        file
    }

    /** Instala pelo instalador de pacotes; no Android 12+, sem perguntar (quando o Android permite). */
    private suspend fun install(context: Context, apk: File, release: Release) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // Instala onde o app já está (memória interna ou cartão SD). O padrão "só memória
            // interna" falha em aparelhos que puseram o app no cartão, como o Fire HD.
            setInstallLocation(android.content.pm.PackageInfo.INSTALL_LOCATION_AUTO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("tubo.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java).putExtra("version", release.name)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    /** O Android pediu confirmação: abre na hora (app aberto) ou avisa por notificação. */
    internal fun askUser(context: Context, confirm: Intent, version: String) {
        _state.value = State.Idle
        if (AppVisibility.foreground) {
            runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Atualizações", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val pi = PendingIntent.getActivity(
            context, 3, confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("nova versão do Tubo: $version")
            .setContentText("toque para instalar")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFY_ID, n) }
    }

    internal fun failed(message: String) {
        _state.value = State.Error(message)
    }
}

/** Resultado da instalação. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val version = intent.getStringExtra("version").orEmpty()
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) Updater.askUser(context, confirm, version)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // o app é reiniciado na versão nova
            else -> Updater.failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "a instalação não foi concluída")
        }
    }
}

/** Conferência automática em segundo plano: baixa e instala sozinho. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Updater.check(silent = true)
        val available = Updater.state.value as? Updater.State.Available ?: return Result.success()
        // Instalar fecha o app: não interrompe quem está vendo, ouvindo ou transmitindo.
        // Tenta de novo mais tarde (o Android espera um pouco mais a cada vez)
        if (com.tubo.android.net.PlaybackActivity.busy) return Result.retry()
        if (!Updater.downloadAndInstall(applicationContext, available.release, onlyIfIdle = true)) return Result.retry()
        return Result.success()
    }
}

/** Se o app está na tela (para abrir a confirmação de instalação direto). */
object AppVisibility {
    @Volatile var foreground = false
}
