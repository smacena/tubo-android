package com.tubo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.tubo.android.data.ItemsPage
import com.tubo.android.data.ListItem
import com.tubo.android.data.YouTubeRepository
import com.tubo.android.ui.Format
import com.tubo.android.ui.components.EmptyMessage
import com.tubo.android.ui.components.ErrorMessage
import com.tubo.android.ui.components.Loading
import com.tubo.android.ui.components.MetroTitle
import com.tubo.android.ui.components.PagedItemList
import com.tubo.android.ui.components.SubscribeButton
import com.tubo.android.ui.components.friendlyMessage
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page

/** Base para telas que são "cabeçalho + lista paginada de vídeos". */
abstract class PagedListViewModel<H : Any> : ViewModel() {
    var header by mutableStateOf<H?>(null)
        protected set
    var error by mutableStateOf<String?>(null)
        protected set
    var loadingMore by mutableStateOf(false)
        private set
    val items = mutableStateListOf<ListItem>()
    var next by mutableStateOf<Page?>(null)
        private set

    protected abstract suspend fun fetchFirst(): Pair<H, ItemsPage<ListItem>>
    protected abstract suspend fun fetchMore(page: Page): ItemsPage<ListItem>

    fun load() {
        error = null
        viewModelScope.launch {
            runCatching { fetchFirst() }
                .onSuccess { (h, page) ->
                    items.clear()
                    items.addAll(page.items)
                    next = page.next
                    header = h
                }
                .onFailure { error = it.friendlyMessage() }
        }
    }

    fun loadMore() {
        val page = next ?: return
        if (loadingMore) return
        loadingMore = true
        viewModelScope.launch {
            runCatching { fetchMore(page) }
                .onSuccess {
                    items.addAll(it.items)
                    next = it.next
                }
                .onFailure { next = null }
            loadingMore = false
        }
    }
}

class ChannelViewModel(private val url: String) : PagedListViewModel<com.tubo.android.data.ChannelDetails>() {
    init { load() }

    override suspend fun fetchFirst() = YouTubeRepository.channel(url).let { it to it.videos }

    override suspend fun fetchMore(page: Page): ItemsPage<ListItem> {
        val tab = header?.videosTab ?: return ItemsPage(emptyList(), null)
        return YouTubeRepository.channelMore(tab, page)
    }
}

class PlaylistViewModel(private val url: String) : PagedListViewModel<com.tubo.android.data.PlaylistDetails>() {
    init { load() }

    override suspend fun fetchFirst() = YouTubeRepository.playlist(url).let { it to it.videos }

    override suspend fun fetchMore(page: Page) = YouTubeRepository.playlistMore(url, page)
}

@Composable
private fun BackBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "voltar", tint = MaterialTheme.colorScheme.onBackground)
        }
        MetroTitle(title, Modifier.weight(1f))
    }
}

@Composable
fun ChannelScreen(url: String, onBack: () -> Unit, onOpenItem: (ListItem) -> Unit) {
    val vm: ChannelViewModel = viewModel { ChannelViewModel(url) }
    val header = vm.header
    Column(Modifier.fillMaxSize()) {
        BackBar("canal", onBack)
        when {
            header == null && vm.error != null -> ErrorMessage(vm.error!!, onRetry = vm::load)
            header == null -> Loading()
            else -> PagedItemList(
                items = vm.items,
                canLoadMore = vm.next != null,
                loadingMore = vm.loadingMore,
                onLoadMore = vm::loadMore,
                onClick = onOpenItem,
                header = {
                    item(key = "header") {
                        Column {
                            if (header.banner != null) {
                                AsyncImage(
                                    model = header.banner,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(6f),
                                )
                            }
                            Row(
                                Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                AsyncImage(
                                    model = header.avatar,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                                )
                                Column {
                                    Text(
                                        header.name.lowercase(),
                                        style = MaterialTheme.typography.headlineLarge,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(Format.subscribers(header.subscriberCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    SubscribeButton(header.url, header.name, header.avatar, Modifier.padding(top = 8.dp))
                                }
                            }
                            Text(
                                "vídeos",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                            if (vm.items.isEmpty()) EmptyMessage("nenhum vídeo")
                        }
                    }
                },
            )
        }
    }
}

@Composable
fun PlaylistScreen(url: String, onBack: () -> Unit, onOpenItem: (ListItem) -> Unit) {
    val vm: PlaylistViewModel = viewModel { PlaylistViewModel(url) }
    val header = vm.header
    Column(Modifier.fillMaxSize()) {
        BackBar("playlist", onBack)
        when {
            header == null && vm.error != null -> ErrorMessage(vm.error!!, onRetry = vm::load)
            header == null -> Loading()
            else -> PagedItemList(
                items = vm.items,
                canLoadMore = vm.next != null,
                loadingMore = vm.loadingMore,
                onLoadMore = vm::loadMore,
                onClick = onOpenItem,
                header = {
                    item(key = "header") {
                        Column(Modifier.padding(16.dp)) {
                            Text(header.name.lowercase(), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
                            Text(
                                Format.joinDot(header.channelName, if (header.videoCount >= 0) "${header.videoCount} vídeos" else null),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                },
            )
        }
    }
}
