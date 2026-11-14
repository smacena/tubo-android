@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

/**
 * Faz os botões "próximo/anterior" (fone, notificação, relógio) pularem no tempo:
 * ±30 s no modo podcast e ±10 s no modo normal, já que o app toca um vídeo por vez.
 */
class SkipForwardingPlayer(player: Player) : ForwardingPlayer(player) {

    private fun step() = if (PlayerModes.podcast.value) 30_000L else 10_000L

    private fun skip(forward: Boolean) {
        val pos = currentPosition
        val target = if (forward) pos + step() else pos - step()
        val max = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo(target.coerceIn(0, max))
    }

    override fun seekToNext() = skip(true)
    override fun seekToNextMediaItem() = skip(true)
    override fun seekToPrevious() = skip(false)
    override fun seekToPreviousMediaItem() = skip(false)

    override fun isCommandAvailable(command: Int): Boolean = when (command) {
        COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        -> !isCurrentMediaItemLive
        else -> super.isCommandAvailable(command)
    }

    override fun getAvailableCommands(): Player.Commands {
        val base = super.getAvailableCommands()
        if (isCurrentMediaItemLive) return base
        return base.buildUpon()
            .addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()
    }

    override fun hasNextMediaItem() = !isCurrentMediaItemLive
    override fun hasPreviousMediaItem() = !isCurrentMediaItemLive
}
