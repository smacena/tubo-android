package com.tubo.android.cast

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import com.tubo.android.data.VideoDetails
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Transmissão para a TV: Chromecast (Google Cast) e Smart TVs (DLNA), num controle só. */
object CastController {
    private const val TAG = "CastController"

    sealed interface Target {
        val name: String
        val kind: String

        data class Cast(val route: MediaRouter.RouteInfo) : Target {
            override val name: String get() = route.name
            override val kind = "Chromecast"
        }

        data class Dlna(val device: DlnaClient.Device) : Target {
            override val name: String get() = device.name
            override val kind = "Smart TV"
        }
    }

    data class RemoteState(
        val deviceName: String,
        val title: String,
        val videoUrl: String,
        val playing: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val quality: String = "",
        val status: String = "conectando…",
        val error: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _devices = MutableStateFlow<List<Target>>(emptyList())
    val devices: StateFlow<List<Target>> = _devices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _state = MutableStateFlow<RemoteState?>(null)
    val state: StateFlow<RemoteState?> = _state.asStateFlow()

    private var castContext: CastContext? = null
    private var router: MediaRouter? = null
    private val selector by lazy {
        MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
    }
    private var castRoutes: List<Target.Cast> = emptyList()
    private var dlnaDevices: List<Target.Dlna> = emptyList()
    private var scanJob: Job? = null
    private var pollJob: Job? = null
    private var active: Target? = null
    private var sessionReady: CompletableDeferred<CastSession?>? = null

    /** Chamar no início do app (thread principal). Sem Google Play Services, só DLNA. */
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        runCatching {
            castContext = CastContext.getSharedInstance(context.applicationContext)
            castContext?.sessionManager?.addSessionManagerListener(sessionListener, CastSession::class.java)
        }.onFailure { Log.w(TAG, "Google Cast indisponível", it) }
        runCatching { router = MediaRouter.getInstance(context.applicationContext) }
    }

    // ---------- Procura de aparelhos ----------

    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
    }

    private fun refreshRoutes() {
        val r = router ?: return
        castRoutes = r.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) }.map { Target.Cast(it) }
        _devices.value = castRoutes + dlnaDevices
    }

    fun startDiscovery(context: Context) {
        if (castContext != null) router?.addCallback(selector, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        refreshRoutes()
        scanJob?.cancel()
        scanJob = scope.launch {
            _scanning.value = true
            while (isActive) {
                dlnaDevices = DlnaClient.discover(context).map { Target.Dlna(it) }
                refreshRoutes()
                _scanning.value = false
                delay(8_000)
            }
        }
    }

    fun stopDiscovery() {
        scanJob?.cancel()
        _scanning.value = false
        runCatching { router?.removeCallback(routerCallback) }
    }

    // ---------- Transmitir ----------

    fun start(context: Context, target: Target, details: VideoDetails, positionMs: Long) {
        stopDiscovery()
        val app = context.applicationContext
        active = target
        _state.value = RemoteState(target.name, details.title, details.url)
        CastLog.clear()
        LocalStreamServer.tvReached = false
        CastLog.add("Tubo ${com.tubo.android.BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        CastLog.add("transmitir para ${target.name} (${target.kind}) · vídeo: ${details.title}")
        CastLog.add("endereço do celular na rede: ${LocalStreamServer.localIp(app)}")
        CastService.start(app, "transmitindo para ${target.name}")
        scope.launch {
            val ok = runCatching {
                when (target) {
                    is Target.Cast -> startCast(app, target, details, positionMs)
                    is Target.Dlna -> startDlna(app, target, details, positionMs)
                }
            }.getOrElse {
                Log.w(TAG, "transmissão falhou", it)
                CastLog.add("erro: ${it.javaClass.simpleName}: ${it.message}")
                false
            }
            if (!ok && _state.value?.error == null) {
                val msg = if (!LocalStreamServer.tvReached && target is Target.Cast && castConnected)
                    "a TV não conseguiu acessar o celular. Confira se os dois estão no mesmo Wi-Fi"
                else "não foi possível transmitir para ${target.name}"
                CastLog.add("falhou: $msg")
                _state.value = _state.value?.copy(error = msg)
            }
        }
    }

    /** Já conectou ao Chromecast nesta tentativa (para a mensagem de erro certa). */
    private var castConnected = false

    /**
     * Qualidades a tentar, da melhor para a mais simples. Se a TV recusar uma (ao carregar
     * ou já tocando), passa para a próxima, do mesmo ponto.
     */
    private var ladder: List<suspend () -> StreamPreparer.Prepared?> = emptyList()
    private var ladderIndex = 0
    private val tried = HashSet<String>()
    private var currentStep = 0
    private var currentKey: String? = null

    private fun buildLadder(context: Context, details: VideoDetails): List<suspend () -> StreamPreparer.Prepared?> {
        val wanted = com.tubo.android.data.Settings.castQuality.value
        val steps = ArrayList<suspend () -> StreamPreparer.Prepared?>()
        steps += suspend { StreamPreparer.dash(context, details, wanted, 60) }
        if (wanted > 1080) steps += suspend { StreamPreparer.dash(context, details, 1080, 60) }
        steps += suspend { StreamPreparer.dash(context, details, 1080, 30) }
        steps += suspend { StreamPreparer.dash(context, details, 720, 30) }
        steps += suspend { StreamPreparer.progressive(context, details) }
        return steps
    }

    /** Próxima qualidade da lista que ainda não foi tentada (pula as repetidas e as que não existem). */
    private suspend fun nextPrepared(): StreamPreparer.Prepared? {
        while (ladderIndex < ladder.size) {
            val p = runCatching { ladder[ladderIndex++]() }.getOrNull() ?: continue
            if (tried.add(p.key)) {
                currentStep = ladderIndex - 1
                currentKey = p.key
                return p
            }
        }
        return null
    }

    private suspend fun startCast(context: Context, target: Target.Cast, details: VideoDetails, positionMs: Long): Boolean {
        castConnected = false
        ladder = buildLadder(context, details)
        ladderIndex = 0
        tried.clear()
        CastLog.add("qualidade escolhida nos ajustes: até ${com.tubo.android.data.Settings.castQuality.value}p")
        var prepared = nextPrepared()
        if (prepared == null) {
            CastLog.add("o vídeo não tem nenhum formato que o Chromecast aceite")
            _state.value = _state.value?.copy(error = "este vídeo não tem formato compatível com a TV")
            return false
        }
        _state.value = _state.value?.copy(quality = prepared.description, status = "conectando…")

        val session = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected }
            ?: run {
                CastLog.add("conectando ao Chromecast…")
                sessionReady = CompletableDeferred()
                router?.selectRoute(target.route)
                withTimeoutOrNull(25_000) { sessionReady?.await() }
            }
        if (session == null) {
            CastLog.add("o Chromecast não respondeu em 25 segundos")
            _state.value = _state.value?.copy(error = "não conectou ao Chromecast. Tente de novo")
            return false
        }
        castConnected = true
        CastLog.add("conectado: ${session.castDevice?.modelName ?: "?"} (${session.castDevice?.friendlyName ?: target.name})")
        val client = session.remoteMediaClient ?: return false

        while (prepared != null) {
            _state.value = _state.value?.copy(quality = prepared.description, status = "carregando ${prepared.description}…", error = null)
            CastLog.add("tentando ${prepared.description}")
            if (castLoad(client, prepared, details, positionMs)) {
                CastLog.add("a TV aceitou ${prepared.description}")
                castDetails = details
                client.registerCallback(castCallback)
                startPolling()
                refreshVolume()
                return true
            }
            CastLog.add("a TV recusou ${prepared.description}")
            prepared = nextPrepared()
        }
        _state.value = _state.value?.copy(
            error = if (LocalStreamServer.tvReached) "a TV recusou todas as qualidades deste vídeo"
            else "a TV não conseguiu acessar o celular. Confira se os dois estão no mesmo Wi-Fi",
        )
        return false
    }

    private suspend fun castLoad(client: RemoteMediaClient, p: StreamPreparer.Prepared, details: VideoDetails, positionMs: Long): Boolean {
        val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, details.title)
            putString(MediaMetadata.KEY_SUBTITLE, details.channelName)
            details.thumbnail?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(p.url)
            .setContentUrl(p.url)
            .setContentType(p.contentType)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setMetadata(meta)
            .build()
        val request = MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).setCurrentTime(positionMs).build()
        val done = CompletableDeferred<Boolean>()
        client.load(request).setResultCallback { result ->
            if (!result.status.isSuccess) CastLog.add("resposta da TV ao carregar: código ${result.status.statusCode} ${result.status.statusMessage ?: ""}".trim())
            done.complete(result.status.isSuccess)
        }
        return withTimeoutOrNull(30_000) { done.await() } ?: false
    }

    private var downgrading = false
    private var castDetails: VideoDetails? = null

    /** A TV não conseguiu tocar a qualidade atual: tenta a próxima da lista, do mesmo ponto. */
    private fun downgrade() {
        val details = castDetails ?: return
        val client = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        downgrading = true
        val pos = _state.value?.positionMs ?: 0
        scope.launch {
            var ok = false
            while (!ok) {
                val p = nextPrepared() ?: break
                _state.value = _state.value?.copy(status = "a TV não conseguiu tocar, tentando ${p.description}…", error = null)
                CastLog.add("tentando ${p.description}")
                ok = castLoad(client, p, details, pos)
                if (ok) {
                    CastLog.add("a TV aceitou ${p.description}")
                    _state.value = _state.value?.copy(quality = p.description)
                } else CastLog.add("a TV recusou ${p.description}")
            }
            if (!ok) {
                CastLog.add("nenhuma qualidade funcionou")
                _state.value = _state.value?.copy(error = "a TV não conseguiu tocar este vídeo em nenhuma qualidade")
            }
            // Dá um tempo para a TV mandar o estado do vídeo novo antes de olhar erros de novo
            delay(3_000)
            downgrading = false
        }
    }

    private val castCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = updateFromCast()
        override fun onMediaError(error: com.google.android.gms.cast.MediaError) {
            CastLog.add("erro na TV: ${error.reason ?: error.type ?: "?"} (código ${error.detailedErrorCode ?: "?"})")
        }
    }

    private fun updateFromCast() {
        val client = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        val s = _state.value ?: return
        val idleError = client.playerState == MediaStatus.PLAYER_STATE_IDLE && client.idleReason == MediaStatus.IDLE_REASON_ERROR
        _state.value = s.copy(
            playing = client.isPlaying,
            positionMs = client.approximateStreamPosition,
            durationMs = client.streamDuration.takeIf { it > 0 } ?: s.durationMs,
            status = when {
                client.isBuffering -> "carregando…"
                client.isPlaying -> "tocando"
                client.isPaused -> "pausado"
                else -> s.status
            },
            error = s.error,
        )
        if (idleError && !downgrading && s.error == null) {
            CastLog.add("a TV parou com erro tocando ${s.quality}")
            downgrade()
        }
    }

    private suspend fun startDlna(context: Context, target: Target.Dlna, details: VideoDetails, positionMs: Long): Boolean {
        val prepared = StreamPreparer.progressive(context, details)
        if (prepared == null) {
            _state.value = _state.value?.copy(error = "Este vídeo não tem versão para Smart TV. Baixe o vídeo e tente de novo.")
            return false
        }
        _state.value = _state.value?.copy(quality = prepared.description)
        castDetails = details
        CastLog.add("enviando ${prepared.description} para a Smart TV")
        if (!DlnaClient.load(target.device, prepared.url, details.title, prepared.contentType)) {
            CastLog.add("a Smart TV recusou o vídeo")
            return false
        }
        CastLog.add("a Smart TV aceitou")
        if (positionMs > 5_000) {
            delay(2_500)
            DlnaClient.seek(target.device, positionMs)
        }
        startPolling()
        refreshVolume()
        return true
    }

    private var wifiWait: Job? = null

    /**
     * O Wi-Fi caiu no meio da transmissão (o celular é a ponte do vídeo): espera voltar
     * e manda a TV continuar do mesmo ponto, na mesma qualidade.
     */
    private fun waitForWifi() {
        if (wifiWait?.isActive == true) return
        val ctx = appContext ?: return
        val pos = _state.value?.positionMs ?: 0
        downgrading = true // a TV vai dar erro sem o celular: não é culpa da qualidade
        CastLog.add("o Wi-Fi do celular caiu; esperando voltar")
        _state.value = _state.value?.copy(status = "o Wi-Fi caiu · continua quando voltar", error = null)
        wifiWait = scope.launch {
            com.tubo.android.net.Connectivity.awaitNetwork(ctx, wifiOnly = true)
            delay(2_500)
            CastLog.add("o Wi-Fi voltou (endereço ${LocalStreamServer.localIp(ctx)}); continuando de ${pos / 1000}s")
            val details = castDetails
            when (val t = active) {
                is Target.Cast -> {
                    // O Chromecast reconecta sozinho; espera a sessão voltar
                    var client: RemoteMediaClient? = null
                    repeat(20) {
                        client = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected }?.remoteMediaClient
                        if (client != null) return@repeat
                        delay(1_000)
                    }
                    val c = client
                    if (c != null && details != null) {
                        ladderIndex = currentStep
                        currentKey?.let { tried.remove(it) }
                        val p = nextPrepared()
                        if (p != null && castLoad(c, p, details, pos)) {
                            CastLog.add("a TV continuou em ${p.description}")
                            _state.value = _state.value?.copy(quality = p.description, status = "carregando…")
                            c.unregisterCallback(castCallback)
                            c.registerCallback(castCallback)
                        } else CastLog.add("a TV não aceitou continuar")
                    } else CastLog.add("o Chromecast não voltou a conectar")
                }
                is Target.Dlna -> if (details != null) {
                    runCatching { startDlna(ctx, t, details, pos) }
                }
                null -> {}
            }
            delay(3_000)
            downgrading = false
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val ctx = appContext
                if (ctx != null && active != null && !com.tubo.android.net.Connectivity.hasWifi(ctx)) {
                    waitForWifi()
                    delay(1_000)
                    continue
                }
                if (wifiWait?.isActive == true) { delay(1_000); continue }
                when (val t = active) {
                    is Target.Cast -> updateFromCast()
                    is Target.Dlna -> DlnaClient.status(t.device)?.let { st ->
                        _state.value = _state.value?.copy(
                            playing = st.playing, positionMs = st.positionMs,
                            durationMs = st.durationMs.takeIf { it > 0 } ?: (_state.value?.durationMs ?: 0),
                            status = if (st.playing) "tocando" else if (st.stopped) "parado" else "pausado",
                        )
                    }
                    null -> return@launch
                }
                delay(1_000)
            }
        }
    }

    fun togglePlay() {
        val s = _state.value ?: return
        scope.launch {
            when (val t = active) {
                is Target.Cast -> castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.let { if (it.isPlaying) it.pause() else it.play() }
                is Target.Dlna -> if (s.playing) DlnaClient.pause(t.device) else DlnaClient.play(t.device)
                null -> {}
            }
        }
    }

    fun seekTo(positionMs: Long) {
        scope.launch {
            when (val t = active) {
                is Target.Cast -> castContext?.sessionManager?.currentCastSession?.remoteMediaClient
                    ?.seek(com.google.android.gms.cast.MediaSeekOptions.Builder().setPosition(positionMs).build())
                is Target.Dlna -> DlnaClient.seek(t.device, positionMs)
                null -> {}
            }
        }
    }

    // ---------- Volume da TV ----------

    private val _volume = MutableStateFlow(50)
    /** Volume da TV, de 0 a 100. */
    val volume: StateFlow<Int> = _volume.asStateFlow()

    /** Lê o volume atual da TV (para os botões começarem do valor certo). */
    fun refreshVolume() {
        scope.launch {
            when (val t = active) {
                is Target.Cast -> castContext?.sessionManager?.currentCastSession?.let { _volume.value = (it.volume * 100).toInt() }
                is Target.Dlna -> DlnaClient.getVolume(t.device)?.let { _volume.value = it }
                null -> {}
            }
        }
    }

    /** Botões de volume do celular: +1 sobe, -1 desce (5 em 5). */
    fun adjustVolume(direction: Int) {
        if (direction == 0) return
        setVolume(_volume.value + direction * 5)
    }

    fun setVolume(value: Int) {
        val v = value.coerceIn(0, 100)
        _volume.value = v
        scope.launch {
            when (val t = active) {
                is Target.Cast -> runCatching { castContext?.sessionManager?.currentCastSession?.volume = v / 100.0 }
                is Target.Dlna -> DlnaClient.setVolume(t.device, v)
                null -> {}
            }
        }
    }

    /** Avança (+) ou volta (−) alguns segundos na TV. */
    fun seekBy(deltaMs: Long) {
        val s = _state.value ?: return
        val max = s.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        val target = (s.positionMs + deltaMs).coerceIn(0, max)
        _state.value = s.copy(positionMs = target)
        seekTo(target)
    }

    // ---------- Fila na TV (próximo / anterior) ----------

    private fun entryOf(d: VideoDetails) = com.tubo.android.player.QueueNav.Entry(
        url = d.url, title = d.title, channelName = d.channelName, channelUrl = d.channelUrl,
        thumbnail = d.thumbnail, durationSeconds = d.durationSeconds,
    )

    private suspend fun detailsOf(url: String): VideoDetails =
        com.tubo.android.player.PlaybackRegistry.details(url)
            ?: com.tubo.android.data.YouTubeRepository.video(url).also(com.tubo.android.player.PlaybackRegistry::putDetails)

    /** Guarda até onde o vídeo foi visto na TV antes de trocar por outro. */
    private fun saveRemoteProgress(s: RemoteState) {
        if (s.durationMs > 0 && s.positionMs > 0) com.tubo.android.data.Library.saveProgressAsync(s.videoUrl, s.positionMs, s.durationMs)
    }

    /** Troca o vídeo da TV pelo de [url], na mesma TV, retomando de onde parou. */
    private suspend fun switchTo(context: Context, url: String) {
        val target = active ?: return
        val details = detailsOf(url)
        runCatching { castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.unregisterCallback(castCallback) }
        pollJob?.cancel()
        val start = com.tubo.android.data.Library.resumePosition(url)
        start(context, target, details, start)
    }

    /** Botão "próximo" da barra da TV: transmite o próximo da fila. */
    fun queueNext(context: Context) {
        val s = _state.value ?: return
        scope.launch {
            val next = runCatching { com.tubo.android.data.Queue.next(s.videoUrl) }.getOrNull() ?: return@launch
            val leaving = castDetails?.takeIf { it.url == s.videoUrl }
            val ok = runCatching { switchTo(context, next.url) }.isSuccess
            if (!ok) return@launch
            saveRemoteProgress(s)
            leaving?.let { com.tubo.android.player.QueueNav.push(entryOf(it)) }
            // O que saiu fica no "anterior"; sai da fila para o próximo não voltar nele
            runCatching { com.tubo.android.data.Queue.remove(s.videoUrl) }
        }
    }

    /** Botão "anterior" da barra da TV: volta ao vídeo de antes; o atual volta para o começo da fila. */
    fun queuePrevious(context: Context) {
        val s = _state.value ?: return
        scope.launch {
            val prev = com.tubo.android.player.QueueNav.pop() ?: return@launch
            saveRemoteProgress(s)
            castDetails?.takeIf { it.url == s.videoUrl }?.let { cur ->
                runCatching {
                    com.tubo.android.data.Queue.addFirst(
                        com.tubo.android.data.VideoItem(
                            url = cur.url, title = cur.title, thumbnail = cur.thumbnail, channelName = cur.channelName,
                            channelUrl = cur.channelUrl, durationSeconds = cur.durationSeconds, viewCount = -1,
                            uploadedText = null, isLive = false, isShort = false,
                        ),
                    )
                }
            }
            runCatching { switchTo(context, prev.url) }
        }
    }

    /** Para a transmissão; devolve a última posição (para continuar no celular). */
    fun stop(context: Context): Long {
        val last = _state.value?.positionMs ?: 0
        val t = active
        active = null
        pollJob?.cancel()
        wifiWait?.cancel()
        scope.launch {
            when (t) {
                is Target.Cast -> runCatching {
                    castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.unregisterCallback(castCallback)
                    castContext?.sessionManager?.endCurrentSession(true)
                }
                is Target.Dlna -> runCatching { DlnaClient.stop(t.device) }
                null -> {}
            }
        }
        _state.value = null
        LocalStreamServer.stop()
        CastService.stop(context.applicationContext)
        return last
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) { sessionReady?.complete(session) }
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) { sessionReady?.complete(session) }
        override fun onSessionStartFailed(session: CastSession, error: Int) { sessionReady?.complete(null) }
        override fun onSessionEnded(session: CastSession, error: Int) {
            if (active is Target.Cast) {
                _state.value = null
                active = null
                pollJob?.cancel()
                LocalStreamServer.stop()
                appContext?.let { CastService.stop(it) }
            }
        }
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumeFailed(session: CastSession, error: Int) { sessionReady?.complete(null) }
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }
}
