package com.tubo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tubo.android.data.ItemsPage
import com.tubo.android.data.ListItem
import com.tubo.android.data.SearchFilter
import com.tubo.android.data.YouTubeRepository
import com.tubo.android.ui.components.EmptyMessage
import com.tubo.android.ui.components.ErrorMessage
import com.tubo.android.ui.components.Loading
import com.tubo.android.ui.components.PagedItemList
import com.tubo.android.ui.components.PivotHeaders
import com.tubo.android.ui.components.friendlyMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page

/** Resultado de busca de uma aba (vídeos, canais ou playlists). */
class SearchTab {
    var query by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val items = mutableStateListOf<ListItem>()
    var next: Page? by mutableStateOf(null)
    var handle: YouTubeRepository.SearchHandle? = null
}

class SearchViewModel : ViewModel() {
    var text by mutableStateOf("")
    var submitted by mutableStateOf<String?>(null)
        private set
    val suggestions = mutableStateListOf<String>()
    val tabs = SearchFilter.entries.associateWith { SearchTab() }
    var date by mutableStateOf(com.tubo.android.data.SearchDate.ANY)
        private set

    fun changeDate(value: com.tubo.android.data.SearchDate) {
        if (value == date) return
        date = value
        ensureLoaded(SearchFilter.VIDEOS, force = true)
    }

    private var suggestionJob: Job? = null

    fun onTextChange(value: String) {
        text = value
        suggestionJob?.cancel()
        if (value.isBlank() || value == submitted) {
            suggestions.clear()
            return
        }
        suggestionJob = viewModelScope.launch {
            delay(250)
            val list = YouTubeRepository.suggestions(value)
            suggestions.clear()
            suggestions.addAll(list.take(8))
        }
    }

    fun submit(query: String = text) {
        val q = query.trim()
        if (q.isEmpty()) return
        text = q
        submitted = q
        com.tubo.android.data.SearchHistory.add(q)
        suggestionJob?.cancel()
        suggestions.clear()
    }

    /** Busca a aba se ela ainda não tem resultado para a busca atual. */
    fun ensureLoaded(filter: SearchFilter, force: Boolean = false) {
        val q = submitted ?: return
        val tab = tabs.getValue(filter)
        if (!force && tab.query == q && tab.error == null) return
        tab.query = q
        tab.loading = true
        tab.error = null
        tab.items.clear()
        tab.next = null
        viewModelScope.launch {
            val d = date
            runCatching { YouTubeRepository.search(q, filter, d) }
                .onSuccess { (handle, page) ->
                    if (tab.query != q || (filter == SearchFilter.VIDEOS && date != d)) return@onSuccess
                    tab.handle = handle
                    tab.apply(page)
                }
                .onFailure { if (tab.query == q) tab.error = it.friendlyMessage() }
            tab.loading = false
        }
    }

    fun loadMore(filter: SearchFilter) {
        val tab = tabs.getValue(filter)
        val handle = tab.handle ?: return
        val page = tab.next ?: return
        if (tab.loadingMore) return
        tab.loadingMore = true
        viewModelScope.launch {
            runCatching { YouTubeRepository.searchMore(handle, page) }
                .onSuccess { tab.apply(it) }
                .onFailure { tab.next = null }
            tab.loadingMore = false
        }
    }

    private fun SearchTab.apply(page: ItemsPage<ListItem>) {
        items.addAll(page.items)
        next = page.next
    }
}

@Composable
fun HomeScreen(
    onOpenItem: (ListItem) -> Unit,
    onOpenSettings: () -> Unit,
    onOpen: (com.tubo.android.ui.Screen) -> Unit,
    onOpenLink: (String) -> Boolean,
) {
    val discoverOn by com.tubo.android.data.Settings.discoverEnabled.collectAsState()
    val tabOrder by com.tubo.android.data.Settings.tabOrder.collectAsState()
    val hiddenTabs by com.tubo.android.data.Settings.hiddenTabs.collectAsState()
    val pages = remember(tabOrder, hiddenTabs, discoverOn) {
        tabOrder.filter { it !in hiddenTabs && (it != "descobrir" || discoverOn) }
    }
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    // Setas ← e → do teclado trocam de aba
    LaunchedEffect(pages.size) {
        com.tubo.android.ui.HomeNav.moves.collect { d ->
            pager.animateScrollToPage((pager.currentPage + d).coerceIn(0, (pages.size - 1).coerceAtLeast(0)))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "tubo",
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 28.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp).weight(1f),
            )
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pages.indexOf("busca").coerceAtLeast(0)) } }) {
                Icon(Icons.Filled.Search, contentDescription = "buscar", tint = MaterialTheme.colorScheme.onBackground)
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "ajustes", tint = MaterialTheme.colorScheme.onBackground)
            }
        }
        PivotHeaders(
            titles = pages,
            selected = pager.currentPage,
            onSelect = { scope.launch { pager.animateScrollToPage(it) } },
        )
        // Todas as abas ficam montadas: arrastar não monta nenhuma no meio da animação
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = pages.size - 1) { page ->
            // Recorta cada aba: os blocos que giram (3D) não podem aparecer em cima da aba vizinha
            Box(Modifier.fillMaxSize().clipToBounds()) {
            when (pages[page]) {
                "novidades" -> FeedPage(onOpenItem)
                "estreias" -> PremieresPage()
                "descobrir" -> DiscoverPage(onOpenItem)
                "inscrições" -> SubscriptionsPage(onOpenItem)
                "biblioteca" -> LibraryPage(onOpen)
                else -> SearchPage(onOpenItem, onOpenLink)
            }
            }
        }
    }
}

@Composable
private fun SearchPage(onOpenItem: (ListItem) -> Unit, onOpenLink: (String) -> Boolean) {
    val vm: SearchViewModel = viewModel()
    val focus = LocalFocusManager.current
    var filter by rememberSaveable { mutableStateOf(SearchFilter.VIDEOS) }
    var searchFocused by remember { mutableStateOf(false) }
    // Mouse em cima da lista de buscas: ela não some quando o campo perde o foco no clique
    var overHistory by remember { mutableStateOf(false) }
    val history by com.tubo.android.data.SearchHistory.items.collectAsState()
    LaunchedEffect(vm.submitted, filter) { vm.ensureLoaded(filter) }

    fun doSubmit(query: String) {
        focus.clearFocus()
        // Colar um link do YouTube na busca abre direto o vídeo/canal/playlist
        if (onOpenLink(query.trim())) return
        vm.submit(query)
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = vm.text,
            onValueChange = vm::onTextChange,
            placeholder = { Text("buscar no YouTube ou colar um link") },
            singleLine = true,
            shape = RectangleShape,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (vm.text.isNotEmpty()) {
                    IconButton(onClick = { vm.onTextChange("") }) {
                        Icon(Icons.Filled.Clear, contentDescription = "limpar")
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { doSubmit(vm.text) }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .onFocusChanged { searchFocused = it.isFocused },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchFilter.entries.forEach { f ->
                val selected = f == filter
                Text(
                    f.label,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { filter = f }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            if (filter == SearchFilter.VIDEOS) {
                Spacer(Modifier.weight(1f))
                Box {
                    var open by remember { mutableStateOf(false) }
                    Text(
                        vm.date.label + " ▾",
                        color = if (vm.date != com.tubo.android.data.SearchDate.ANY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { open = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        com.tubo.android.data.SearchDate.entries.forEach { d ->
                            DropdownMenuItem(
                                text = { Text(d.label, color = if (d == vm.date) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                                onClick = { open = false; vm.changeDate(d) },
                            )
                        }
                    }
                }
            }
        }

        Box(Modifier.fillMaxSize().padding(top = 8.dp)) {
            val tab = vm.tabs.getValue(filter)
            when {
                vm.submitted == null -> EmptyMessage(
                    "o que vamos ver?",
                    "Busque um vídeo, canal ou playlist, ou compartilhe um link do YouTube com o Tubo.",
                )
                tab.loading -> Loading()
                tab.error != null -> ErrorMessage(tab.error!!, onRetry = { vm.ensureLoaded(filter, force = true) })
                tab.items.isEmpty() -> EmptyMessage("nada encontrado")
                else -> PagedItemList(
                    items = tab.items,
                    canLoadMore = tab.next != null,
                    loadingMore = tab.loadingMore,
                    onLoadMore = { vm.loadMore(filter) },
                    onClick = onOpenItem,
                )
            }

            // Buscas anteriores: todas com o campo vazio; as parecidas enquanto digita
            val pastSearches = when {
                !searchFocused && !overHistory -> emptyList()
                vm.text.isBlank() -> history.take(15)
                else -> remember(vm.text, history) { com.tubo.android.data.SearchHistory.matching(vm.text) }
            }
            // Sugestões por cima dos resultados enquanto digita
            if (vm.suggestions.isNotEmpty() || pastSearches.isNotEmpty()) {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        // No computador, clicar numa linha tiraria o foco do campo e a lista sumiria antes do clique
                        .focusProperties { canFocus = false }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    overHistory = e.type != androidx.compose.ui.input.pointer.PointerEventType.Exit
                                }
                            }
                        }
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    items(pastSearches, key = { "h|$it" }) { past ->
                        Row(
                            Modifier.fillMaxWidth().clickable { com.tubo.android.platform.Log.i("Historico", "clique na busca: $past"); doSubmit(past) }.padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                past,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                            )
                            IconButton(onClick = { com.tubo.android.platform.Log.i("Historico", "clique no X: $past"); com.tubo.android.data.SearchHistory.remove(past) }) {
                                Icon(Icons.Filled.Close, contentDescription = "tirar do histórico", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (vm.text.isBlank() && pastSearches.isNotEmpty()) {
                        item(key = "h|apagar") {
                            Text(
                                "apagar histórico de buscas",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().clickable { com.tubo.android.platform.Log.i("Historico", "clique em apagar tudo"); com.tubo.android.data.SearchHistory.clear() }.padding(16.dp),
                            )
                        }
                    }
                    items(vm.suggestions.filterNot { s -> pastSearches.any { it.equals(s, ignoreCase = true) } }) { s ->
                        DropdownMenuItem(
                            text = { Text(s, color = MaterialTheme.colorScheme.onBackground) },
                            onClick = { doSubmit(s) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
