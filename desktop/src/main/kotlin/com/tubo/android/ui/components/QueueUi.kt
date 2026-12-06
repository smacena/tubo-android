package com.tubo.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tubo.android.data.Queue
import com.tubo.android.data.Settings
import com.tubo.android.ui.Format
import kotlinx.coroutines.launch

/** Lista da fila "a seguir": tocar agora, reordenar, tirar e limpar. */
@Composable
fun QueueDialog(currentUrl: String?, onDismiss: () -> Unit, onPlay: (String) -> Unit) {
    val items by Queue.items.collectAsState(initial = emptyList())
    val autoplay by Settings.queueAutoplay.collectAsState()
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("a seguir (${items.size})") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("tocar o próximo sozinho", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = autoplay,
                        onCheckedChange = Settings::setQueueAutoplay,
                        colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                    )
                }
                if (items.isEmpty()) {
                    Text(
                        "A fila está vazia. Clique com o botão direito em qualquer vídeo e escolha \"adicionar à fila\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    itemsIndexed(items, key = { _, e -> e.url }) { i, e ->
                        val playing = e.url == currentUrl
                        Row(
                            Modifier.fillMaxWidth().clickable { onPlay(e.url) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(Modifier.width(72.dp).aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant)) {
                                AsyncImage(e.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    e.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    Format.joinDot(if (playing) "tocando" else null, e.channelName, Format.duration(e.durationSeconds)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Column {
                                IconButton(onClick = { scope.launch { Queue.move(e.url, -1) } }, enabled = i > 0) {
                                    Icon(Icons.Filled.KeyboardArrowUp, "subir")
                                }
                                IconButton(onClick = { scope.launch { Queue.move(e.url, 1) } }, enabled = i < items.lastIndex) {
                                    Icon(Icons.Filled.KeyboardArrowDown, "descer")
                                }
                            }
                            IconButton(onClick = { scope.launch { Queue.remove(e.url) } }) {
                                Icon(Icons.Filled.Close, "tirar da fila")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("fechar") } },
        dismissButton = if (items.isNotEmpty()) {
            { TextButton(onClick = { scope.launch { Queue.clear() } }) { Text("limpar fila") } }
        } else null,
    )
}
