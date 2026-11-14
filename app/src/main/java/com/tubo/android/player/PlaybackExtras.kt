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
