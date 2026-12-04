package com.tubo.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tubo.android.cast.CastController
import com.tubo.android.ui.Format

/** Lista de TVs na rede (Chromecast e Smart TV) para escolher onde transmitir. */
@Composable
fun CastDialog(onDismiss: () -> Unit, onSelect: (CastController.Target) -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        CastController.startDiscovery(context)
        onDispose { CastController.stopDiscovery() }
    }
    val devices by CastController.devices.collectAsState()
    val scanning by CastController.scanning.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("transmitir para") },
        text = {
            Column {
                if (devices.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (scanning) MetroProgress(Modifier.width(48.dp))
                        Text(
                            if (scanning) "procurando TVs no Wi-Fi…" else "nenhuma TV encontrada. A TV e o celular precisam estar no mesmo Wi-Fi.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(devices, key = { it.kind + it.name }) { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onSelect(d) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(if (d is CastController.Target.Cast) Icons.Filled.Cast else Icons.Filled.Tv, null, tint = MaterialTheme.colorScheme.primary)
                            Column {
                                Text(d.name, color = MaterialTheme.colorScheme.onBackground)
                                Text(d.kind, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("fechar") } },
    )
}

/** Barra de controle enquanto transmite (no rodapé, em qualquer tela). */
@Composable
fun CastBar(onStop: (url: String, position: Long) -> Unit, modifier: Modifier = Modifier) {
    val state by CastController.state.collectAsState()
    val s = state ?: return
    val context = LocalContext.current
    // Fila: próximo (outro vídeo na fila) e anterior (vídeo de antes)
    val queue by com.tubo.android.data.Queue.items.collectAsState(initial = emptyList())
    val back by com.tubo.android.player.QueueNav.back.collectAsState()
    val hasNext = queue.any { it.url != s.videoUrl }
    val hasPrevious = back.isNotEmpty()
    var dragging by remember { mutableStateOf<Float?>(null) }
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary).padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Cast, null, tint = MaterialTheme.colorScheme.onPrimary)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(s.title, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    s.error ?: Format.joinDot(s.deviceName, s.quality, s.status),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 2,
                )
            }
            if (hasPrevious) IconButton(onClick = { CastController.queuePrevious(context) }) {
                Icon(Icons.Filled.SkipPrevious, "vídeo anterior da fila", tint = MaterialTheme.colorScheme.onPrimary)
            }
            IconButton(onClick = { CastController.seekBy(-30_000) }) {
                Icon(Icons.Filled.Replay30, "voltar 30 segundos", tint = MaterialTheme.colorScheme.onPrimary)
            }
            IconButton(onClick = CastController::togglePlay) {
                Icon(if (s.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (s.playing) "pausar" else "tocar", tint = MaterialTheme.colorScheme.onPrimary)
            }
            IconButton(onClick = { CastController.seekBy(30_000) }) {
                Icon(Icons.Filled.Forward30, "avançar 30 segundos", tint = MaterialTheme.colorScheme.onPrimary)
            }
            if (hasNext) IconButton(onClick = { CastController.queueNext(context) }) {
                Icon(Icons.Filled.SkipNext, "próximo vídeo da fila", tint = MaterialTheme.colorScheme.onPrimary)
            }
            IconButton(onClick = { val url = s.videoUrl; onStop(url, CastController.stop(context)) }) {
                Icon(Icons.Filled.Close, "parar transmissão", tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        if (s.durationMs > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pos = dragging ?: (s.positionMs.toFloat() / s.durationMs)
                Text(Format.duration((pos * s.durationMs / 1000).toLong()).ifEmpty { "0:00" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
                Slider(
                    value = pos.coerceIn(0f, 1f),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { CastController.seekTo((it * s.durationMs).toLong()) }; dragging = null },
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.onPrimary,
                        activeTrackColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text(Format.duration(s.durationMs / 1000), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}
