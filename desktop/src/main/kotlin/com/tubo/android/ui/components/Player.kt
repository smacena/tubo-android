package com.tubo.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tubo.android.player.PlayerUiState
import com.tubo.android.player.VlcPlayer

private fun clock(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    val h = t / 3600
    val m = (t % 3600) / 60
    val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** A área de vídeo: desenha os quadros do VLC e põe os controles por cima. */
@Composable
fun VideoSurface(
    player: VlcPlayer?,
    showControls: Boolean,
    onFullscreenToggle: ((Boolean) -> Unit)?,
    fullscreen: Boolean = false,
    modifier: Modifier = Modifier,
    /** Há vídeo na fila depois do atual / antes dele: mostra os botões próximo/anterior. */
    hasNext: Boolean = false,
    hasPrevious: Boolean = false,
    onNext: () -> Unit = {},
    onPrevious: () -> Unit = {},
    /** Legenda desenhada por cima do vídeo (acima dos controles). */
    overlay: @Composable () -> Unit = {},
) {
    val frame by (player?.frame ?: remember { kotlinx.coroutines.flow.MutableStateFlow(null) }).collectAsState()
    val vstate by (player?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(com.tubo.android.player.VlcState()) }).collectAsState()
    val shownAt = remember { System.currentTimeMillis() }
    val safeToggle: ((Boolean) -> Unit)? = onFullscreenToggle?.let { f ->
        { on: Boolean -> if (System.currentTimeMillis() - shownAt > 800) f(on) } // ignora o 2º clique de um clique duplo
    }
    var controlsVisible by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableStateOf(System.currentTimeMillis()) }
    fun poke() { lastTouch = System.currentTimeMillis(); controlsVisible = true }

    // Esconde os controles depois de uns segundos tocando
    LaunchedEffect(lastTouch, vstate.playing, controlsVisible) {
        if (controlsVisible && vstate.playing) {
            kotlinx.coroutines.delay(3_000)
            controlsVisible = false
        }
    }

    Box(
        modifier
            .background(Color.Black)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Move || e.type == PointerEventType.Press) poke()
                    }
                }
            }
            .pointerInput(showControls) {
                detectTapGestures(
                    onTap = { player?.togglePause(); poke() }, // clicar no vídeo pausa/toca
                )
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val f = frame ?: return@Canvas
            val scale = minOf(size.width / f.visibleWidth, size.height / f.visibleHeight)
            val w = (f.visibleWidth * scale).toInt().coerceAtLeast(1)
            val h = (f.visibleHeight * scale).toInt().coerceAtLeast(1)
            drawImage(
                f.image,
                srcSize = IntSize(f.visibleWidth, f.visibleHeight),
                dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
                dstSize = IntSize(w, h),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
            )
        }
        if (vstate.buffering || (player != null && frame == null && !vstate.error && vstate.hasMedia)) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(40.dp), color = Color.White)
        }
        overlay()
        if (showControls && player != null && (controlsVisible || !vstate.playing)) {
            Controls(
                player, vstate.playing, safeToggle, fullscreen, hasNext, hasPrevious, onNext, onPrevious,
                Modifier,
            )
        }
    }
}

@Composable
private fun Controls(
    player: VlcPlayer,
    playing: Boolean,
    onFullscreenToggle: ((Boolean) -> Unit)?,
    fullscreen: Boolean,
    hasNext: Boolean,
    hasPrevious: Boolean,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    modifier: Modifier,
) {
    val pos by produceState(0L, player) {
        while (true) { value = player.currentPosition; kotlinx.coroutines.delay(250) }
    }
    val dur by produceState(0L, player) {
        while (true) { player.duration.takeIf { it > 0 }?.let { value = it }; kotlinx.coroutines.delay(500) }
    }
    val volume by player.volume.collectAsState()
    val isMuted by player.muted.collectAsState()
    var dragging by remember { mutableStateOf<Float?>(null) }
    val interaction = remember { MutableInteractionSource() }
    val shade = Modifier.background(Color(0x66000000), androidx.compose.foundation.shape.CircleShape)
    Box(modifier.fillMaxSize()) {
        // Centro do vídeo: anterior, voltar, tocar/pausar, avançar, próximo
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconButton(onClick = onPrevious, enabled = hasPrevious, modifier = shade.alpha(if (hasPrevious) 1f else 0.35f)) {
                Icon(Icons.Filled.SkipPrevious, "anterior", tint = Color.White)
            }
            IconButton(onClick = { player.seekTo(player.currentPosition - 10_000) }, modifier = shade) {
                Icon(Icons.Filled.Replay10, "voltar 10 segundos", tint = Color.White)
            }
            IconButton(onClick = { player.togglePause() }, modifier = shade.size(60.dp)) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "pausar" else "tocar", tint = Color.White, modifier = Modifier.size(40.dp))
            }
            IconButton(onClick = { player.seekTo(player.currentPosition + 10_000) }, modifier = shade) {
                Icon(Icons.Filled.Forward10, "avançar 10 segundos", tint = Color.White)
            }
            IconButton(onClick = onNext, enabled = hasNext, modifier = shade.alpha(if (hasNext) 1f else 0.35f)) {
                Icon(Icons.Filled.SkipNext, "próximo", tint = Color.White)
            }
        }
        // Base: barra de tempo, volume e tela cheia
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = if (fullscreen) 20.dp else 4.dp)
                .clickable(interaction, indication = null) {},
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(dragging?.let { (it * dur).toLong() } ?: pos), color = Color.White, style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { player.seekTo((it * dur).toLong()) }; dragging = null },
                    enabled = dur > 0,
                    modifier = Modifier.weight(1f).height(24.dp).padding(horizontal = 10.dp),
                )
                Text(if (dur > 0) clock(dur) else "ao vivo", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                IconButton(onClick = { player.setMuted(!player.isMuted) }) {
                    Icon(if (volume == 0 || isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "volume", tint = Color.White)
                }
                Slider(
                    value = volume / 200f, onValueChange = { player.setVolume((it * 200).toInt()) },
                    modifier = Modifier.width(96.dp).height(24.dp),
                )
                if (onFullscreenToggle != null) IconButton(onClick = { onFullscreenToggle(!fullscreen) }) {
                    Icon(if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "tela cheia", tint = Color.White)
                }
            }
        }
    }
}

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
