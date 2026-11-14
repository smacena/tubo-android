package com.tubo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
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
            runCatching { YouTubeRepository.search(q, filter) }
                .onSuccess { (handle, page) ->
                    if (tab.query != q) return@onSuccess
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
    onOpenLink: (String) -> Boolean,
) {
    val vm: SearchViewModel = viewModel()
    val pager = rememberPagerState { SearchFilter.entries.size }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    val currentFilter = SearchFilter.entries[pager.currentPage]
    LaunchedEffect(vm.submitted, currentFilter) { vm.ensureLoaded(currentFilter) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "tubo",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp).weight(1f),
            )
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "ajustes", tint = MaterialTheme.colorScheme.onBackground)
            }
        }

        fun doSubmit(query: String) {
            focus.clearFocus()
            // Colar um link do YouTube na busca abre direto o vídeo/canal/playlist
            if (onOpenLink(query.trim())) return
            vm.submit(query)
        }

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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                PivotHeaders(
                    titles = SearchFilter.entries.map { it.label },
                    selected = pager.currentPage,
                    onSelect = { scope.launch { pager.animateScrollToPage(it) } },
                )
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 0) { page ->
                    val filter = SearchFilter.entries[page]
                    val tab = vm.tabs.getValue(filter)
                    when {
                        vm.submitted == null -> EmptyMessage(
                            "o que vamos ver?",
                            "Sem anúncios, sem conta e sem algoritmo. Busque um vídeo, canal ou playlist — ou compartilhe um link do YouTube com o Tubo.",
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
                }
            }

            // Sugestões por cima dos resultados enquanto digita
            if (vm.suggestions.isNotEmpty()) {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    items(vm.suggestions) { s ->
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
