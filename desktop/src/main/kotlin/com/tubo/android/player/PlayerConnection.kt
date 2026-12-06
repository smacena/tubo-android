package com.tubo.android.player

import com.tubo.android.cast.LocalStreamServer
import com.tubo.android.data.Library
import com.tubo.android.data.Queue
import com.tubo.android.data.Settings
import com.tubo.android.data.SponsorBlock
import com.tubo.android.data.VideoDetails
import com.tubo.android.data.YouTubeRepository
import com.tubo.android.data.toVideoItem
import com.tubo.android.net.Connectivity
import com.tubo.android.net.Http
import com.tubo.android.net.PlaybackActivity
import com.tubo.android.platform.AppContext
import com.tubo.android.platform.AppDirs
import com.tubo.android.platform.Log
import com.tubo.android.platform.Notifier
import com.tubo.android.platform.Toast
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
import java.io.File

/** Estado do player que a interface observa. */
data class PlayerUiState(
    val mediaId: String? = null,
    val title: String? = null,
    val channel: String? = null,
    val artwork: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val speed: Float = 1f,
    val height: Int = 0,
    /** Qualidade automática ligada para o vídeo atual. */
    val autoQuality: Boolean = false,
    val availableHeights: List<Int> = emptyList(),
    val subtitles: List<SubtitleOption> = emptyList(),
    val error: String? = null,
    /** Traduzindo a legenda para português. */
    val translating: Boolean = false,
    val translateStatus: String = "",
    val volume: Int = 100,
    val muted: Boolean = false,
    /** O vídeo atual é uma transmissão ao vivo. */
    val isLive: Boolean = false,
    /** Só áudio (modo podcast ou arquivo de áudio). */
    val audioOnly: Boolean = false,
)

data class SubtitleOption(val label: String, val language: String?, val selected: Boolean, internal val groupIndex: Int)

/** Valor de "qualidade automática" na troca de qualidade. */
const val AUTO_QUALITY = 0

/** Legenda escolhida, já lida, para desenhar por cima do vídeo. */
class ActiveSubtitle(val label: String, val cues: List<SubtitleCue>) {
    fun textAt(positionMs: Long): String? {
        var lo = 0
        var hi = cues.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (cues[mid].startMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        var i = found
        while (i >= 0 && i > found - 5) {
            val c = cues[i]
            if (positionMs < c.endMs) return c.lines.joinToString("\n")
            i--
        }
        return null
    }
}

/**
 * Liga a interface ao player (VLC): toca, pausa, troca de qualidade, pula trechos do
 * SponsorBlock, guarda até onde cada vídeo foi visto e segue a fila.
 */
class PlayerConnection {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var vlc: VlcPlayer? = null

    private val _controller = MutableStateFlow<VlcPlayer?>(null)
    /** O player (null se o VLC não estiver instalado). */
    val controller: StateFlow<VlcPlayer?> = _controller.asStateFlow()

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _subtitle = MutableStateFlow<ActiveSubtitle?>(null)
    /** Legenda ligada (null = desligada). */
    val subtitle: StateFlow<ActiveSubtitle?> = _subtitle.asStateFlow()

    private data class Meta(val id: String, val title: String?, val channel: String?, val channelUrl: String?, val artwork: String?)

    private var meta: Meta? = null
    private var resolved: ResolvedMedia? = null
    private var currentChannel: String? = null
    private var tickJob: Job? = null
    private var networkWait: Job? = null
    private var localRoutes = mutableListOf<String>()
    private var routeCounter = 0

    /** Prepara o VLC. Sem ele instalado, o app avisa na hora de tocar. */
    fun connect() {
        if (vlc != null) return
        if (!VlcPlayer.available) {
            _state.value = _state.value.copy(error = "O VLC não está instalado. Instale com: sudo apt install vlc")
            return
        }
        val p = VlcPlayer()
        p.setVolume(Settings.volume.value)
        vlc = p
        _controller.value = p
        scope.launch { p.state.collect { onVlcState(it) } }
        tickJob = scope.launch { tickLoop(p) }
        refresh()
    }

    fun release() {
        tickJob?.cancel()
        saveProgress()
        vlc?.release()
        vlc = null
        _controller.value = null
    }

    // ---------- Tocar ----------

    /** Começa a tocar um vídeo (busca os streams na qualidade padrão da rede atual). */
    suspend fun play(details: VideoDetails, startPositionMs: Long = 0) {
        if (Settings.overDailyLimit() && Settings.dailyLimitBlocks.value) {
            PlayerModes.setLimitReached(true)
            return
        }
        PlayerModes.setLimitReached(false)
        val podcast = PlayerModes.podcast.value
        val local = com.tubo.android.download.Downloads.completed(details.url)
        val media = local?.let(::localMedia)?.also(PlaybackRegistry::putResolved)
            ?: PlaybackRegistry.resolved(details.url)?.takeIf { it.audioOnly == podcast && !it.isLocal }
            ?: MediaResolver.resolve(details.info, Settings.preferredQuality(), audioOnly = podcast)
                .also(PlaybackRegistry::putResolved)
        currentChannel = details.channelUrl
        recoveries.remove(details.url)
        // Abriu outro vídeo por conta própria: o "anterior" da fila recomeça
        if (meta?.id != details.url) QueueNav.clear()
        val start = if (startPositionMs > 0 || details.isLive) startPositionMs
        else Library.resumePosition(details.url)
        _state.value = _state.value.copy(error = null)
        Library.recordHistory(details.toVideoItem())
        open(Meta(details.url, details.title, details.channelName, details.channelUrl, details.thumbnail), media, start)
        vlc?.setSpeed(Settings.speedFor(details.channelUrl) ?: 1f)
    }

    /** Toca um download sem internet (quando não dá para buscar os detalhes do vídeo). */
    suspend fun playOffline(download: com.tubo.android.data.db.Download) {
        val media = localMedia(download).also(PlaybackRegistry::putResolved)
        open(
            Meta(download.url, download.title, download.channelName, null, download.thumbnail),
            media, Library.resumePosition(download.url),
        )
    }

    private fun localMedia(d: com.tubo.android.data.db.Download) = ResolvedMedia(
        videoUrl = d.url,
        pieces = listOf(MediaPiece.Progressive(File(d.filePath!!).absolutePath)),
        subtitles = emptyList(),
        height = d.height,
        availableHeights = emptyList(),
        durationSeconds = d.durationSeconds,
        audioOnly = d.kind == "audio",
        isLocal = true,
    )

    /** Carrega no VLC: serve os links do YouTube pelo servidor local e toca. */
    private fun open(m: Meta, media: ResolvedMedia, startMs: Long, autoPlay: Boolean = true) {
        val p = vlc ?: return
        resolved = media
        meta = m
        _subtitle.value = null
        localRoutes.forEach(LocalStreamServer::unpublish)
        localRoutes.clear()
        autoStall.clear()
        val first = media.pieces.first()
        var audio: String? = null
        val mrl: String
        when {
            first is MediaPiece.Hls -> mrl = first.uri
            first is MediaPiece.Progressive && !first.uri.startsWith("http") -> mrl = File(first.uri).toURI().toString()
            else -> {
                mrl = serve(first)
                media.pieces.getOrNull(1)?.takeIf { it !is MediaPiece.Subtitle }?.let { audio = serve(it) }
            }
        }
        PlaybackActivity.playing = true
        openedAt = System.currentTimeMillis()
        startedSinceOpen = false
        playStartedAt = 0L
        Log.i("Player", "tocando ${m.id}: ${media.pieces.map { it::class.simpleName + (if (it is MediaPiece.Remote) " " + it.height + "p " + it.mimeType else "") }} · mrl=${mrl.substringBefore('?')} · áudio separado=${audio != null}")
        p.load(mrl, audio, startMs, autoPlay, userAgent = Http.USER_AGENT)
        refresh()
    }

    private fun serve(piece: MediaPiece): String {
        val name = "p${routeCounter++}" + if (piece is MediaPiece.Remote && piece.isAudio) ".m4a" else ".mp4"
        val (type, length) = when (piece) {
            is MediaPiece.Remote -> piece.mimeType to piece.contentLength
            else -> "video/mp4" to -1L
        }
        localRoutes += name
        return LocalStreamServer.publishLocal(name, LocalStreamServer.Route.Proxy(piece.uri, type, length))
    }

    /** Liga/desliga o modo podcast (só áudio) no vídeo atual, mantendo a posição. */
    suspend fun setPodcast(details: VideoDetails?, on: Boolean) {
        PlayerModes.setPodcast(on)
        val p = vlc ?: return
        if (details == null || meta?.id != details.url) return
        val position = p.currentPosition
        val wasPlaying = p.state.value.playing
        val media = MediaResolver.resolve(details.info, Settings.preferredQuality(), audioOnly = on)
            .also(PlaybackRegistry::putResolved)
        open(Meta(details.url, details.title, details.channelName, details.channelUrl, details.thumbnail), media, position, autoPlay = wasPlaying)
    }

    /** Troca a qualidade mantendo a posição. [height] 0 = automática. */
    suspend fun changeQuality(details: VideoDetails, height: Int) {
        val p = vlc ?: return
        val position = p.currentPosition
        val wasPlaying = p.state.value.playing
        val media = if (height == AUTO_QUALITY) {
            MediaResolver.resolve(details.info, Settings.preferredQuality(), audioOnly = PlayerModes.podcast.value, auto = true)
        } else {
            MediaResolver.resolve(details.info, height, audioOnly = PlayerModes.podcast.value, auto = false)
        }.also(PlaybackRegistry::putResolved)
        open(Meta(details.url, details.title, details.channelName, details.channelUrl, details.thumbnail), media, position, autoPlay = wasPlaying)
    }

    // ---------- Faixas de áudio (idiomas e dublagem) ----------

    class AudioOption(val id: String, val label: String, val shortLabel: String)

    /** Faixas de áudio diferentes do vídeo (uma por idioma/dublagem). */
    fun audioOptions(details: VideoDetails): List<AudioOption> =
        details.info.audioStreams.orEmpty().filter { !it.audioTrackId.isNullOrBlank() }.distinctBy { it.audioTrackId }.map { s ->
            val lang = s.audioLocale?.getDisplayLanguage(java.util.Locale("pt", "BR"))?.replaceFirstChar { it.uppercase() }
                ?.takeIf { it.isNotBlank() } ?: s.audioTrackName ?: s.audioTrackId!!
            val kind = when (s.audioTrackType?.name) {
                "ORIGINAL" -> "original"
                "DUBBED" -> "dublado"
                "DESCRIPTIVE" -> "descritivo"
                else -> null
            }
            AudioOption(s.audioTrackId!!, listOfNotNull(lang, kind).joinToString(" · "), lang)
        }

    /** A faixa em uso: a escolhida, ou a original. */
    fun selectedAudioId(details: VideoDetails): String? {
        AudioChoice.track[details.url]?.let { return it }
        val streams = details.info.audioStreams.orEmpty()
        return (streams.firstOrNull { it.audioTrackType?.name == "ORIGINAL" } ?: streams.firstOrNull { !it.audioTrackId.isNullOrBlank() })?.audioTrackId
    }

    /** Troca a faixa de áudio mantendo a posição e a qualidade. */
    suspend fun selectAudioTrack(details: VideoDetails, id: String) {
        AudioChoice.track[details.url] = id
        val height = if (resolved?.auto == true) AUTO_QUALITY else resolved?.height?.takeIf { it > 0 } ?: Settings.preferredQuality()
        changeQuality(details, height)
    }

    /** Passou da hora e o vídeo recém-aberto ainda não começou a tocar (travado sem erro). */
    private var openedAt = 0L
    private var startedSinceOpen = true
    private var playStartedAt = 0L
    private val audioChecked = mutableSetOf<String>()
    private fun stuck() = !startedSinceOpen && openedAt > 0 && System.currentTimeMillis() - openedAt > 20_000

    /** O vídeo precisa ser (re)carregado: é outro, ou o player parou por erro ou travou ao abrir. */
    fun needsStart(url: String): Boolean {
        val p = vlc ?: return false
        val s = p.state.value
        return meta?.id != url || s.error || !s.hasMedia || (stuck() && !s.playing)
    }

    fun setSpeed(speed: Float) {
        vlc?.setSpeed(speed)
        Settings.rememberSpeed(currentChannel, speed)
        refresh()
    }

    fun togglePlay() {
        val p = vlc ?: return
        val s = p.state.value
        when {
            s.ended -> { p.seekTo(0); p.play() }
            s.error -> meta?.let { m -> resolved?.let { open(m, it, p.currentPosition) } }
            else -> p.togglePause()
        }
    }

    fun seekTo(positionMs: Long) { vlc?.seekTo(positionMs) }

    /** Pula para frente ou para trás (setas do teclado, botões de ±10/30 s). */
    fun skip(deltaMs: Long) {
        val p = vlc ?: return
        val max = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0, max))
    }

    fun stop() {
        saveProgress()
        vlc?.stop()
        localRoutes.forEach(LocalStreamServer::unpublish)
        localRoutes.clear()
        meta = null
        resolved = null
        _subtitle.value = null
        PlaybackActivity.playing = false
        refresh()
    }

    fun pause() { vlc?.pause() }

    fun setVolume(v: Int) {
        vlc?.setVolume(v)
        Settings.setVolume(v)
        refresh()
    }

    fun toggleMute() {
        val p = vlc ?: return
        p.setMuted(!p.isMuted)
        refresh()
    }

    fun currentPositionMs(): Long = vlc?.currentPosition ?: 0L

    // ---------- Fila (próximo / anterior) ----------

    /** Botão "próximo": o próximo da fila (se não houver, não faz nada). */
    fun queueNext() {
        scope.launch { playNextInQueue(meta?.id) }
    }

    /** Botão "anterior": volta ao vídeo de antes; o atual volta para o começo da fila. */
    fun queuePrevious() {
        scope.launch {
            val prev = QueueNav.pop() ?: return@launch
            currentEntry()?.let { cur ->
                runCatching {
                    Queue.addFirst(
                        com.tubo.android.data.VideoItem(
                            url = cur.url, title = cur.title, thumbnail = cur.thumbnail, channelName = cur.channelName,
                            channelUrl = cur.channelUrl, durationSeconds = cur.durationSeconds, viewCount = -1,
                            uploadedText = null, isLive = false, isShort = false,
                        ),
                    )
                }
            }
            saveProgress()
            runCatching { playEntry(prev.url, prev.title, prev.channelName, prev.channelUrl, prev.thumbnail) }
        }
    }

    private fun currentEntry(): QueueNav.Entry? {
        val m = meta ?: return null
        val details = PlaybackRegistry.details(m.id)
        return QueueNav.Entry(
            url = m.id,
            title = m.title ?: details?.title ?: "",
            channelName = m.channel ?: details?.channelName,
            channelUrl = m.channelUrl ?: details?.channelUrl,
            thumbnail = m.artwork ?: details?.thumbnail,
            durationSeconds = details?.durationSeconds ?: ((vlc?.duration ?: 0) / 1000),
        )
    }

    /** Troca o vídeo por outro (da fila ou o anterior), retomando de onde parou. */
    private suspend fun playEntry(url: String, title: String, channelName: String?, channelUrl: String?, thumbnail: String?) {
        val media = PlaybackRegistry.ensureResolved(url)
        val start = Library.resumePosition(url)
        PlayerModes.setAutoAdvanced(url)
        currentChannel = channelUrl
        open(Meta(url, title, channelName, channelUrl, thumbnail), media, start)
        vlc?.setSpeed(Settings.speedFor(channelUrl) ?: 1f)
    }

    /** Toca o próximo da fila; false se a fila estiver vazia ou não der para tocar. */
    private suspend fun playNextInQueue(currentUrl: String?): Boolean {
        val next = runCatching { Queue.next(currentUrl) }.getOrNull() ?: return false
        val leaving = currentEntry()
        return runCatching {
            saveProgress()
            playEntry(next.url, next.title, next.channelName, next.channelUrl, next.thumbnail)
            // O que estava tocando vira o "anterior" e sai da fila
            leaving?.takeIf { it.url != next.url }?.let(QueueNav::push)
            if (currentUrl != null && currentUrl != next.url) runCatching { Queue.remove(currentUrl) }
            with(Queue) { Library.recordHistory(next.toVideoItem()) }
            true
        }.getOrElse {
            // Não deu para tocar este: tira da fila e tenta o seguinte
            Queue.remove(next.url)
            playNextInQueue(currentUrl)
        }
    }

    // ---------- Eventos do VLC ----------

    private var endedHandledFor: String? = null

    private fun onVlcState(s: VlcState) {
        PlaybackActivity.playing = s.playing || s.buffering
        if (s.playing) { startedSinceOpen = true; if (playStartedAt == 0L) playStartedAt = System.currentTimeMillis(); _state.value = _state.value.copy(error = null) }
        refresh()
        if (s.ended && meta != null && endedHandledFor != meta?.id) {
            val finished = meta!!.id
            endedHandledFor = finished
            saveProgress()
            scope.launch {
                // Assistido até o fim: sai da fila ("fecha a aba")
                runCatching { Queue.remove(finished) }
                if (Settings.queueAutoplay.value) playNextInQueue(finished)
            }
        }
        if (!s.ended && s.playing) endedHandledFor = null
        if (s.error) onError()
    }

    private val recoveries = mutableMapOf<String, Int>()

    private fun onError() {
        val m = meta ?: return
        val media = resolved ?: return
        // Sem internet: espera a conexão voltar e continua sozinho
        if (!Connectivity.isOnline(AppContext)) {
            _state.value = _state.value.copy(error = "sem internet · o vídeo continua sozinho quando a conexão voltar")
            if (networkWait?.isActive == true) return
            val position = vlc?.currentPosition ?: 0
            networkWait = scope.launch {
                Connectivity.awaitNetwork(AppContext)
                delay(1_500) // a rede nova costuma levar um instante para funcionar de verdade
                if (meta?.id == m.id) open(m, media, position)
            }
            return
        }
        // Os links do YouTube expiram: busca novos e retoma do mesmo ponto
        val attempt = (recoveries[m.id] ?: 0) + 1
        if (!media.isLocal && attempt <= 2) {
            recoveries[m.id] = attempt
            val position = vlc?.currentPosition ?: 0
            scope.launch {
                val fresh = runCatching {
                    val d = YouTubeRepository.video(m.id).also(PlaybackRegistry::putDetails)
                    MediaResolver.resolve(
                        d.info,
                        if (media.auto) Settings.preferredQuality() else media.height.takeIf { it > 0 } ?: Settings.preferredQuality(),
                        media.audioOnly, auto = media.auto,
                    )
                }.getOrNull() ?: return@launch
                PlaybackRegistry.putResolved(fresh)
                if (meta?.id == m.id) open(m, fresh, position)
            }
            return
        }
        _state.value = _state.value.copy(
            error = if (media.isLocal) "Não foi possível tocar este arquivo." else "O YouTube recusou o vídeo agora. Tente de novo em instantes.",
        )
    }

    // ---------- Rotina de fundo (a cada 300 ms) ----------

    private var segments: List<SponsorBlock.Segment> = emptyList()
    private var segmentsFor: String? = null
    private val skipped = mutableSetOf<SponsorBlock.Segment>()
    private var lastSave = 0L
    private var lastTick = System.currentTimeMillis()
    private var warnedLimit = false

    private suspend fun tickLoop(p: VlcPlayer) {
        while (scope.isActive) {
            delay(300)
            val m = meta ?: continue
            if (m.id != segmentsFor) loadSegments(m.id)
            // Abriu (ou trocou de qualidade) e nada tocou, nem deu erro: tenta de novo com links novos
            if (stuck() && !p.state.value.playing) {
                Log.w("Player", "travado ao abrir ${m.id} (${(System.currentTimeMillis() - openedAt) / 1000}s sem tocar): tentando de novo")
                openedAt = System.currentTimeMillis()
                onError()
            }
            if (!p.state.value.playing) { lastTick = System.currentTimeMillis(); continue }
            checkSegments(p)
            checkSilentAudio(p)
            checkSleepAndLimit(p)
            if (System.currentTimeMillis() - lastSave > 5_000) saveProgress()
            checkAutoQuality(p)
            // A qualidade (altura) mostrada acompanha o que o VLC está decodificando
            if (resolved?.auto == true) refresh()
        }
    }

    /**
     * Vídeo com áudio separado que tocou mas ficou sem nenhuma faixa de áudio (o Opus às vezes falha):
     * reabre uma vez usando o áudio em M4A, no mesmo ponto.
     */
    private fun checkSilentAudio(p: VlcPlayer) {
        val m = meta ?: return
        val r = resolved ?: return
        if (m.id in audioChecked || r.isLocal || r.audioOnly) return
        if (r.pieces.none { it is MediaPiece.Remote && it.isAudio }) return
        if (playStartedAt == 0L || System.currentTimeMillis() - playStartedAt < 6_000) return
        val tracks = p.audioTrackCount()
        if (tracks < 0) return
        audioChecked += m.id
        if (tracks > 0) return
        Log.w("Player", "vídeo ${m.id} tocando sem faixa de áudio: tentando o áudio em M4A")
        AudioChoice.preferAac += m.id
        val details = PlaybackRegistry.details(m.id) ?: return
        val position = p.currentPosition
        scope.launch {
            val fresh = runCatching { MediaResolver.resolve(details.info, r.height.takeIf { it > 0 } ?: Settings.preferredQuality(), r.audioOnly, auto = r.auto) }.getOrNull()
                ?: return@launch
            PlaybackRegistry.putResolved(fresh)
            if (meta?.id == m.id) open(m, fresh, position)
        }
    }

    private fun loadSegments(url: String) {
        segmentsFor = url
        segments = emptyList()
        skipped.clear()
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching { SponsorBlock.segments(url, Settings.sponsorCategories.value) }.getOrDefault(emptyList())
            }
            if (segmentsFor == url) segments = found
        }
    }

    private fun checkSegments(p: VlcPlayer) {
        if (segments.isEmpty()) return
        val pos = p.currentPosition
        // Cada trecho é pulado uma vez; se a pessoa voltar nele, deixa assistir
        val segment = segments.firstOrNull { pos >= it.startMs && pos < it.endMs - 500 && it !in skipped } ?: return
        skipped += segment
        p.seekTo(segment.endMs)
        Toast.makeText(AppContext, "pulado: ${SponsorBlock.label(segment.category)}").show()
    }

    private fun checkSleepAndLimit(p: VlcPlayer) {
        val now = System.currentTimeMillis()
        Settings.addWatchedMs((now - lastTick).coerceIn(0, 5_000))
        lastTick = now

        val sleepAt = PlayerModes.sleepAt.value
        if (sleepAt in 1..now) {
            PlayerModes.setSleepTimer(0)
            p.pause()
            Toast.makeText(AppContext, "timer: boa noite").show()
            return
        }
        if (Settings.overDailyLimit()) {
            if (Settings.dailyLimitBlocks.value) {
                PlayerModes.setLimitReached(true)
                p.pause()
                Toast.makeText(AppContext, "limite diário atingido", Toast.LENGTH_LONG).show()
            } else if (!warnedLimit) {
                warnedLimit = true
                Toast.makeText(AppContext, "você passou do seu limite de hoje", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveProgress() {
        val p = vlc ?: return
        val url = meta?.id ?: return
        val duration = p.duration
        if (duration <= 0 || resolved?.durationSeconds == 0L && resolved?.pieces?.firstOrNull() is MediaPiece.Hls) return
        lastSave = System.currentTimeMillis()
        Library.saveProgressAsync(url, p.currentPosition, duration)
    }

    // ---------- Qualidade automática ----------

    private val autoStall = ArrayDeque<Long>()
    private var lastAutoCheck = 0L
    private var wasBuffering = false

    /**
     * Qualidade automática: se o vídeo travou várias vezes, desce uma qualidade; se a internet
     * está bem folgada e não travou por um tempo, sobe. Troca recarregando do mesmo ponto.
     */
    private fun checkAutoQuality(p: VlcPlayer) {
        val media = resolved ?: return
        if (!media.auto || media.audioOnly) return
        val now = System.currentTimeMillis()
        val buffering = p.state.value.buffering
        if (buffering && !wasBuffering) autoStall.addLast(now)
        wasBuffering = buffering
        while (autoStall.isNotEmpty() && now - autoStall.first() > 90_000) autoStall.removeFirst()
        if (now - lastAutoCheck < 20_000) return
        lastAutoCheck = now
        val details = PlaybackRegistry.details(meta?.id ?: return) ?: return
        val heights = media.availableHeights.filter { it <= Settings.preferredQuality() }.sorted()
        val index = heights.indexOf(media.height)
        if (index < 0) return
        val target = when {
            autoStall.size >= 2 && index > 0 -> heights[index - 1]
            autoStall.isEmpty() && index < heights.lastIndex -> {
                val bps = Bandwidth.bitsPerSecond() ?: return
                val nextH = heights[index + 1]
                if (bps > nextH * 2500L * 3) nextH else return
            }
            else -> return
        }
        autoStall.clear()
        scope.launch {
            val position = p.currentPosition
            val fresh = runCatching { MediaResolver.resolve(details.info, target, media.audioOnly, auto = false) }.getOrNull() ?: return@launch
            val auto = fresh.copy(auto = true)
            PlaybackRegistry.putResolved(auto)
            meta?.let { open(it, auto, position) }
        }
    }

    // ---------- Legendas ----------

    /** Resumo da última tradução (para o aviso na tela). */
    var lastTranslationInfo: String = ""
        private set

    /** Pode oferecer "traduzir para português" no vídeo atual? */
    fun canTranslate(): Boolean {
        val url = meta?.id ?: return false
        val r = PlaybackRegistry.resolved(url) ?: return false
        return !r.isLocal && _translation.value == null &&
            MediaResolver.translationSource(subtitleTracks(url)) != null
    }

    private val _translation = MutableStateFlow<ProgressiveTranslation?>(null)
    /** Legenda traduzida aos poucos e desenhada pelo app (null = desligada). */
    val translation: StateFlow<ProgressiveTranslation?> = _translation.asStateFlow()

    /** Liga a legenda em português traduzida aos poucos, a partir do trecho atual. */
    fun startTranslation(): Boolean {
        val url = meta?.id ?: return false
        val source = MediaResolver.translationSource(subtitleTracks(url)) ?: return false
        stopTranslation()
        _subtitle.value = null // não ficam duas legendas na tela
        val cache = File(AppDirs.cache, "subs/" + url.hashCode().toUInt().toString(16) + "-pt3.vtt")
        val t = ProgressiveTranslation(url, source.uri, source.language.substringBefore('-'), cache) { currentPositionMs() }
        _translation.value = t
        t.start(scope)
        refresh()
        return true
    }

    fun stopTranslation() {
        _translation.value?.cancel()
        _translation.value = null
    }

    /** null = desligar legendas. */
    fun selectSubtitle(option: SubtitleOption?) {
        stopTranslation()
        if (option == null) {
            _subtitle.value = null
            refresh()
            return
        }
        val track = subtitleTracks(meta?.id ?: return).getOrNull(option.groupIndex) ?: return
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                val base = track.uri.replace(Regex("&fmt=[^&#]*"), "") + "&fmt=vtt"
                SubtitleTranslator.download(base)
            }
            val cues = text?.let(SubtitleTranslator::parseVtt).orEmpty()
            if (cues.isEmpty()) {
                Toast.makeText(AppContext, "não foi possível carregar a legenda").show()
            } else {
                _subtitle.value = ActiveSubtitle(track.label, cues)
            }
            refresh()
        }
    }

    /** Legendas disponíveis do vídeo. */
    private fun subtitleTracks(url: String): List<MediaPiece.Subtitle> {
        val r = PlaybackRegistry.resolved(url)
        return r?.subtitles?.takeIf { it.isNotEmpty() }
            ?: PlaybackRegistry.details(url)?.let { MediaResolver.subtitlesOf(it.info) }
            ?: emptyList()
    }

    // ---------- Estado para a interface ----------

    private fun refresh() {
        val p = vlc
        val m = meta
        val media = resolved
        _translation.value?.let { if (it.videoUrl != m?.id) stopTranslation() }
        val active = _subtitle.value
        val subtitles = media?.let { subtitleTracks(it.videoUrl) }.orEmpty().mapIndexed { i, t ->
            SubtitleOption(t.label, t.language, selected = active?.label == t.label, groupIndex = i)
        }
        val vs = p?.state?.value
        _state.value = _state.value.copy(
            mediaId = m?.id,
            title = m?.title,
            channel = m?.channel,
            artwork = m?.artwork,
            isPlaying = vs?.playing == true,
            isBuffering = vs?.buffering == true,
            speed = p?.speed ?: 1f,
            // Automática: mostra a qualidade que está tocando agora
            height = if (media?.auto == true) p?.videoHeight()?.takeIf { it > 0 } ?: media.height else media?.height ?: 0,
            autoQuality = media?.auto == true,
            availableHeights = media?.availableHeights.orEmpty(),
            subtitles = subtitles,
            volume = p?.volume?.value ?: 100,
            muted = p?.isMuted == true,
            isLive = media?.pieces?.firstOrNull() is MediaPiece.Hls,
            audioOnly = media?.audioOnly == true,
        )
    }
}
