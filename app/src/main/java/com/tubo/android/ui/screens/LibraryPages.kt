package com.tubo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.NotificationsActive
import android.os.Build
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tubo.android.data.ChannelItem
import com.tubo.android.data.Library
import com.tubo.android.data.ListItem
import com.tubo.android.data.Settings
import com.tubo.android.data.VideoItem
import com.tubo.android.data.db.FeedVideo
import com.tubo.android.data.db.HistoryEntry
import com.tubo.android.data.db.LocalPlaylist
import com.tubo.android.data.db.PlaylistEntry
import com.tubo.android.ui.Screen
import com.tubo.android.ui.components.EmptyMessage
import com.tubo.android.ui.components.MetroProgress
import androidx.compose.ui.graphics.graphicsLayer
import com.tubo.android.ui.components.GroupAssignDialog
import com.tubo.android.ui.components.ImportDialog
import com.tubo.android.ui.components.MetroTitle
import com.tubo.android.ui.components.PagedItemList
import com.tubo.android.ui.components.TextInputDialog
import com.tubo.android.ui.components.VideoRow
import kotlinx.coroutines.launch

/** Linha de "chips" para escolher um grupo (null = todos). */
@Composable
private fun GroupChips(selected: Long?, onSelect: (Long?) -> Unit, extra: (@Composable () -> Unit)? = null) {
    val groups by Library.groups.collectAsState(initial = emptyList())
    if (groups.isEmpty() && extra == null) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chip("todos", selected == null) { onSelect(null) }
        groups.forEach { g -> Chip(g.name, selected == g.id) { onSelect(g.id) } }
        extra?.invoke()
    }
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onBackground,
        modifier = Modifier
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** "novidades": só vídeos dos canais inscritos, do mais novo para o mais antigo. */
@Composable
fun FeedPage(onOpenItem: (ListItem) -> Unit) {
    val liveFeed by Library.feed.collectAsState(initial = null)
    val subs by Library.subscriptions.collectAsState(initial = null)
    val members by Library.groupMembers.collectAsState(initial = emptyMap())
    val refreshing by Library.refreshing.collectAsState()
    // Durante a atualização a lista fica parada; os vídeos novos entram de uma vez no fim
    // (a não ser que a lista esteja vazia, como na primeira vez)
    var feed by remember { mutableStateOf(liveFeed) }
    LaunchedEffect(liveFeed, refreshing) {
        if (!refreshing || feed.isNullOrEmpty()) feed = liveFeed
    }
    val manualRefresh by Library.manualRefresh.collectAsState()
    val progress by Library.refreshProgress.collectAsState()
    val errors by Library.lastRefreshErrors.collectAsState()
    val scope = rememberCoroutineScope()
    var group by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) { Library.refreshFeedIfStale() }

    val words by Settings.feedBlockedWords.collectAsState()
    val minMinutes by Settings.feedMinMinutes.collectAsState()
    val items = remember(feed, group, members, subs, words, minMinutes) {
        val channels = group?.let { members[it].orEmpty() }
        val now = System.currentTimeMillis()
        val muted = subs.orEmpty().filter { it.mutedUntil > now }.map { it.url }.toSet()
        val blocked = Settings.blockedWords()
        feed.orEmpty()
            .asSequence()
            .filter { channels == null || it.channelUrl in channels }
            // Estreias ficam na aba "estreias" até a hora de irem ao ar
            .filter { it.uploadedAt <= now + 5 * 60_000 }
            .filter { it.channelUrl !in muted }
            .filter { v -> blocked.none { v.title.lowercase().contains(it) } }
            .filter { minMinutes == 0 || it.isLive || it.durationSeconds <= 0 || it.durationSeconds >= minMinutes * 60L }
            .map(FeedVideo::toItem)
            .toList()
    }

    Column(Modifier.fillMaxSize()) {
        GroupChips(group, { group = it })
        if (refreshing && !manualRefresh && progress.second > 0) {
            Text(
                "atualizando… ${progress.first} de ${progress.second} canais",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        val pullState = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = manualRefresh,
            onRefresh = { scope.launch { Library.refreshFeed(manual = true) } },
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                // Pontinhos no estilo Metro no topo, no lugar da bolinha
                if (manualRefresh || pullState.distanceFraction > 0f) {
                    MetroProgress(
                        Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 4.dp)
                            .graphicsLayer { alpha = if (manualRefresh) 1f else pullState.distanceFraction.coerceIn(0f, 1f) },
                    )
                }
            },
        ) {
            when {
                subs == null || feed == null -> Box(Modifier.fillMaxSize())
                subs!!.isEmpty() -> EmptyMessage(
                    "sem inscrições ainda",
                    "Abra um canal e toque em \"inscrever-se\", ou importe suas inscrições do YouTube na aba inscrições.",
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
}

/** "inscrições": canais salvos no celular, grupos e importação. */
@Composable
fun SubscriptionsPage(onOpenItem: (ListItem) -> Unit) {
    val subs by Library.subscriptions.collectAsState(initial = null)
    val groups by Library.groups.collectAsState(initial = emptyList())
    val members by Library.groupMembers.collectAsState(initial = emptyMap())
    val scope = rememberCoroutineScope()
    var group by rememberSaveable { mutableStateOf<Long?>(null) }
    var importing by remember { mutableStateOf(false) }
    var assigning by remember { mutableStateOf<com.tubo.android.data.db.Subscription?>(null) }
    var editingGroup by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var muteMenuFor by remember { mutableStateOf<String?>(null) }
    var jumpOpen by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    val shown = remember(subs, group, members, query) {
        val channels = group?.let { members[it].orEmpty() }
        val q = normalize(query.trim())
        subs.orEmpty()
            .filter { channels == null || it.url in channels }
            // Busca pelo nome, sem diferenciar maiúsculas nem acentos
            .filter { q.isEmpty() || normalize(it.name).contains(q) }
    }
    // Canais agrupados pela primeira letra (sem acento); números e símbolos em "#"
    val letterGroups = remember(shown) {
        shown.sortedBy { normalize(it.name) }.groupBy { letterOf(it.name) }
            .toList().sortedBy { (l, _) -> if (l == "#") "{" else l }
    }

    Column(Modifier.fillMaxSize()) {
        GroupChips(group, { group = it }) {
            if (group != null) Chip("editar grupo", false) { editingGroup = true }
        }
        if (!subs.isNullOrEmpty()) {
            androidx.compose.material3.OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("buscar canal") },
                singleLine = true,
                shape = androidx.compose.ui.graphics.RectangleShape,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "limpar") }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TextButton(onClick = { importing = true }) { Text("importar do YouTube", color = MaterialTheme.colorScheme.primary) }
        }
        when {
            subs == null -> Box(Modifier.fillMaxSize())
            subs!!.isEmpty() -> EmptyMessage("nenhum canal", "As inscrições ficam salvas só no celular, sem conta Google.")
            else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (shown.isEmpty()) item {
                    if (query.isNotBlank()) EmptyMessage("nenhum canal com \"${query.trim()}\"")
                    else EmptyMessage("grupo vazio", "Toque e segure num canal para colocá-lo em grupos.")
                }
                letterGroups.forEach { (letter, channels) ->
                // Cabeçalho da letra (estilo Windows Phone): tocar abre a grade de letras
                item(key = "letra|$letter") { LetterHeader(letter) { jumpOpen = true } }
                items(channels, key = { it.url }) { sub ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onOpenItem(ChannelItem(sub.url, sub.name, sub.avatar, -1, -1)) },
                                onLongClick = { assigning = sub },
                            )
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
                        Column(Modifier.weight(1f)) {
                            Text(sub.name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val names = (groups.filter { members[it.id]?.contains(sub.url) == true }.map { it.name } +
                                listOfNotNull(if (sub.mutedUntil > System.currentTimeMillis()) "silenciado" else null))
                                .joinToString()
                            if (names.isNotEmpty()) {
                                Text(names, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        // Silenciar direto na lista, sem abrir o canal
                        val muted = sub.mutedUntil > System.currentTimeMillis()
                        Box {
                            IconButton(onClick = { muteMenuFor = sub.url }) {
                                Icon(
                                    if (muted) Icons.Filled.NotificationsOff
                                    else Icons.Filled.NotificationsNone,
                                    contentDescription = if (muted) "silenciado" else "silenciar",
                                    tint = if (muted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = muteMenuFor == sub.url,
                                onDismissRequest = { muteMenuFor = null },
                            ) {
                                val day = 24L * 60 * 60 * 1000
                                listOf("silenciar 1 dia" to day, "silenciar 1 semana" to 7 * day, "silenciar 1 mês" to 30 * day).forEach { (label, ms) ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = { muteMenuFor = null; scope.launch { Library.muteChannel(sub.url, ms) } },
                                    )
                                }
                                if (muted) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("reativar no feed") },
                                        onClick = { muteMenuFor = null; scope.launch { Library.muteChannel(sub.url, 0) } },
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }

    if (jumpOpen) {
        JumpListGrid(
            available = letterGroups.map { it.first }.toSet(),
            onDismiss = { jumpOpen = false },
        ) { letter ->
            jumpOpen = false
            // Posição do cabeçalho: cada grupo ocupa 1 (cabeçalho) + nº de canais
            var index = 0
            for ((l, list) in letterGroups) {
                if (l == letter) break
                index += 1 + list.size
            }
            scope.launch { listState.scrollToItem(index) }
        }
    }

    if (importing) ImportDialog(onDismiss = { importing = false })
    assigning?.let { s -> GroupAssignDialog(s.url, s.name, s.mutedUntil, onDismiss = { assigning = null }) }
    if (editingGroup) {
        val current = groups.firstOrNull { it.id == group }
        if (current == null) {
            editingGroup = false
        } else {
            GroupEditDialog(
                name = current.name,
                onDismiss = { editingGroup = false },
                onRename = { scope.launch { Library.renameGroup(current.id, it) }; editingGroup = false },
                onDelete = { scope.launch { Library.deleteGroup(current.id) }; group = null; editingGroup = false },
            )
        }
    }
}

@Composable
private fun GroupEditDialog(name: String, onDismiss: () -> Unit, onRename: (String) -> Unit, onDelete: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        TextInputDialog("renomear grupo", initial = name, onDismiss = onDismiss, onConfirm = onRename)
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = { Text("Apagar o grupo não cancela as inscrições.") },
        confirmButton = { TextButton(onClick = { renaming = true }) { Text("renomear") } },
        dismissButton = { TextButton(onClick = onDelete) { Text("apagar grupo") } },
    )
}

/** "biblioteca": assistir depois, playlists locais e histórico. */
@Composable
fun LibraryPage(onOpen: (Screen) -> Unit) {
    val playlists by Library.playlists.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }

    val history by Library.history.collectAsState(initial = emptyList())
    val downloads by com.tubo.android.download.Downloads.observeAll().collectAsState(initial = emptyList())
    val notes by Library.allNotes.collectAsState(initial = emptyList())
    val watchLater = playlists.firstOrNull { it.id == LocalPlaylist.WATCH_LATER_ID }

    LazyColumn(Modifier.fillMaxSize()) {
        // Blocos coloridos (Live Tiles), dois por linha
        item(key = "tiles") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.tubo.android.ui.components.MetroTile(
                        "assistir depois", Icons.Filled.WatchLater, watchLater?.count,
                        onClick = { onOpen(Screen.LocalPlaylist(LocalPlaylist.WATCH_LATER_ID)) },
                        modifier = Modifier.weight(1f),
                        image = watchLater?.thumbnail, imageCaption = "assistir depois", seed = 0,
                    )
                    com.tubo.android.ui.components.MetroTile(
                        "histórico", Icons.Filled.History, history.size,
                        onClick = { onOpen(Screen.History) }, modifier = Modifier.weight(1f),
                        image = history.firstOrNull()?.thumbnail, imageCaption = history.firstOrNull()?.title, seed = 1,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val lastDownload = downloads.firstOrNull { it.isDone }
                    com.tubo.android.ui.components.MetroTile(
                        "downloads", Icons.Filled.Download, downloads.count { it.isDone },
                        onClick = { onOpen(Screen.Downloads) }, modifier = Modifier.weight(1f),
                        image = lastDownload?.thumbnail, imageCaption = lastDownload?.title, seed = 2,
                    )
                    com.tubo.android.ui.components.MetroTile(
                        "notas", Icons.AutoMirrored.Filled.Notes, notes.size,
                        onClick = { onOpen(Screen.Notes) }, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        item(key = "playlists-title") {
            Text(
                "playlists",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            )
        }
        items(playlists.filter { it.id != LocalPlaylist.WATCH_LATER_ID }, key = { it.id }) { p ->
            val icon = if (p.id == LocalPlaylist.WATCH_LATER_ID) Icons.Filled.WatchLater else null
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(Screen.LocalPlaylist(p.id)) }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.width(120.dp).aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    if (p.thumbnail != null) {
                        AsyncImage(p.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                    } else if (icon != null) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimary)
                    }
                }
                Column {
                    Text(p.name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                    Text("${p.count} vídeos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Text(
                "+ nova playlist",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(16.dp),
            )
        }
        item {
            Text(
                "Dica: toque e segure em qualquer vídeo para salvar em \"assistir depois\" ou numa playlist.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    if (creating) {
        TextInputDialog("nova playlist", confirmLabel = "criar", onDismiss = { creating = false }) {
            creating = false
            scope.launch { Library.createPlaylist(it) }
        }
    }
}

@Composable
private fun LibraryTile(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimary)
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BackHeader(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "voltar", tint = MaterialTheme.colorScheme.onBackground)
        }
        MetroTitle("tubo", Modifier.weight(1f))
        actions()
    }
    Text(
        title.lowercase(),
        style = MaterialTheme.typography.displayMedium,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
fun LocalPlaylistScreen(id: Long, onBack: () -> Unit, onOpenItem: (ListItem) -> Unit) {
    val playlistFlow = remember(id) { Library.playlist(id) }
    val itemsFlow = remember(id) { Library.playlistItems(id) }
    val playlist by playlistFlow.collectAsState(initial = null)
    val items by itemsFlow.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val isWatchLater = id == LocalPlaylist.WATCH_LATER_ID

    Column(Modifier.fillMaxSize()) {
        BackHeader(playlist?.name ?: "", onBack) {
            if (!isWatchLater) {
                IconButton(onClick = { renaming = true }) { Icon(Icons.Filled.Edit, "renomear", tint = MaterialTheme.colorScheme.onBackground) }
            }
            IconButton(onClick = { deleting = true }) { Icon(Icons.Filled.Delete, "apagar", tint = MaterialTheme.colorScheme.onBackground) }
        }
        if (items.isEmpty()) {
            EmptyMessage("vazia", "Toque e segure num vídeo para adicionar aqui.")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(items, key = { it.url }) { e ->
                    Box { VideoRow(
                        e.toItem(),
                        onClick = { onOpenItem(e.toItem()) },
                        trailing = {
                            IconButton(onClick = { scope.launch { Library.removeFromPlaylist(id, e.url) } }) {
                                Icon(Icons.Filled.Close, "remover", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                    ) }
                }
            }
        }
    }

    if (renaming) {
        TextInputDialog("renomear playlist", initial = playlist?.name.orEmpty(), onDismiss = { renaming = false }) {
            renaming = false
            scope.launch { Library.renamePlaylist(id, it) }
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(if (isWatchLater) "esvaziar \"assistir depois\"?" else "apagar playlist?") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    scope.launch { Library.deletePlaylist(id) }
                    if (!isWatchLater) onBack()
                }) { Text(if (isWatchLater) "esvaziar" else "apagar") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("cancelar") } },
        )
    }
}

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpenItem: (ListItem) -> Unit) {
    val history by Library.history.collectAsState(initial = emptyList())
    val paused by Settings.pauseHistory.collectAsState()
    val scope = rememberCoroutineScope()
    var clearing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        BackHeader("histórico", onBack) {
            IconButton(onClick = { clearing = true }) { Icon(Icons.Filled.Delete, "apagar histórico", tint = MaterialTheme.colorScheme.onBackground) }
        }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (paused) "histórico pausado" else "salvo só no celular",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { Settings.setPauseHistory(!paused) }) {
                Text(if (paused) "retomar" else "pausar", color = MaterialTheme.colorScheme.primary)
            }
        }
        if (history.isEmpty()) {
            EmptyMessage("nada por aqui")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(history, key = { it.url }) { h ->
                    Box { VideoRow(
                        h.toItem(),
                        onClick = { onOpenItem(h.toItem()) },
                        trailing = {
                            IconButton(onClick = { scope.launch { Library.removeFromHistory(h.url) } }) {
                                Icon(Icons.Filled.Close, "remover", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                    ) }
                }
            }
        }
    }

    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("apagar todo o histórico?") },
            confirmButton = { TextButton(onClick = { clearing = false; scope.launch { Library.clearHistory() } }) { Text("apagar") } },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text("cancelar") } },
        )
    }
}

@Composable
fun NotesScreen(onBack: () -> Unit, onOpen: (Screen) -> Unit) {
    val notes by Library.allNotes.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        BackHeader("notas", onBack)
        if (notes.isEmpty()) {
            EmptyMessage("nenhuma nota", "Na página de um vídeo, abra a aba \"notas\" para anotar um trecho.")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                val grouped = notes.groupBy { it.videoUrl }
                grouped.forEach { (url, list) ->
                    item(key = "v|$url") {
                        Text(
                            list.first().videoTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().clickable { onOpen(Screen.Video(url)) }.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(list.sortedBy { it.positionMs }, key = { "n|" + it.id }) { note ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                com.tubo.android.ui.Format.duration(note.positionMs / 1000).ifEmpty { "0:00" },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(56.dp),
                            )
                            Text(note.text, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                            IconButton(onClick = { scope.launch { Library.deleteNote(note.id) } }) {
                                Icon(Icons.Filled.Close, "apagar", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadsScreen(onBack: () -> Unit, onOpen: (Screen) -> Unit) {
    val list by com.tubo.android.download.Downloads.observeAll().collectAsState(initial = emptyList())
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        BackHeader("downloads", onBack)
        val used = list.filter { it.isDone }.sumOf { it.totalBytes }
        if (used > 0) {
            Text(
                "ocupando ${"%.1f".format(used / 1_000_000_000.0)} GB",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (list.isEmpty()) {
            EmptyMessage("nenhum download", "Na página de um vídeo, toque em \"baixar\".")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.url }) { d ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = d.isDone) { onOpen(Screen.Video(d.url)) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.width(120.dp).aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            AsyncImage(d.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                        }
                        Column(Modifier.weight(1f)) {
                            Text(d.title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onBackground)
                            val status = when {
                                d.isDone -> (if (d.kind == "audio") "áudio" else "${d.height}p") + " · ${"%.0f".format(d.totalBytes / 1_000_000.0)} MB"
                                d.status == "failed" -> "falhou: ${d.error.orEmpty()}"
                                d.totalBytes > 0 -> "baixando ${d.downloadedBytes * 100 / d.totalBytes}%"
                                else -> "na fila"
                            }
                            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!d.isDone && d.status != "failed" && d.totalBytes > 0) {
                                androidx.compose.material3.LinearProgressIndicator(
                                    progress = { d.downloadedBytes.toFloat() / d.totalBytes },
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                )
                            }
                        }
                        IconButton(onClick = { scope.launch { com.tubo.android.download.Downloads.delete(context, d.url) } }) {
                            Icon(Icons.Filled.Close, "apagar", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

private fun FeedVideo.toItem() = VideoItem(
    url = url, title = title, thumbnail = thumbnail, channelName = channelName, channelUrl = channelUrl,
    durationSeconds = durationSeconds, viewCount = viewCount, uploadedText = uploadedText, isLive = isLive, isShort = isShort,
    // Títulos do feed já vêm originais (RSS); sem RSS, o oEmbed corrige na tela
    titleIsOriginal = false,
    isUpcoming = uploadedAt > System.currentTimeMillis(),
    premiereAt = if (uploadedAt > System.currentTimeMillis()) uploadedAt else 0,
)

/** "estreias": vídeos agendados dos canais seguidos, com sino para ser avisado. */
@Composable
fun PremieresPage() {
    val feed by Library.feed.collectAsState(initial = null)
    val reminders by com.tubo.android.data.PremiereReminders.reminders.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var pending by remember { mutableStateOf<Pair<VideoItem, Long>?>(null) }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val p = pending ?: return@rememberLauncherForActivityResult
        pending = null
        enableReminder(context, p.first, p.second, warnIfBlocked = !granted)
    }

    val now = System.currentTimeMillis()
    val upcoming = remember(feed) {
        feed.orEmpty().filter { it.uploadedAt > System.currentTimeMillis() }.sortedBy { it.uploadedAt }
    }
    // Avisos pedidos para estreias que não estão mais na lista do feed (ex.: canal saiu)
    val orphans = reminders.values.filter { r -> upcoming.none { it.url == r.url } && r.at > now }

    if (upcoming.isEmpty() && orphans.isEmpty()) {
        EmptyMessage("nenhuma estreia agendada", "Quando um canal que você segue agendar um vídeo, ele aparece aqui. Toque no sino para ser avisado quando for ao ar.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(upcoming, key = { "e|" + it.url }) { v ->
            val item = v.toItem()
            Box { PremiereRow(item, v.uploadedAt, v.url in reminders) { on ->
                if (!on) com.tubo.android.data.PremiereReminders.remove(context, v.url)
                else if (Build.VERSION.SDK_INT >= 33 && !com.tubo.android.data.PremiereReminders.canNotify(context)) {
                    pending = item to v.uploadedAt
                    permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else enableReminder(context, item, v.uploadedAt, warnIfBlocked = false)
            } }
        }
        items(orphans, key = { "o|" + it.url }) { r ->
            val item = VideoItem(r.url, r.title, r.thumbnail, r.channel, null, 0, -1, null, false, false, titleIsOriginal = true, isUpcoming = true, premiereAt = r.at)
            PremiereRow(item, r.at, true) { on -> if (!on) com.tubo.android.data.PremiereReminders.remove(context, r.url) }
        }
        item { Text(
            "O aviso chega quando o vídeo for ao ar. Se a estreia atrasar, o app confere de novo a cada 15 minutos.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        ) }
    }
}

private fun enableReminder(context: android.content.Context, item: VideoItem, at: Long, warnIfBlocked: Boolean) {
    val ok = com.tubo.android.data.PremiereReminders.add(context, item, at)
    val msg = when {
        !ok -> "não foi possível agendar o aviso"
        warnIfBlocked || !com.tubo.android.data.PremiereReminders.canNotify(context) ->
            "aviso agendado, mas as notificações do Tubo estão desligadas nos ajustes do Android"
        else -> "você será avisado quando estrear"
    }
    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
}

@Composable
private fun PremiereRow(item: VideoItem, at: Long, reminded: Boolean, onToggle: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            VideoRow(item, onClick = {
                android.widget.Toast.makeText(context, com.tubo.android.ui.Format.premiere(at), android.widget.Toast.LENGTH_SHORT).show()
            })
        }
        IconButton(onClick = { onToggle(!reminded) }, modifier = Modifier.padding(end = 8.dp)) {
            Icon(
                if (reminded) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsNone,
                contentDescription = if (reminded) "aviso ligado" else "me avise",
                tint = if (reminded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun PlaylistEntry.toItem() = VideoItem(
    url = url, title = title, thumbnail = thumbnail, channelName = channelName, channelUrl = null,
    durationSeconds = durationSeconds, viewCount = -1, uploadedText = null, isLive = false, isShort = false,
)

private fun HistoryEntry.toItem() = VideoItem(
    url = url, title = title, thumbnail = thumbnail, channelName = channelName, channelUrl = null,
    durationSeconds = durationSeconds, viewCount = -1, uploadedText = null, isLive = false, isShort = false,
)

/** Texto em minúsculas e sem acentos, para buscar "musica" e achar "Música". */
private fun normalize(text: String): String =
    java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

/** Primeira letra para a lista de letras: A–Z (sem acento) ou "#". */
private fun letterOf(name: String): String {
    val c = normalize(name.trim()).firstOrNull()?.uppercaseChar() ?: return "#"
    return if (c in 'A'..'Z') c.toString() else "#"
}

/** Quadradinho com a letra no começo de cada grupo, como no Windows Phone. */
@Composable
private fun LetterHeader(letter: String, onClick: () -> Unit) {
    Box(
        Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp).size(44.dp)
            .border(2.dp, MaterialTheme.colorScheme.primary).clickable(onClick = onClick),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            letter.lowercase(),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 5.dp, bottom = 0.dp),
        )
    }
}

/** Grade com todas as letras: as que têm canais em destaque; tocar pula para o grupo. */
@Composable
private fun JumpListGrid(available: Set<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val letters = ('A'..'Z').map { it.toString() } + "#"
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color(0xE6000000)).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                items(letters.size) { i ->
                    val l = letters[i]
                    val on = l in available
                    Box(
                        Modifier.aspectRatio(1f)
                            .background(if (on) MaterialTheme.colorScheme.primary else Color(0xFF2A2A2A))
                            .clickable(enabled = on) { onPick(l) },
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        Text(
                            l.lowercase(),
                            style = MaterialTheme.typography.headlineLarge,
                            color = if (on) Color.White else Color(0xFF666666),
                            modifier = Modifier.padding(start = 8.dp, bottom = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
