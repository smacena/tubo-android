package com.tubo.android.player

import android.content.Context
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.tubo.android.data.Library
import com.tubo.android.data.Settings
import com.tubo.android.data.SponsorBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Roda junto do player no serviço: pula trechos do SponsorBlock e salva até onde
 * cada vídeo foi assistido (para retomar depois).
 */
class PlaybackExtras(
    private val context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) : Player.Listener {

    private var segments: List<SponsorBlock.Segment> = emptyList()
    private var segmentsFor: String? = null
    private val skipped = mutableSetOf<SponsorBlock.Segment>()
    private var tickJob: Job? = null
    private var lastSave = 0L

    fun start() {
        player.addListener(this)
        onMediaItemTransition(player.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
    }

    fun stop() {
        networkWait?.cancel()
        com.tubo.android.net.PlaybackActivity.playing = false
        saveProgress()
        player.removeListener(this)
        tickJob?.cancel()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val url = mediaItem?.mediaId ?: return
        if (url == segmentsFor) return
        segmentsFor = url
        segments = emptyList()
        skipped.clear()
        scope.launch {
            val found = runCatching { SponsorBlock.segments(url, Settings.sponsorCategories.value) }
                .getOrDefault(emptyList())
            if (segmentsFor == url) segments = found
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        com.tubo.android.net.PlaybackActivity.playing = playWhenReady
    }

    private var networkWait: Job? = null

    /**
     * Internet caiu (túnel, elevador, troca de rede) e o que estava carregado acabou:
     * espera a conexão voltar e continua do mesmo ponto, sozinho.
     */
    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        if (com.tubo.android.net.Connectivity.isOnline(context)) return // outros erros: PlayerConnection cuida
        if (networkWait?.isActive == true) return
        val url = player.currentMediaItem?.mediaId ?: return
        val position = player.currentPosition
        networkWait = scope.launch {
            com.tubo.android.net.Connectivity.awaitNetwork(context)
            delay(1_500) // a rede nova costuma levar um instante para funcionar de verdade
            if (player.currentMediaItem?.mediaId != url) return@launch
            player.seekTo(position)
            player.prepare()
            player.play()
        }
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (state != Player.STATE_ENDED) return
        val finished = player.currentMediaItem?.mediaId ?: return
        saveProgress()
        scope.launch {
            // Assistido até o fim: sai da fila ("fecha a aba")
            runCatching { com.tubo.android.data.Queue.remove(finished) }
            if (com.tubo.android.data.Settings.queueAutoplay.value) playNextInQueue(finished)
        }
    }

    /** Botão "próximo" (fone/notificação): vai para o próximo da fila, se houver. */
    fun skipToNext(): Boolean {
        val current = player.currentMediaItem?.mediaId
        scope.launch {
            if (!playNextInQueue(current)) {
                // Fila vazia: avança 10 s, como antes
                player.seekTo((player.currentPosition + 10_000).coerceAtMost(player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
            }
        }
        return true
    }

    /** Vídeo que está tocando agora, para guardar no "anterior". */
    private fun currentEntry(): QueueNav.Entry? {
        val item = player.currentMediaItem ?: return null
        val details = PlaybackRegistry.details(item.mediaId)
        return QueueNav.Entry(
            url = item.mediaId,
            title = item.mediaMetadata.title?.toString() ?: details?.title ?: "",
            channelName = item.mediaMetadata.artist?.toString() ?: details?.channelName,
            channelUrl = details?.channelUrl,
            thumbnail = item.mediaMetadata.artworkUri?.toString() ?: details?.thumbnail,
            durationSeconds = details?.durationSeconds ?: (player.duration / 1000).coerceAtLeast(0),
        )
    }

    /** Troca o vídeo do player por outro (da fila ou o anterior), retomando de onde parou. */
    private suspend fun playEntry(url: String, title: String, channelName: String?, channelUrl: String?, thumbnail: String?) {
        PlaybackRegistry.ensureResolved(url)
        val start = com.tubo.android.data.Library.resumePosition(url)
        val item = androidx.media3.common.MediaItem.Builder()
            .setMediaId(url)
            .setUri(PlaybackRegistry.resolved(url)!!.pieces.first().uri)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(title).setArtist(channelName)
                    .setArtworkUri(thumbnail?.let(android.net.Uri::parse)).setIsPlayable(true).build(),
            )
            .build()
        PlayerModes.setAutoAdvanced(url)
        player.setMediaItem(item, start)
        player.setPlaybackSpeed(com.tubo.android.data.Settings.speedFor(channelUrl) ?: 1f)
        player.prepare()
        player.play()
    }

    /** Botão "próximo" na tela do vídeo: só a fila (não avança no tempo). */
    fun queueNext() {
        scope.launch { playNextInQueue(player.currentMediaItem?.mediaId) }
    }

    /**
     * Botão "anterior" na tela do vídeo: volta ao vídeo de antes na fila. O atual volta
     * para o começo da fila, para o "próximo" trazê-lo de novo.
     */
    fun queuePrevious() {
        scope.launch {
            val prev = QueueNav.pop() ?: return@launch
            currentEntry()?.let { cur ->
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
            saveProgress()
            runCatching { playEntry(prev.url, prev.title, prev.channelName, prev.channelUrl, prev.thumbnail) }
        }
    }

    /** Toca o próximo da fila; false se a fila estiver vazia ou não der para tocar. */
    private suspend fun playNextInQueue(currentUrl: String?): Boolean {
        val next = runCatching { com.tubo.android.data.Queue.next(currentUrl) }.getOrNull() ?: return false
        val leaving = currentEntry()
        return runCatching {
            saveProgress()
            playEntry(next.url, next.title, next.channelName, next.channelUrl, next.thumbnail)
            // O que estava tocando vira o "anterior"
            leaving?.takeIf { it.url != next.url }?.let(QueueNav::push)
            // ...e sai da fila, para o "próximo" seguinte não voltar nele
            if (currentUrl != null && currentUrl != next.url) runCatching { com.tubo.android.data.Queue.remove(currentUrl) }
            with(com.tubo.android.data.Queue) { com.tubo.android.data.Library.recordHistory(next.toVideoItem()) }
            true
        }.getOrElse {
            // Não deu para tocar este: tira da fila e tenta o seguinte
            com.tubo.android.data.Queue.remove(next.url)
            playNextInQueue(currentUrl)
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
            if (tickJob?.isActive != true) tickJob = scope.launch { tick() }
        } else {
            tickJob?.cancel()
            saveProgress()
        }
    }

    private var lastTick = 0L
    private var warnedLimit = false

    private suspend fun tick() {
        lastTick = System.currentTimeMillis()
        while (scope.isActive) {
            checkSegments()
            checkSleepAndLimit()
            val now = System.currentTimeMillis()
            if (now - lastSave > 5_000) saveProgress()
            delay(300)
        }
    }

    private fun checkSleepAndLimit() {
        val now = System.currentTimeMillis()
        Settings.addWatchedMs((now - lastTick).coerceIn(0, 5_000))
        lastTick = now

        val sleepAt = PlayerModes.sleepAt.value
        if (sleepAt in 1..now) {
            PlayerModes.setSleepTimer(0)
            player.pause()
            Toast.makeText(context, "timer: boa noite", Toast.LENGTH_SHORT).show()
            return
        }

        if (Settings.overDailyLimit()) {
            if (Settings.dailyLimitBlocks.value) {
                PlayerModes.setLimitReached(true)
                player.pause()
                Toast.makeText(context, "limite diário atingido", Toast.LENGTH_LONG).show()
            } else if (!warnedLimit) {
                warnedLimit = true
                Toast.makeText(context, "você passou do seu limite de hoje", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun checkSegments() {
        if (segments.isEmpty()) return
        val pos = player.currentPosition
        // Cada trecho é pulado uma vez; se a pessoa voltar nele, deixa assistir
        val segment = segments.firstOrNull { pos >= it.startMs && pos < it.endMs - 500 && it !in skipped } ?: return
        skipped += segment
        player.seekTo(segment.endMs)
        Toast.makeText(context, "pulado: ${SponsorBlock.label(segment.category)}", Toast.LENGTH_SHORT).show()
    }

    private fun saveProgress() {
        val url = player.currentMediaItem?.mediaId ?: return
        val duration = player.duration
        if (duration <= 0 || player.isCurrentMediaItemLive) return
        val position = player.currentPosition
        lastSave = System.currentTimeMillis()
        Library.saveProgressAsync(url, position, duration)
    }
}
