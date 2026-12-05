package com.tubo.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.tubo.android.data.Settings
import kotlinx.coroutines.delay

/**
 * Bloco quadrado colorido no estilo "Live Tile" do Windows Phone:
 * ícone grande, nome embaixo à esquerda e um número (contador) no canto.
 * Com [image] e Live Tiles ligado nos ajustes, o bloco "vira" de tempos em tempos
 * mostrando a miniatura do último vídeo (cada bloco no seu tempo, por [seed]).
 */
@Composable
fun MetroTile(
    label: String,
    icon: ImageVector,
    count: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    image: String? = null,
    imageCaption: String? = null,
    seed: Int = 0,
) {
    val liveOn by Settings.liveTiles.collectAsState()
    var showImage by remember { mutableStateOf(false) }
    val rotation = remember { Animatable(0f) }

    LaunchedEffect(liveOn, image) {
        showImage = false
        rotation.snapTo(0f)
        if (!liveOn || image == null) return@LaunchedEffect
        delay(2_500L + seed * 1_700L) // blocos não viram todos juntos
        while (true) {
            // Meia volta, troca a face, termina a volta
            rotation.animateTo(90f, tween(260, easing = FastOutSlowInEasing))
            showImage = !showImage
            rotation.snapTo(-90f)
            rotation.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
            delay(if (showImage) 4_000L else 6_500L)
        }
    }

    Box(
        modifier
            .aspectRatio(1f)
            .metroTilt()
            .graphicsLayer {
                rotationX = rotation.value
                cameraDistance = 14f * density
            }
            .background(color)
            .clickable(onClick = onClick),
    ) {
        if (showImage && image != null) {
            AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xCC000000)),
                ),
            )
            Text(
                imageCaption ?: label,
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(8.dp),
            )
        } else {
            Icon(icon, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(44.dp))
            if (count != null && count > 0) {
                Text(
                    if (count > 999) "999+" else count.toString(),
                    color = Color.White,
                    fontSize = 28.sp,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                )
            }
            Text(
                label,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
            )
        }
    }
}
