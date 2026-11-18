package com.tubo.android.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tubo.android.data.Importer
import com.tubo.android.data.Library
import com.tubo.android.data.VideoItem
import com.tubo.android.data.db.LocalPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Abre o menu de um vídeo (assistir depois / salvar em playlist). Fornecido pelo AppRoot. */
val LocalVideoMenu = compositionLocalOf<(VideoItem) -> Unit> { {} }

@Composable
fun TextInputDialog(
    title: String,
    initial: String = "",
    confirmLabel: String = "ok",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, shape = RectangleShape, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = {
            TextButton(onClick = { if (text.isNotBlank()) onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("cancelar") } },
    )
}

/** "salvar": assistir depois + playlists locais, com caixinhas. */
@Composable
fun VideoMenuDialog(video: VideoItem, onDismiss: () -> Unit) {
    val playlists by Library.playlists.collectAsState(initial = emptyList())
    val inFlow = remember(video.url) { Library.playlistsContaining(video.url) }
    val containing by inFlow.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }

    val queue by com.tubo.android.data.Queue.items.collectAsState(initial = emptyList())
    val inQueue = queue.any { it.url == video.url }
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("salvar em") },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                item(key = "fila") {
                    Text(
                        if (inQueue) "✓ na fila a seguir (tocar para tirar)" else "+ adicionar à fila a seguir",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                if (inQueue) {
                                    com.tubo.android.data.Queue.remove(video.url)
                                } else {
                                    val n = com.tubo.android.data.Queue.add(video)
                                    android.widget.Toast.makeText(context, "na fila ($n)", android.widget.Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                }
                            }
                        }.padding(12.dp),
                    )
                }
                items(playlists, key = { it.id }) { p ->
                    val checked = p.id in containing
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                if (checked) Library.removeFromPlaylist(p.id, video.url) else Library.addToPlaylist(p.id, video)
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(p.name, color = MaterialTheme.colorScheme.onBackground)
                    }
                }
                item {
                    Text(
                        "+ nova playlist",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(12.dp),
                    )
                }
                video.channelUrl?.let { ch ->
                    item(key = "block") {
                        Text(
                            "não recomendar este canal",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().clickable {
                                com.tubo.android.data.Discover.hideChannel(ch)
                                android.widget.Toast.makeText(context, "não vai mais aparecer em descobrir", android.widget.Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }.padding(12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("pronto") } },
    )

    if (creating) {
        TextInputDialog("nova playlist", confirmLabel = "criar", onDismiss = { creating = false }) { name ->
            creating = false
            scope.launch { Library.addToPlaylist(Library.createPlaylist(name), video) }
        }
    }
}

/** Em quais grupos um canal está. */
@Composable
fun GroupAssignDialog(channelUrl: String, channelName: String, mutedUntil: Long = 0, onDismiss: () -> Unit) {
    val groups by Library.groups.collectAsState(initial = emptyList())
    val members by Library.groupMembers.collectAsState(initial = emptyMap())
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("grupos de $channelName") },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(groups, key = { it.id }) { g ->
                    val checked = members[g.id]?.contains(channelUrl) == true
                    Row(
                        Modifier.fillMaxWidth().clickable { scope.launch { Library.setInGroup(g.id, channelUrl, !checked) } },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(g.name, color = MaterialTheme.colorScheme.onBackground)
                    }
                }
                item {
                    Text(
                        "+ novo grupo",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(12.dp),
                    )
                }
                item {
                    val muted = mutedUntil > System.currentTimeMillis()
                    Column(Modifier.padding(top = 12.dp)) {
                        Text(
                            if (muted) "silenciado no feed até " + java.text.DateFormat.getDateInstance().format(java.util.Date(mutedUntil))
                            else "silenciar no feed (sem cancelar a inscrição)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row {
                            val day = 24L * 60 * 60 * 1000
                            listOf("1 dia" to day, "1 semana" to 7 * day, "1 mês" to 30 * day).forEach { (label, ms) ->
                                TextButton(onClick = { scope.launch { Library.muteChannel(channelUrl, ms) }; onDismiss() }) { Text(label) }
                            }
                            if (muted) TextButton(onClick = { scope.launch { Library.muteChannel(channelUrl, 0) }; onDismiss() }) { Text("reativar") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("pronto") } },
    )

    if (creating) {
        TextInputDialog("novo grupo", confirmLabel = "criar", onDismiss = { creating = false }) { name ->
            creating = false
            scope.launch { Library.setInGroup(Library.createGroup(name), channelUrl, true) }
        }
    }
}

/** Importar inscrições: arquivo do Google Takeout ou lista colada. */
@Composable
fun ImportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pasting by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }

    fun report(r: Importer.Result) {
        message = buildString {
            append("${r.added} canais adicionados")
            if (r.found > r.added + r.failed) append(" (${r.found - r.added - r.failed} já estavam inscritos)")
            if (r.failed > 0) append(". ${r.failed} não encontrados.")
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                }
                Importer.fromTakeoutCsv(text)
            }.onSuccess(::report).onFailure { message = "Não foi possível ler o arquivo: ${it.localizedMessage}" }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("importar inscrições") },
        text = {
            Column {
                when {
                    busy -> CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    message != null -> Text(message!!)
                    pasting -> OutlinedTextField(
                        pasted, { pasted = it },
                        placeholder = { Text("um canal por linha: link, @nome ou ID") },
                        shape = RectangleShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                    )
                    else -> {
                        Text(
                            "Google Takeout: em takeout.google.com, exporte só \"YouTube e YouTube Music\" → inscrições. " +
                                "No arquivo baixado, escolha subscriptions.csv.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { picker.launch(arrayOf("text/*", "application/*")) }) { Text("escolher subscriptions.csv") }
                        TextButton(onClick = { pasting = true }) { Text("colar uma lista de canais") }
                    }
                }
            }
        },
        confirmButton = {
            when {
                busy -> {}
                pasting && message == null -> TextButton(
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching { Importer.fromPastedList(pasted) }
                                .onSuccess(::report).onFailure { message = it.localizedMessage }
                            busy = false
                        }
                    },
                    enabled = pasted.isNotBlank(),
                ) { Text("importar") }
                else -> TextButton(onClick = onDismiss) { Text(if (message != null) "ok" else "fechar") }
            }
        },
    )
}

const val WATCH_LATER_ID = LocalPlaylist.WATCH_LATER_ID
