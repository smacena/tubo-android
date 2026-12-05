package com.tubo.android.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import com.tubo.android.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tubo.android.data.Library
import com.tubo.android.data.Queue
import com.tubo.android.data.VideoItem
import com.tubo.android.data.db.LocalPlaylist
import kotlinx.coroutines.launch

/** Abre o menu de toque longo de um vídeo (com a posição dele na tela). Fornecido pelo AppRoot. */
val LocalContextMenu = compositionLocalOf<(VideoItem, Rect) -> Unit> { { _, _ -> } }

/**
 * Menu de toque longo do Windows Phone: a tela atrás "afasta" (o AppRoot diminui e apaga),
 * o vídeo escolhido fica em destaque no mesmo lugar e um menu claro aparece logo abaixo
 * (ou acima, se não couber).
 */
@Composable
fun MetroContextMenu(video: VideoItem, bounds: Rect, onDismiss: () -> Unit, onSaveToPlaylist: (VideoItem) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val queue by Queue.items.collectAsState(initial = emptyList())
    val watchLaterFlow = remember(video.url) { Library.playlistsContaining(video.url) }
    val containing by watchLaterFlow.collectAsState(initial = emptyList())
    val inQueue = queue.any { it.url == video.url }
    val inWatchLater = LocalPlaylist.WATCH_LATER_ID in containing
    var screen by remember { mutableStateOf(IntSize.Zero) }
    var menuHeight by remember { mutableStateOf(0) }
    val shown by animateFloatAsState(1f, tween(180), label = "menu")

    fun close(action: () -> Unit = {}) { action(); onDismiss() }

    Box(
        Modifier.fillMaxSize().onSizeChanged { screen = it }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
    ) {
        // O vídeo em destaque, no mesmo lugar da lista
        Box(
            Modifier.offset { IntOffset(bounds.left.toInt(), bounds.top.toInt()) }
                .width(with(density) { bounds.width.toDp() })
                .background(Color.Black)
                .graphicsLayer { scaleX = 1f + 0.02f * shown; scaleY = 1f + 0.02f * shown },
        ) {
            VideoRow(video, onClick = { close() })
        }
        // Menu claro abaixo do vídeo; se não couber, acima
        val below = bounds.bottom + menuHeight <= screen.height
        val y = if (below) bounds.bottom else (bounds.top - menuHeight).coerceAtLeast(0f)
        Column(
            Modifier.offset { IntOffset(0, y.toInt()) }.fillMaxWidth()
                .onSizeChanged { menuHeight = it.height }
                .graphicsLayer { alpha = shown; translationY = (1f - shown) * (if (below) -20f else 20f) }
                .background(Color(0xFFE6E6E6))
                .padding(vertical = 6.dp),
        ) {
            MenuItem(if (inQueue) "tirar da fila" else "adicionar à fila") {
                close {
                    scope.launch {
                        if (inQueue) Queue.remove(video.url)
                        else {
                            val n = Queue.add(video)
                            com.tubo.android.platform.Toast.makeText(context, "na fila ($n)", com.tubo.android.platform.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            MenuItem(if (inWatchLater) "tirar de assistir depois" else "assistir depois") {
                close {
                    scope.launch {
                        if (inWatchLater) Library.removeFromPlaylist(LocalPlaylist.WATCH_LATER_ID, video.url)
                        else Library.addToPlaylist(LocalPlaylist.WATCH_LATER_ID, video)
                    }
                }
            }
            MenuItem("salvar em playlist…") { close { onSaveToPlaylist(video) } }
            video.channelUrl?.let { ch ->
                MenuItem("não recomendar este canal") {
                    close {
                        com.tubo.android.data.Discover.hideChannel(ch)
                        com.tubo.android.platform.Toast.makeText(context, "não vai mais aparecer em descobrir", com.tubo.android.platform.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Color.Black,
        style = androidx.compose.material3.MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Light),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
    )
}
