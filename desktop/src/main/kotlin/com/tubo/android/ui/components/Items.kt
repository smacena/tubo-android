package com.tubo.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tubo.android.data.ChannelItem
import com.tubo.android.data.DeArrow
import com.tubo.android.data.Library
import com.tubo.android.data.Settings
import com.tubo.android.data.ListItem
import com.tubo.android.data.PlaylistItem
import com.tubo.android.data.VideoItem
import com.tubo.android.ui.Format

@Composable
fun ListItemRow(item: ListItem, onClick: (ListItem) -> Unit) {
    when (item) {
        is VideoItem -> VideoRow(item, onClick = { onClick(item) })
        is ChannelItem -> ChannelRow(item) { onClick(item) }
        is PlaylistItem -> PlaylistRow(item) { onClick(item) }
    }
}

@Composable
fun VideoRow(item: VideoItem, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val menu = LocalContextMenu.current
    // Guarda a posição sem ser "estado": antes, cada quadro de animação/rolagem redesenhava a lista toda
    val coords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val branding = rememberBranding(item.url)
    // Título original (o YouTube traduz títulos nas listas); depois o da comunidade, se for do mesmo idioma
    val original = rememberOriginalTitle(item)
    val title = branding?.title?.takeIf { DeArrow.sameLanguage(original, it) } ?: original
    val thumbnail = branding?.thumbnail ?: item.thumbnail
    Row(
        Modifier
            .fillMaxWidth()
            .metroTilt(maxDegrees = 2f)
            .onGloballyPositioned { coords[0] = it }
            .onRightClick {
                val c = coords[0]
                menu(item, if (c != null && c.isAttached) c.boundsInRoot() else androidx.compose.ui.geometry.Rect.Zero)
            }
            .combinedClickable(onClick = onClick, onLongClick = {
                val c = coords[0]
                menu(item, if (c != null && c.isAttached) c.boundsInRoot() else androidx.compose.ui.geometry.Rect.Zero)
            })
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(160.dp).aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(
                model = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            val progress = Library.progressFractions.collectAsState().value[item.url]
            if (progress != null && progress > 0.02f) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF)))
                Box(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            val badge = when {
                item.isUpcoming -> "ESTREIA"
                item.isLive -> "AO VIVO"
                item.isShort -> "SHORTS"
                else -> Format.duration(item.durationSeconds)
            }
            if (badge.isNotEmpty()) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 3.dp)
                        .background(
                            when {
                                item.isUpcoming -> MaterialTheme.colorScheme.primary
                                item.isLive -> Color(0xFFE51400)
                                else -> Color(0xCC000000)
                            },
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                Format.joinDot(item.channelName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                if (item.isUpcoming && item.premiereAt > 0) Format.premiere(item.premiereAt)
                else Format.joinDot(Format.views(item.viewCount), Format.ago(item.uploadedText)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        trailing?.invoke()
    }
}

/** Título original do vídeo (busca no oEmbed se a lista veio traduzida). */
@Composable
fun rememberOriginalTitle(item: VideoItem): String {
    if (item.titleIsOriginal || item.isUpcoming) return item.title
    val fetched by produceState(com.tubo.android.data.OriginalTitles.cached(item.url), item.url) {
        if (value == null) value = com.tubo.android.data.OriginalTitles.get(item.url)
    }
    return fetched ?: item.title
}

/** Título/miniatura do DeArrow para um vídeo (null enquanto carrega ou se desligado). */
@Composable
fun rememberBranding(url: String): DeArrow.Branding? {
    val titlesOn by Settings.dearrowTitles.collectAsState()
    val thumbsOn by Settings.dearrowThumbs.collectAsState()
    if (!titlesOn && !thumbsOn) return null
    val branding by produceState(DeArrow.cached(url), url) {
        if (value == null) value = runCatching { DeArrow.branding(url) }.getOrNull()
    }
    return branding?.let { DeArrow.Branding(it.title.takeIf { titlesOn }, it.thumbnail.takeIf { thumbsOn }) }
}

@Composable
fun ChannelRow(item: ChannelItem, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AsyncImage(
            model = item.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                Format.joinDot(
                    Format.subscribers(item.subscriberCount),
                    if (item.videoCount > 0) "${Format.compact(item.videoCount)} vídeos" else null,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun PlaylistRow(item: PlaylistItem, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(160.dp).aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(
                model = item.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(56.dp)
                    .aspectRatio(56f / 90f)
                    .background(Color(0xCC000000)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (item.videoCount >= 0) Format.compact(item.videoCount) else "∞",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(
                Format.joinDot("playlist", item.channelName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * Lista com carregamento automático da próxima página ao chegar perto do fim.
 * [header] entra antes dos itens.
 */
@Composable
fun PagedItemList(
    items: List<ListItem>,
    canLoadMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    onClick: (ListItem) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(bottom = 16.dp),
    header: (LazyListScope.() -> Unit)? = null,
) {
    val nearEnd by remember(state) {
        derivedStateOf {
            val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= state.layoutInfo.totalItemsCount - 5
        }
    }
    LaunchedEffect(state, canLoadMore, items.size) {
        snapshotFlow { nearEnd }.collect { if (it && canLoadMore) onLoadMore() }
    }
    val hideShorts by Settings.hideShorts.collectAsState()
    val shown = if (hideShorts) items.filterNot { it is VideoItem && it.isShort } else items
    // Telas largas (tablet, dobrável aberto, celular deitado em tela dividida): mais de uma coluna
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
    val columns = listColumns(maxWidth)
    LazyColumn(modifier = Modifier.fillMaxSize(), state = state, contentPadding = contentPadding) {
        header?.invoke(this)
        if (columns == 1) {
            itemsIndexed(shown, key = { index, item -> "$index|${item.url}" }) { index, item ->
                ListItemRow(item, onClick)
            }
        } else {
            val rows = shown.chunked(columns)
            itemsIndexed(rows, key = { index, row -> "$index|${row.first().url}" }) { _, row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { item -> Box(Modifier.weight(1f)) { ListItemRow(item, onClick) } }
                    repeat(columns - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (loadingMore) {
            item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    MetroProgress()
                }
            }
        }
    }
    }
}

/** Quantas colunas de vídeos cabem na largura (1 no celular em pé). */
fun listColumns(width: androidx.compose.ui.unit.Dp): Int = (width.value / 420f).toInt().coerceIn(1, 4)
