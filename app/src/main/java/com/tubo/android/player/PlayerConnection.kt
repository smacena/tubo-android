@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.tubo.android.data.Settings
import com.tubo.android.data.VideoDetails
import com.tubo.android.data.toVideoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
)

data class SubtitleOption(val label: String, val language: String?, val selected: Boolean, internal val groupIndex: Int)

/** Valor de "qualidade automática" na troca de qualidade. */
const val AUTO_QUALITY = 0

/** Liga a interface ao [PlaybackService] (mesmo processo) através de um MediaController. */
class PlayerConnection(context: Context) {

    private val appContext = context.applicationContext
    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
        override fun onPlayerError(error: PlaybackException) {
            // Sem internet: o serviço espera a conexão voltar e continua sozinho
            if (!com.tubo.android.net.Connectivity.isOnline(appContext)) {
                _state.value = _state.value.copy(error = "sem internet · o vídeo continua sozinho quando a conexão voltar")
                return
            }
            if (recoverFromError()) return
            val message = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "A conexão está ruim e o vídeo não carregou. Tente de novo."
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "O YouTube recusou o vídeo agora. Tente de novo em instantes."
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "Este celular não conseguiu tocar este formato. Tente outra qualidade."
                else -> "Não foi possível tocar este vídeo. Tente de novo."
            }
            _state.value = _state.value.copy(error = message)
        }
    }

    fun connect() {
        if (_controller.value != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            c.addListener(listener)
            _controller.value = c
            refresh()
        }, MoreExecutors.directExecutor())
    }

    fun release() {
        _controller.value?.run {
            removeListener(listener)
            release()
        }
        _controller.value = null
    }

    /** Começa a tocar um vídeo (busca os streams na qualidade padrão da rede atual). */
    suspend fun play(details: VideoDetails, startPositionMs: Long = 0) {
        if (Settings.overDailyLimit() && Settings.dailyLimitBlocks.value) {
            PlayerModes.setLimitReached(true)
            return
        }
        PlayerModes.setLimitReached(false)
        val podcast = PlayerModes.podcast.value
        val local = com.tubo.android.download.Downloads.completed(details.url)
        val resolved = local?.let(::localMedia)?.also(PlaybackRegistry::putResolved)
            ?: PlaybackRegistry.resolved(details.url)?.takeIf { it.audioOnly == podcast && !it.isLocal }
            ?: MediaResolver.resolve(details.info, Settings.preferredQuality(), audioOnly = podcast)
                .also(PlaybackRegistry::putResolved)
        currentChannel = details.channelUrl
        recoveries.remove(details.url)
        val c = _controller.value ?: return
        // Abriu outro vídeo por conta própria: o "anterior" da fila recomeça
        if (c.currentMediaItem?.mediaId != details.url) QueueNav.clear()
        val start = if (startPositionMs > 0 || details.isLive) startPositionMs
        else com.tubo.android.data.Library.resumePosition(details.url)
        _state.value = _state.value.copy(error = null)
        com.tubo.android.data.Library.recordHistory(details.toVideoItem())
        c.setMediaItem(mediaItemFor(details, resolved), start)
        c.setPlaybackSpeed(Settings.speedFor(details.channelUrl) ?: 1f)
        c.prepare()
        c.play()
    }

    /** Botões próximo/anterior na tela do vídeo: andam pela fila. */
    fun queueNext() = sendCommand(QueueNav.NEXT)
    fun queuePrevious() = sendCommand(QueueNav.PREVIOUS)

    private fun sendCommand(action: String) {
        _controller.value?.sendCustomCommand(
            androidx.media3.session.SessionCommand(action, android.os.Bundle.EMPTY),
            android.os.Bundle.EMPTY,
        )
    }

    /** Toca um download sem internet (quando não dá para buscar os detalhes do vídeo). */
    suspend fun playOffline(download: com.tubo.android.data.db.Download) {
        val c = _controller.value ?: return
        val resolved = localMedia(download).also(PlaybackRegistry::putResolved)
        val item = MediaItem.Builder()
            .setMediaId(download.url)
            .setUri(resolved.pieces.first().uri)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(download.title).setArtist(download.channelName)
                    .setArtworkUri(download.thumbnail?.let(Uri::parse)).setIsPlayable(true).build(),
            )
            .build()
        c.setMediaItem(item, com.tubo.android.data.Library.resumePosition(download.url))
        c.prepare()
        c.play()
    }

    private fun localMedia(d: com.tubo.android.data.db.Download) = ResolvedMedia(
        videoUrl = d.url,
        pieces = listOf(MediaPiece.Progressive(Uri.fromFile(java.io.File(d.filePath!!)).toString())),
        subtitles = emptyList(),
        height = d.height,
        availableHeights = emptyList(),
        durationSeconds = d.durationSeconds,
        audioOnly = d.kind == "audio",
        isLocal = true,
    )

    /** Liga/desliga o modo podcast (só áudio) no vídeo atual, mantendo a posição. */
    suspend fun setPodcast(details: VideoDetails?, on: Boolean) {
        PlayerModes.setPodcast(on)
        val c = _controller.value ?: return
        if (details == null || c.currentMediaItem?.mediaId != details.url) return
        val position = c.currentPosition
        val wasPlaying = c.playWhenReady
        val resolved = MediaResolver.resolve(details.info, Settings.preferredQuality(), audioOnly = on)
            .also(PlaybackRegistry::putResolved)
        c.setMediaItem(mediaItemFor(details, resolved), position)
        c.prepare()
        c.playWhenReady = wasPlaying
    }

    private var currentChannel: String? = null

    /** Troca a qualidade mantendo a posição. */
    /** [height] 0 = automática (até o máximo dos ajustes para a rede atual). */
    suspend fun changeQuality(details: VideoDetails, height: Int) {
        val c = _controller.value ?: return
        val position = c.currentPosition
        val wasPlaying = c.playWhenReady
        val resolved = if (height == AUTO_QUALITY) {
            MediaResolver.resolve(details.info, Settings.preferredQuality(), audioOnly = PlayerModes.podcast.value, auto = true)
        } else {
            MediaResolver.resolve(details.info, height, audioOnly = PlayerModes.podcast.value, auto = false)
        }
            .also(PlaybackRegistry::putResolved)
        c.setMediaItem(mediaItemFor(details, resolved), position)
        c.prepare()
        c.playWhenReady = wasPlaying
    }

    /** O vídeo precisa ser (re)carregado: é outro, ou o player parou por erro. */
    fun needsStart(url: String): Boolean {
        val c = _controller.value ?: return true
        return c.currentMediaItem?.mediaId != url || c.playerError != null || c.playbackState == Player.STATE_IDLE
    }

    fun setSpeed(speed: Float) {
        _controller.value?.setPlaybackSpeed(speed)
        Settings.rememberSpeed(currentChannel, speed)
    }

    fun togglePlay() {
        val c = _controller.value ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE || c.playerError != null) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            c.play()
        }
    }

    fun seekTo(positionMs: Long) {
        _controller.value?.seekTo(positionMs)
    }

    fun stop() {
        _controller.value?.run {
            stop()
            clearMediaItems()
        }
    }

    fun pause() {
        _controller.value?.pause()
    }

    /** Resumo da última tradução (para o aviso na tela). */
    var lastTranslationInfo: String = ""
        private set

    /** Pode oferecer "traduzir para português" no vídeo atual? */
    fun canTranslate(): Boolean {
        val url = _controller.value?.currentMediaItem?.mediaId ?: return false
        val r = PlaybackRegistry.resolved(url) ?: return false
        return !r.isLocal && _translation.value == null &&
            MediaResolver.translationSource(subtitleTracks(url)) != null
    }

    private val _translation = MutableStateFlow<ProgressiveTranslation?>(null)
    /** Legenda traduzida aos poucos e desenhada pelo app (null = desligada). */
    val translation: StateFlow<ProgressiveTranslation?> = _translation.asStateFlow()
    private val translationScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

    /** Liga a legenda em português traduzida aos poucos, a partir do trecho atual. */
    fun startTranslation(): Boolean {
        val c = _controller.value ?: return false
        val url = c.currentMediaItem?.mediaId ?: return false
        val source = MediaResolver.translationSource(subtitleTracks(url)) ?: return false
        stopTranslation()
        // Esconde a legenda do player para não ficar duas na tela
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        lastPositionMs = c.currentPosition // começa pelo trecho atual
        val cache = java.io.File(appContext.cacheDir, "subs/" + url.hashCode().toUInt().toString(16) + "-pt3.vtt")
        val t = ProgressiveTranslation(url, source.uri, source.language.substringBefore('-'), cache) {
            // Lido de outra thread: usa o último valor conhecido
            lastPositionMs
        }
        _translation.value = t
        t.start(translationScope)
        return true
    }

    fun stopTranslation() {
        _translation.value?.cancel()
        _translation.value = null
    }

    @Volatile private var lastPositionMs = 0L

    /** Atualizado pela interface a cada fração de segundo (posição do vídeo). */
    fun currentPositionMs(): Long = (_controller.value?.currentPosition ?: 0L).also { lastPositionMs = it }

    /** null = desligar legendas. */
    fun selectSubtitle(option: SubtitleOption?) {
        stopTranslation()
        val c = _controller.value ?: return
        val builder = c.trackSelectionParameters.buildUpon()
        if (option == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        } else {
            val group = c.currentTracks.groups.getOrNull(option.groupIndex) ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        }
        c.trackSelectionParameters = builder.build()
    }

    /** Quantas vezes cada vídeo já foi recuperado de erro (para não entrar em loop). */
    private val recoveries = mutableMapOf<String, Int>()
    private val recoveryScope = kotlinx.coroutines.MainScope()

    /**
     * Recupera de um erro na mesma posição:
     * 1ª vez: busca links novos no YouTube (eles expiram) e mantém as legendas;
     * 2ª vez: recarrega sem legendas (caso uma delas seja a culpada).
     */
    private fun recoverFromError(): Boolean {
        val c = _controller.value ?: return false
        val item = c.currentMediaItem ?: return false
        val url = item.mediaId
        val resolved = PlaybackRegistry.resolved(url) ?: return false
        if (resolved.isLocal) return false
        val attempt = (recoveries[url] ?: 0) + 1
        if (attempt > 2) return false
        recoveries[url] = attempt
        val position = c.currentPosition
        recoveryScope.launch {
            val fresh = if (attempt == 1) {
                runCatching {
                    val d = com.tubo.android.data.YouTubeRepository.video(url).also(PlaybackRegistry::putDetails)
                    MediaResolver.resolve(
                        d.info,
                        if (resolved.auto) Settings.preferredQuality() else resolved.height.takeIf { it > 0 } ?: Settings.preferredQuality(),
                        resolved.audioOnly,
                        auto = resolved.auto,
                    )
                        .let { r -> r.copy(subtitles = (resolved.subtitles.filter { it.uri.startsWith("file:") } + r.subtitles)) }
                }.getOrNull() ?: resolved
            } else {
                resolved.copy(subtitles = emptyList())
            }
            PlaybackRegistry.putResolved(fresh)
            val cc = _controller.value ?: return@launch
            if (cc.currentMediaItem?.mediaId != url) return@launch
            cc.setMediaItem(item.buildUpon().setUri(fresh.pieces.first().uri).build(), position)
            cc.prepare()
            cc.play()
        }
        return true
    }

    /** Legendas disponíveis do vídeo (mesmo que o player tenha recarregado sem elas). */
    private fun subtitleTracks(url: String): List<MediaPiece.Subtitle> {
        val r = PlaybackRegistry.resolved(url)
        return r?.subtitles?.takeIf { it.isNotEmpty() }
            ?: PlaybackRegistry.details(url)?.let { MediaResolver.subtitlesOf(it.info) }
            ?: emptyList()
    }

    /** Legenda a selecionar assim que aparecer nas faixas do player. */
    private var pendingSubtitleLabel: String? = null

    private fun refresh() {
        val c = _controller.value ?: return
        _translation.value?.let { if (it.videoUrl != c.currentMediaItem?.mediaId) stopTranslation() }
        pendingSubtitleLabel?.let { label ->
            val index = c.currentTracks.groups.indexOfFirst { g ->
                g.type == C.TRACK_TYPE_TEXT && g.length > 0 && g.getTrackFormat(0).label == label
            }
            if (index >= 0) {
                pendingSubtitleLabel = null
                val group = c.currentTracks.groups[index]
                c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                    .build()
            }
        }
        val item = c.currentMediaItem
        val resolved = item?.mediaId?.let(PlaybackRegistry::resolved)
        val subtitles = c.currentTracks.groups.mapIndexedNotNull { index, group ->
            if (group.type != C.TRACK_TYPE_TEXT || group.length == 0) return@mapIndexedNotNull null
            val format = group.getTrackFormat(0)
            SubtitleOption(
                label = format.label ?: format.language ?: "Legenda",
                language = format.language,
                selected = group.isSelected,
                groupIndex = index,
            )
        }
        _state.value = _state.value.copy(
            mediaId = item?.mediaId,
            title = item?.mediaMetadata?.title?.toString(),
            channel = item?.mediaMetadata?.artist?.toString(),
            artwork = item?.mediaMetadata?.artworkUri?.toString(),
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            speed = c.playbackParameters.speed,
            // Automática: mostra a qualidade que está tocando agora
            height = if (resolved?.auto == true) c.videoSize.height.takeIf { it > 0 } ?: resolved.height else resolved?.height ?: 0,
            autoQuality = resolved?.auto == true,
            availableHeights = resolved?.availableHeights.orEmpty(),
            subtitles = subtitles,
            // Voltou a tocar (ex.: a internet voltou): some o aviso de erro
            error = if (c.isPlaying) null else _state.value.error,
        )
    }

    private fun mediaItemFor(details: VideoDetails, resolved: ResolvedMedia): MediaItem =
        MediaItem.Builder()
            .setMediaId(details.url)
            .setUri(resolved.pieces.first().uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(details.title)
                    .setArtist(details.channelName)
                    .setArtworkUri(details.thumbnail?.let(Uri::parse))
                    .setIsPlayable(true)
                    .build(),
            )
            .build()
}
