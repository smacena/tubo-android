package com.tubo.android.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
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

/** Confere no GitHub se há versão nova do app e instala pelo próprio celular. */
object Updater {
    private const val REPO = "smacena/tubo-android"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    data class Release(val versionCode: Int, val name: String, val notes: String, val apkUrl: String, val apiAssetUrl: String)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val progress: Float) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Confere uma vez por dia, em silêncio (só mostra algo se houver versão nova). */
    suspend fun checkDaily() {
        if (System.currentTimeMillis() - Settings.lastUpdateCheck < DAY_MS) return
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

    private fun request(url: String, accept: String): Request {
        val b = Request.Builder().url(url).header("Accept", accept).header("User-Agent", "Tubo")
        val token = Settings.githubToken.value
        if (token.isNotEmpty()) b.header("Authorization", "Bearer $token")
        return b.build()
    }

    private suspend fun fetchLatest(): Release? = withContext(Dispatchers.IO) {
        Http.client.newCall(request("https://api.github.com/repos/$REPO/releases/latest", "application/vnd.github+json"))
            .execute().use { response ->
                if (response.code == 404) {
                    throw IllegalStateException(
                        if (Settings.githubToken.value.isEmpty()) "repositório privado: torne-o público ou informe uma chave de acesso"
                        else "nenhuma versão encontrada (confira a chave de acesso)",
                    )
                }
                if (!response.isSuccessful) throw IllegalStateException("GitHub respondeu ${response.code}")
                val json = JSONObject(response.body.string())
                val tag = json.optString("tag_name")
                val code = tag.substringAfterLast('.').toIntOrNull() ?: return@use null
                val assets = json.optJSONArray("assets") ?: return@use null
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") } ?: return@use null
                Release(code, json.optString("name", tag), json.optString("body"), apk.optString("browser_download_url"), apk.optString("url"))
            }
    }

    /** Baixa o APK e abre o instalador do Android. */
    suspend fun downloadAndInstall(context: Context, release: Release) {
        _state.value = State.Downloading(0f)
        val file = File(context.cacheDir, "updates/tubo-${release.versionCode}.apk")
        val result = runCatching {
            withContext(Dispatchers.IO) {
                file.parentFile?.mkdirs()
                // Com chave (repositório privado) baixa pela API; sem chave, pelo link público
                val req = if (Settings.githubToken.value.isNotEmpty()) request(release.apiAssetUrl, "application/octet-stream")
                else request(release.apkUrl, "application/octet-stream")
                Http.client.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("download falhou (${response.code})")
                    val body = response.body
                    val total = body.contentLength()
                    file.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                if (total > 0) _state.value = State.Downloading(done.toFloat() / total)
                            }
                        }
                    }
                }
            }
        }
        result.onFailure { _state.value = State.Error(it.localizedMessage ?: "erro no download"); return }

        _state.value = State.Idle
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
