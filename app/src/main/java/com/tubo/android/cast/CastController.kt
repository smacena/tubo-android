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
        CastService.start(app, "transmitindo para ${target.name}")
        scope.launch {
            val ok = runCatching {
                when (target) {
                    is Target.Cast -> startCast(app, target, details, positionMs)
                    is Target.Dlna -> startDlna(app, target, details, positionMs)
                }
            }.getOrElse { Log.w(TAG, "transmissão falhou", it); false }
            if (!ok && _state.value?.error == null) {
                _state.value = _state.value?.copy(error = "não foi possível transmitir para ${target.name}")
            }
        }
    }

    private suspend fun startCast(context: Context, target: Target.Cast, details: VideoDetails, positionMs: Long): Boolean {
        val wanted = com.tubo.android.data.Settings.castQuality.value
        val dash = StreamPreparer.dash(context, details, wanted)
        val prepared = dash ?: StreamPreparer.progressive(context, details) ?: return false
        _state.value = _state.value?.copy(quality = prepared.description, status = "conectando…")

        val session = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected }
            ?: run {
                sessionReady = CompletableDeferred()
                router?.selectRoute(target.route)
                withTimeoutOrNull(25_000) { sessionReady?.await() }
            }
            ?: return false
        val client = session.remoteMediaClient ?: return false

        // Qualidade escolhida (até 4K); se a TV recusar, 1080p em H.264; por fim, arquivo único
        if (!castLoad(client, prepared, details, positionMs)) {
            val fallbacks = listOfNotNull(
                if (dash != null && wanted > 1080) suspend { StreamPreparer.dash(context, details, 1080) } else null,
                if (dash != null) suspend { StreamPreparer.progressive(context, details) } else null,
            )
            var ok = false
            for (next in fallbacks) {
                val p = next() ?: continue
                _state.value = _state.value?.copy(quality = p.description, status = "tentando ${p.description}…")
                if (castLoad(client, p, details, positionMs)) { ok = true; break }
            }
            if (!ok) return false
        }
        castDetails = details
        client.registerCallback(castCallback)
        startPolling()
        refreshVolume()
        return true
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
        client.load(request).setResultCallback { result -> done.complete(result.status.isSuccess) }
        return withTimeoutOrNull(30_000) { done.await() } ?: false
    }

    private var downgrading = false
    private var castDetails: VideoDetails? = null

    /** A TV não aguentou 4K/1440p: recarrega em 1080p H.264 do mesmo ponto. */
    private fun downgrade() {
        val details = castDetails ?: return
        val ctx = appContext ?: return
        val client = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        downgrading = true
        val pos = _state.value?.positionMs ?: 0
        _state.value = _state.value?.copy(status = "a TV não aceitou, mudando para 1080p…", error = null)
        scope.launch {
            val p = StreamPreparer.dash(ctx, details, 1080) ?: StreamPreparer.progressive(ctx, details)
            if (p != null && castLoad(client, p, details, pos)) _state.value = _state.value?.copy(quality = p.description)
            downgrading = false
        }
    }

    private val castCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = updateFromCast()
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
            error = if (idleError && !downgrading) "a TV não conseguiu tocar este vídeo" else s.error,
        )
        if (idleError && !downgrading && s.quality == "4K" || idleError && !downgrading && s.quality == "1440p") downgrade()
    }

    private suspend fun startDlna(context: Context, target: Target.Dlna, details: VideoDetails, positionMs: Long): Boolean {
        val prepared = StreamPreparer.progressive(context, details)
        if (prepared == null) {
            _state.value = _state.value?.copy(error = "Este vídeo não tem versão para Smart TV. Baixe o vídeo e tente de novo.")
            return false
        }
        _state.value = _state.value?.copy(quality = prepared.description)
        if (!DlnaClient.load(target.device, prepared.url, details.title, prepared.contentType)) return false
        if (positionMs > 5_000) {
            delay(2_500)
            DlnaClient.seek(target.device, positionMs)
        }
        startPolling()
        refreshVolume()
        return true
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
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

    /** Para a transmissão; devolve a última posição (para continuar no celular). */
    fun stop(context: Context): Long {
        val last = _state.value?.positionMs ?: 0
        val t = active
        active = null
        pollJob?.cancel()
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
