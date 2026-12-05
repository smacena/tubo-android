package com.tubo.android.cast

import com.tubo.android.data.VideoDetails
import com.tubo.android.platform.Context
import com.tubo.android.platform.Log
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
import kotlinx.coroutines.withContext
import su.litvak.chromecast.api.v2.ChromeCast
import su.litvak.chromecast.api.v2.ChromeCasts
import su.litvak.chromecast.api.v2.ChromeCastsListener
import su.litvak.chromecast.api.v2.Media
import su.litvak.chromecast.api.v2.MediaStatus

/** Transmissão para a TV: Chromecast (Google Cast) e Smart TVs (DLNA), num controle só. */
object CastController {
    private const val TAG = "CastController"
    private const val DEFAULT_RECEIVER = "CC1AD845"

    sealed interface Target {
        val name: String
        val kind: String

        data class Cast(val device: ChromeCast) : Target {
            override val name: String get() = device.title ?: device.name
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _devices = MutableStateFlow<List<Target>>(emptyList())
    val devices: StateFlow<List<Target>> = _devices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _state = MutableStateFlow<RemoteState?>(null)
    val state: StateFlow<RemoteState?> = _state.asStateFlow()

    private var castDevices: List<Target.Cast> = emptyList()
    private var dlnaDevices: List<Target.Dlna> = emptyList()
    private var scanJob: Job? = null
    private var pollJob: Job? = null
    private var active: Target? = null
    private var appContext: Context? = null
    private var discoveryOn = false

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    // ---------- Procura de aparelhos ----------

    private val castListener = object : ChromeCastsListener {
        override fun newChromeCastDiscovered(chromeCast: ChromeCast) = refreshCast()
        override fun chromeCastRemoved(chromeCast: ChromeCast) = refreshCast()
    }

    private fun refreshCast() {
        castDevices = runCatching { ChromeCasts.get().map { Target.Cast(it) } }.getOrDefault(emptyList())
        _devices.value = castDevices + dlnaDevices
    }

    fun startDiscovery(context: Context) {
        scanJob?.cancel()
        scanJob = scope.launch {
            _scanning.value = true
            if (!discoveryOn) {
                runCatching {
                    ChromeCasts.registerListener(castListener)
                    ChromeCasts.startDiscovery()
                    discoveryOn = true
                }.onFailure { Log.w(TAG, "Google Cast indisponível", it) }
            }
            refreshCast()
            while (isActive) {
                dlnaDevices = DlnaClient.discover(context).map { Target.Dlna(it) }
                refreshCast()
                _scanning.value = false
                delay(8_000)
            }
        }
    }

    fun stopDiscovery() {
        scanJob?.cancel()
        _scanning.value = false
        if (discoveryOn) {
            discoveryOn = false
            runCatching { ChromeCasts.unregisterListener(castListener) }
            runCatching { ChromeCasts.stopDiscovery() }
        }
    }

    // ---------- Transmitir ----------

    fun start(context: Context, target: Target, details: VideoDetails, positionMs: Long) {
        stopDiscovery()
        val app = context.applicationContext
        active = target
        _state.value = RemoteState(target.name, details.title, details.url)
        CastLog.clear()
        LocalStreamServer.tvReached = false
        CastLog.add("Tubo ${com.tubo.android.BuildConfig.VERSION_NAME} · Linux ${System.getProperty("os.version")} · ${System.getProperty("os.arch")}")
        CastLog.add("transmitir para ${target.name} (${target.kind}) · vídeo: ${details.title}")
        CastLog.add("endereço do computador na rede: ${LocalStreamServer.localIp(app)}")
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
                    "a TV não conseguiu acessar o computador. Confira se os dois estão na mesma rede"
                else "não foi possível transmitir para ${target.name}"
                CastLog.add("falhou: $msg")
                _state.value = _state.value?.copy(error = msg)
            }
        }
    }

    private var castConnected = false
    private var chromecast: ChromeCast? = null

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

    private suspend fun connectCast(device: ChromeCast): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (!device.isConnected) device.connect()
            device.setAutoReconnect(true)
            val running = device.runningApp
            if (running?.id != DEFAULT_RECEIVER) device.launchApp(DEFAULT_RECEIVER)
            true
        }.getOrElse {
            CastLog.add("erro ao conectar: ${it.javaClass.simpleName}: ${it.message}")
            false
        }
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

        CastLog.add("conectando ao Chromecast…")
        if (!connectCast(target.device)) {
            CastLog.add("o Chromecast não respondeu")
            _state.value = _state.value?.copy(error = "não conectou ao Chromecast. Tente de novo")
            return false
        }
        chromecast = target.device
        castConnected = true
        CastLog.add("conectado: ${target.device.model ?: "?"} (${target.name})")

        while (prepared != null) {
            _state.value = _state.value?.copy(quality = prepared.description, status = "carregando ${prepared.description}…", error = null)
            CastLog.add("tentando ${prepared.description}")
            if (castLoad(target.device, prepared, details, positionMs)) {
                CastLog.add("a TV aceitou ${prepared.description}")
                castDetails = details
                startPolling()
                refreshVolume()
                return true
            }
            CastLog.add("a TV recusou ${prepared.description}")
            prepared = nextPrepared()
        }
        _state.value = _state.value?.copy(
            error = if (LocalStreamServer.tvReached) "a TV recusou todas as qualidades deste vídeo"
            else "a TV não conseguiu acessar o computador. Confira se os dois estão na mesma rede",
        )
        return false
    }

    private suspend fun castLoad(device: ChromeCast, p: StreamPreparer.Prepared, details: VideoDetails, positionMs: Long): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val meta = HashMap<String, Any>()
                meta[Media.METADATA_TITLE] = details.title
                meta[Media.METADATA_SUBTITLE] = details.channelName
                val media = Media(
                    p.url, p.contentType, details.durationSeconds.takeIf { it > 0 }?.toDouble(),
                    Media.StreamType.BUFFERED, null, meta, null, null,
                )
                val status = device.load(media)
                if (positionMs > 1_000) runCatching { device.seek(positionMs / 1000.0) }
                status == null || status.playerState != MediaStatus.PlayerState.IDLE ||
                    status.idleReason != MediaStatus.IdleReason.ERROR
            }.getOrElse {
                CastLog.add("resposta da TV ao carregar: ${it.javaClass.simpleName} ${it.message ?: ""}".trim())
                false
            }
        }

    private var downgrading = false
    private var castDetails: VideoDetails? = null

    private fun downgrade() {
        val details = castDetails ?: return
        val device = chromecast ?: return
        downgrading = true
        val pos = _state.value?.positionMs ?: 0
        scope.launch {
            var ok = false
            while (!ok) {
                val p = nextPrepared() ?: break
                _state.value = _state.value?.copy(status = "a TV não conseguiu tocar, tentando ${p.description}…", error = null)
                CastLog.add("tentando ${p.description}")
                ok = castLoad(device, p, details, pos)
                if (ok) {
                    CastLog.add("a TV aceitou ${p.description}")
                    _state.value = _state.value?.copy(quality = p.description)
                } else CastLog.add("a TV recusou ${p.description}")
            }
            if (!ok) {
                CastLog.add("nenhuma qualidade funcionou")
                _state.value = _state.value?.copy(error = "a TV não conseguiu tocar este vídeo em nenhuma qualidade")
            }
            delay(3_000)
            downgrading = false
        }
    }

    private fun updateFromCast() {
        val device = chromecast ?: return
        val s = _state.value ?: return
        val ms = runCatching { device.mediaStatus }.getOrNull() ?: return
        val idleError = ms.playerState == MediaStatus.PlayerState.IDLE && ms.idleReason == MediaStatus.IdleReason.ERROR
        val dur = ms.media?.duration?.let { (it * 1000).toLong() }?.takeIf { it > 0 } ?: s.durationMs
        _state.value = s.copy(
            playing = ms.playerState == MediaStatus.PlayerState.PLAYING,
            positionMs = (ms.currentTime * 1000).toLong(),
            durationMs = dur,
            status = when (ms.playerState) {
                MediaStatus.PlayerState.BUFFERING, MediaStatus.PlayerState.LOADING -> "carregando…"
                MediaStatus.PlayerState.PLAYING -> "tocando"
                MediaStatus.PlayerState.PAUSED -> "pausado"
                else -> s.status
            },
            error = s.error,
        )
        if (idleError && !downgrading && s.error == null) {
            CastLog.add("a TV parou com erro tocando ${s.quality}")
            downgrade()
        }
        // Acabou normalmente: avisa a barra para parar de mostrar
        if (ms.playerState == MediaStatus.PlayerState.IDLE && ms.idleReason == MediaStatus.IdleReason.FINISHED) {
            _state.value = _state.value?.copy(playing = false, status = "terminou")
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

    private var networkWait: Job? = null

    /** A rede caiu no meio da transmissão: espera voltar e manda a TV continuar do mesmo ponto. */
    private fun waitForNetwork() {
        if (networkWait?.isActive == true) return
        val ctx = appContext ?: return
        val pos = _state.value?.positionMs ?: 0
        downgrading = true
        CastLog.add("a rede do computador caiu; esperando voltar")
        _state.value = _state.value?.copy(status = "a rede caiu · continua quando voltar", error = null)
        networkWait = scope.launch {
            com.tubo.android.net.Connectivity.awaitNetwork(ctx, wifiOnly = true)
            delay(2_500)
            CastLog.add("a rede voltou (endereço ${LocalStreamServer.localIp(ctx)}); continuando de ${pos / 1000}s")
            val details = castDetails
            when (val t = active) {
                is Target.Cast -> {
                    if (details != null && connectCast(t.device)) {
                        ladderIndex = currentStep
                        currentKey?.let { tried.remove(it) }
                        val p = nextPrepared()
                        if (p != null && castLoad(t.device, p, details, pos)) {
                            CastLog.add("a TV continuou em ${p.description}")
                            _state.value = _state.value?.copy(quality = p.description, status = "carregando…")
                        } else CastLog.add("a TV não aceitou continuar")
                    } else CastLog.add("o Chromecast não voltou a conectar")
                }
                is Target.Dlna -> if (details != null) runCatching { startDlna(ctx, t, details, pos) }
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
                    waitForNetwork()
                    delay(1_000)
                    continue
                }
                if (networkWait?.isActive == true) { delay(1_000); continue }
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
                is Target.Cast -> runCatching { if (s.playing) t.device.pause() else t.device.play() }
                is Target.Dlna -> if (s.playing) DlnaClient.pause(t.device) else DlnaClient.play(t.device)
                null -> {}
            }
        }
    }

    fun seekTo(positionMs: Long) {
        scope.launch {
            when (val t = active) {
                is Target.Cast -> runCatching { t.device.seek(positionMs / 1000.0) }
                is Target.Dlna -> DlnaClient.seek(t.device, positionMs)
                null -> {}
            }
        }
    }

    // ---------- Volume da TV ----------

    private val _volume = MutableStateFlow(50)
    val volume: StateFlow<Int> = _volume.asStateFlow()

    fun refreshVolume() {
        scope.launch {
            when (val t = active) {
                is Target.Cast -> runCatching { t.device.status?.volume?.level?.let { _volume.value = (it * 100).toInt() } }
                is Target.Dlna -> DlnaClient.getVolume(t.device)?.let { _volume.value = it }
                null -> {}
            }
        }
    }

    fun adjustVolume(direction: Int) {
        if (direction == 0) return
        setVolume(_volume.value + direction * 5)
    }

    fun setVolume(value: Int) {
        val v = value.coerceIn(0, 100)
        _volume.value = v
        scope.launch {
            when (val t = active) {
                is Target.Cast -> runCatching { t.device.setVolume(v / 100f) }
                is Target.Dlna -> DlnaClient.setVolume(t.device, v)
                null -> {}
            }
        }
    }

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

    private fun saveRemoteProgress(s: RemoteState) {
        if (s.durationMs > 0 && s.positionMs > 0) com.tubo.android.data.Library.saveProgressAsync(s.videoUrl, s.positionMs, s.durationMs)
    }

    private suspend fun switchTo(context: Context, url: String) {
        val target = active ?: return
        val details = detailsOf(url)
        pollJob?.cancel()
        val start = com.tubo.android.data.Library.resumePosition(url)
        start(context, target, details, start)
    }

    fun queueNext(context: Context) {
        val s = _state.value ?: return
        scope.launch {
            val next = runCatching { com.tubo.android.data.Queue.next(s.videoUrl) }.getOrNull() ?: return@launch
            val leaving = castDetails?.takeIf { it.url == s.videoUrl }
            val ok = runCatching { switchTo(context, next.url) }.isSuccess
            if (!ok) return@launch
            saveRemoteProgress(s)
            leaving?.let { com.tubo.android.player.QueueNav.push(entryOf(it)) }
            runCatching { com.tubo.android.data.Queue.remove(s.videoUrl) }
        }
    }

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

    /** Para a transmissão; devolve a última posição (para continuar no computador). */
    fun stop(context: Context): Long {
        val last = _state.value?.positionMs ?: 0
        val t = active
        active = null
        pollJob?.cancel()
        networkWait?.cancel()
        scope.launch {
            when (t) {
                is Target.Cast -> runCatching {
                    t.device.stopApp()
                    t.device.disconnect()
                }
                is Target.Dlna -> runCatching { DlnaClient.stop(t.device) }
                null -> {}
            }
            chromecast = null
        }
        _state.value = null
        LocalStreamServer.stop()
        return last
    }
}
