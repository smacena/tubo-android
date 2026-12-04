@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tubo.android.ui.components

import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.tubo.android.R
import com.tubo.android.player.PlayerUiState

/** A área de vídeo (PlayerView do Media3), com os controles padrão. */
@Composable
fun VideoSurface(
    player: Player?,
    showControls: Boolean,
    onFullscreenToggle: ((Boolean) -> Unit)?,
    fullscreen: Boolean = false,
    modifier: Modifier = Modifier,
    /** Há vídeo na fila depois do atual / antes dele: mostra os botões próximo/anterior. */
    hasNext: Boolean = false,
    hasPrevious: Boolean = false,
    onNext: () -> Unit = {},
    onPrevious: () -> Unit = {},
) {
    val nav = androidx.compose.runtime.rememberUpdatedState(QueueButtons(hasNext, hasPrevious, onNext, onPrevious))
    // Os botões do player chamam "próximo/anterior": aqui eles andam pela fila
    val wrapped = androidx.compose.runtime.remember(player) {
        player?.let { p ->
            object : androidx.media3.common.ForwardingPlayer(p) {
                override fun seekToNext() = nav.value.onNext()
                override fun seekToNextMediaItem() = nav.value.onNext()
                override fun seekToPrevious() = nav.value.onPrevious()
                override fun seekToPreviousMediaItem() = nav.value.onPrevious()
                override fun hasNextMediaItem() = nav.value.hasNext
                override fun hasPreviousMediaItem() = nav.value.hasPrevious
                override fun isCommandAvailable(command: Int): Boolean = when (command) {
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> nav.value.hasNext
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> nav.value.hasPrevious
                    else -> super.isCommandAvailable(command)
                }
                override fun getAvailableCommands(): Player.Commands {
                    val b = super.getAvailableCommands().buildUpon()
                        .removeAll(
                            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        )
                    if (nav.value.hasNext) b.addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    if (nav.value.hasPrevious) b.addAll(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    return b.build()
                }
            }
        }
    }
    AndroidView(
        modifier = modifier.background(Color.Black),
        factory = { context ->
            (LayoutInflater.from(context).inflate(R.layout.player_view, null) as PlayerView).apply {
                setShowSubtitleButton(true)
                setShowNextButton(false)
                setShowPreviousButton(false)
                controllerAutoShow = true
            }
        },
        update = { view ->
            view.player = wrapped
            // Próximo/anterior só aparecem quando há fila para onde ir
            view.setShowNextButton(hasNext)
            view.setShowPreviousButton(hasPrevious)
            view.useController = showControls
            // O ícone segue o estado real (a view é recriada ao entrar/sair da tela cheia)
            view.setFullscreenButtonState(fullscreen)
            if (onFullscreenToggle != null) {
                // Ignora o estado interno do botão: alterna a partir do estado do app
                view.setFullscreenButtonClickListener { onFullscreenToggle(!fullscreen) }
            } else {
                view.setFullscreenButtonClickListener(null)
            }
        },
        onRelease = { it.player = null },
    )
}

private class QueueButtons(val hasNext: Boolean, val hasPrevious: Boolean, val onNext: () -> Unit, val onPrevious: () -> Unit)

/** Barra pequena no rodapé enquanto algo toca e a pessoa navega por outras telas. */
@Composable
fun MiniPlayer(
    state: PlayerUiState,
    onOpen: () -> Unit,
    onTogglePlay: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onOpen),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.height(64.dp).aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.primary)) {
            AsyncImage(
                model = state.artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                state.title.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                state.channel.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onTogglePlay) {
            Icon(
                if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (state.isPlaying) "pausar" else "tocar",
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        IconButton(onClick = onClose, modifier = Modifier.padding(end = 4.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "fechar", tint = MaterialTheme.colorScheme.onBackground)
        }
    }
}
