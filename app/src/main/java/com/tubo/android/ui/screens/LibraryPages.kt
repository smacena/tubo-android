package com.tubo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tubo.android.data.ChannelItem
import com.tubo.android.data.Library
import com.tubo.android.data.ListItem
import com.tubo.android.data.VideoItem
import com.tubo.android.data.db.FeedVideo
import com.tubo.android.ui.components.EmptyMessage
import com.tubo.android.ui.components.PagedItemList
import kotlinx.coroutines.launch

/** "novidades": só vídeos dos canais inscritos, do mais novo para o mais antigo. */
@Composable
fun FeedPage(onOpenItem: (ListItem) -> Unit) {
    val feed by Library.feed.collectAsState(initial = null)
    val subs by Library.subscriptions.collectAsState(initial = null)
    val refreshing by Library.refreshing.collectAsState()
    val errors by Library.lastRefreshErrors.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { Library.refreshFeedIfStale() }

    val items = remember(feed) { feed.orEmpty().map(FeedVideo::toItem) }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { scope.launch { Library.refreshFeed() } },
        modifier = Modifier.fillMaxSize(),
    ) {
        when {
            subs == null || feed == null -> Box(Modifier.fillMaxSize())
            subs!!.isEmpty() -> EmptyMessage(
                "sem inscrições ainda",
                "Abra um canal e toque em \"inscrever-se\". Os vídeos novos aparecem aqui, em ordem de data, sem algoritmo.",
            )
            items.isEmpty() && !refreshing -> EmptyMessage("nada novo", "Puxe para baixo para atualizar.")
            else -> PagedItemList(
                items = items,
                canLoadMore = false,
                loadingMore = false,
                onLoadMore = {},
                onClick = onOpenItem,
                header = if (errors > 0) {
                    {
                        item(key = "errors") {
                            Text(
                                "$errors canal(is) não puderam ser atualizados",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    }
                } else null,
            )
        }
    }
}

/** "inscrições": lista dos canais, salvos no celular. */
@Composable
fun SubscriptionsPage(onOpenItem: (ListItem) -> Unit) {
    val subs by Library.subscriptions.collectAsState(initial = null)
    when {
        subs == null -> Box(Modifier.fillMaxSize())
        subs!!.isEmpty() -> EmptyMessage("nenhum canal", "As inscrições ficam salvas só no celular, sem conta Google.")
        else -> LazyColumn(Modifier.fillMaxSize()) {
            items(subs!!, key = { it.url }) { sub ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenItem(ChannelItem(sub.url, sub.name, sub.avatar, -1, -1)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AsyncImage(
                        model = sub.avatar,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    Text(
                        sub.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun FeedVideo.toItem() = VideoItem(
    url = url,
    title = title,
    thumbnail = thumbnail,
    channelName = channelName,
    channelUrl = channelUrl,
    durationSeconds = durationSeconds,
    viewCount = viewCount,
    uploadedText = uploadedText,
    isLive = isLive,
    isShort = isShort,
)
