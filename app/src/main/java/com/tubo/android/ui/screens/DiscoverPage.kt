package com.tubo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tubo.android.data.ChannelItem
import com.tubo.android.data.Discover
import com.tubo.android.data.ListItem
import com.tubo.android.data.Settings
import com.tubo.android.data.VideoItem
import com.tubo.android.data.YouTubeRepository
import com.tubo.android.ui.components.EmptyMessage
import com.tubo.android.ui.components.ListItemRow
import com.tubo.android.ui.components.VideoRow
import com.tubo.android.ui.components.cascadeItem
import com.tubo.android.ui.components.friendlyMessage

private val TRENDING = listOf(
    "trending_music" to "música",
    "trending_gaming" to "jogos",
    "trending_movies_and_shows" to "trailers",
    "trending_podcasts_episodes" to "podcasts",
    "live" to "ao vivo",
)

/** "descobrir": recomendações feitas no celular a partir do que você assiste, sem conta. */
@Composable
fun DiscoverPage(onOpenItem: (ListItem) -> Unit) {
    val state by Discover.state.collectAsState()
    val hideShorts by Settings.hideShorts.collectAsState()
    var trendingKey by rememberSaveable { mutableStateOf(TRENDING.first().first) }
    val trending = remember { mutableStateMapOf<String, List<ListItem>>() }
    var trendingError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { Discover.refreshIfStale() }
    LaunchedEffect(trendingKey) {
        if (trending[trendingKey] == null) {
            trendingError = null
            runCatching { YouTubeRepository.trending(trendingKey) }
                .onSuccess { trending[trendingKey] = it }
                .onFailure { trendingError = it.friendlyMessage() }
        }
    }

    val pullState = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    val refreshing = state.loading && state.items.isNotEmpty()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = Discover::refresh,
        state = pullState,
        modifier = Modifier.fillMaxSize(),
        indicator = {
            if (refreshing || pullState.distanceFraction > 0f) {
                com.tubo.android.ui.components.MetroProgress(
                    Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "intro") {
                Text(
                    if (state.loading) state.progress
                    else "feito no seu celular a partir do que você assiste · sem conta",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (state.loading && state.items.isEmpty()) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        com.tubo.android.ui.components.MetroProgress()
                    }
                }
            } else if (state.noSeeds) {
                item(key = "empty") {
                    EmptyMessage("assista alguns vídeos", "As recomendações aparecem aqui, a partir do seu histórico. Enquanto isso, veja o que está em alta abaixo.")
                }
            }

            if (state.channels.isNotEmpty()) {
                item(key = "channels-title") { SectionTitle("canais para conhecer") }
                item(key = "channels") {
                    LazyRow(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.channels, key = { it.url }) { c ->
                            Column(
                                Modifier.width(84.dp).clickable { onOpenItem(ChannelItem(c.url, c.name, c.avatar, -1, -1)) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                AsyncImage(
                                    c.avatar, null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                                )
                                Text(
                                    c.name, style = MaterialTheme.typography.bodySmall, maxLines = 2, textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            val recs = state.items.filter { !(hideShorts && it.video.isShort) }
            if (recs.isNotEmpty()) {
                item(key = "recs-title") { SectionTitle("para você") }
                items(recs, key = { "r|" + it.video.url }) { r ->
                    Column(Modifier.cascadeItem(recs.indexOf(r))) {
                        VideoRow(r.video, onClick = { onOpenItem(r.video) })
                        if (r.reasons.isNotEmpty()) {
                            Text(
                                "porque você viu: " + r.reasons.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                            )
                        }
                    }
                }
            }

            item(key = "trending-title") { SectionTitle("em alta no Brasil") }
            item(key = "trending-chips") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TRENDING.forEach { (key, label) -> Chip(label, key == trendingKey) { trendingKey = key } }
                }
            }
            val list = trending[trendingKey]
            when {
                trendingError != null && list == null -> item(key = "t-err") {
                    Text(
                        "não foi possível carregar esta lista agora",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                list == null -> item(key = "t-loading") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        com.tubo.android.ui.components.MetroProgress()
                    }
                }
                else -> items(
                    list.filter { !(hideShorts && it is VideoItem && it.isShort) },
                    key = { "t|$trendingKey|" + it.url },
                ) { item -> ListItemRow(item, onOpenItem) }
            }
            item(key = "bottom") { Box(Modifier.padding(bottom = 24.dp)) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}
