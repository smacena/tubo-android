package com.tubo.android.data

import com.tubo.android.BuildConfig
import com.tubo.android.net.Http
import com.tubo.android.platform.Context
import com.tubo.android.platform.Log
import com.tubo.android.platform.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import java.io.File

/**
 * Atualização automática: confere no GitHub se há versão nova do Tubo para Linux (pacote .deb),
 * baixa e instala. Procura primeiro no repositório PÚBLICO só de pacotes (sem chave nenhuma);
 * se não achar, no privado (com a chave de leitura, se configurada).
 * Instalar um pacote no Ubuntu pede a senha do usuário (janela do sistema).
 */
object Updater {
    private const val TAG = "Updater"
    private const val PUBLIC_REPO = "smacena/tubo-versoes"
    private const val PRIVATE_REPO = "smacena/tubo-android"
    /** As versões do Linux têm etiqueta "linux-v0.1.N" (as do Android são "v0.1.N"). */
    private const val TAG_PREFIX = "linux-v"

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Confere ao abrir (uma vez por dia) e depois a cada 12 horas, enquanto o app estiver aberto. */
    fun schedule(context: Context) {
        scope.launch {
            delay(20_000) // deixa o app abrir primeiro
            checkDaily()
            notifyIfAvailable()
            while (true) {
                delay(12L * 60 * 60 * 1000)
                check(silent = true)
                notifyIfAvailable()
            }
        }
    }

    private fun notifyIfAvailable() {
        val available = state.value as? State.Available ?: return
        Notifier.show("nova versão do Tubo: ${available.release.name}", "abra o Tubo para instalar")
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
        Http.client.newCall(request("https://api.github.com/repos/$repo/releases?per_page=30", "application/vnd.github+json", withToken))
            .execute().use { response ->
                if (response.code == 404) return null
                if (!response.isSuccessful) throw IllegalStateException("GitHub respondeu ${response.code}")
                val list = JSONArray(response.body.string())
                var best: Release? = null
                for (i in 0 until list.length()) {
                    val json = list.getJSONObject(i)
                    val tag = json.optString("tag_name")
                    if (!tag.startsWith(TAG_PREFIX) || json.optBoolean("draft")) continue
                    val code = tag.substringAfterLast('.').toIntOrNull() ?: continue
                    val assets = json.optJSONArray("assets") ?: continue
                    val deb = (0 until assets.length()).map { assets.getJSONObject(it) }
                        .firstOrNull { it.optString("name").endsWith(".deb") } ?: continue
                    if (best == null || code > best.versionCode) {
                        best = Release(
                            versionCode = code,
                            name = json.optString("name", tag),
                            notes = json.optString("body"),
                            // Público: link direto; privado: pela API, com a chave
                            downloadUrl = if (withToken) deb.optString("url") else deb.optString("browser_download_url"),
                            needsToken = withToken,
                        )
                    }
                }
                return best
            }
    }

    /** Baixa e instala (botão "instalar"). */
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
        runCatching { install(file) }
            .onFailure { _state.value = State.Error(it.localizedMessage ?: "erro ao instalar") }
        return true
    }

    private suspend fun download(context: Context, release: Release): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "updates/tubo-${release.versionCode}.deb")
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

    /**
     * Instala o pacote com o apt (o sistema pede a senha numa janela). Se o pacote instalou,
     * abre a versão nova e fecha esta. Sem o pkexec, abre o instalador gráfico do Ubuntu.
     */
    private suspend fun install(deb: File) = withContext(Dispatchers.IO) {
        val hasPkexec = runCatching { ProcessBuilder("which", "pkexec").start().waitFor() == 0 }.getOrDefault(false)
        if (!hasPkexec) {
            ProcessBuilder("xdg-open", deb.absolutePath).start()
            _state.value = State.Idle
            return@withContext
        }
        val process = ProcessBuilder("pkexec", "apt-get", "install", "-y", "--reinstall", deb.absolutePath)
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        Log.i(TAG, "apt saiu com $code")
        when (code) {
            0 -> {
                deb.delete()
                // Abre a versão nova e fecha esta
                runCatching { ProcessBuilder("/opt/tubo/bin/tubo").inheritIO().start() }
                    .onFailure { Log.w(TAG, "não abriu a versão nova", it) }
                kotlin.system.exitProcess(0)
            }
            126, 127 -> _state.value = State.Idle // a pessoa cancelou a janela de senha
            else -> _state.value = State.Error(output.lines().lastOrNull { it.isNotBlank() } ?: "a instalação não foi concluída")
        }
    }

    internal fun failed(message: String) {
        _state.value = State.Error(message)
    }
}
