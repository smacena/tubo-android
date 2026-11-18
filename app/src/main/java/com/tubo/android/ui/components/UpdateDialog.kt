package com.tubo.android.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tubo.android.BuildConfig
import com.tubo.android.data.Updater
import kotlinx.coroutines.launch

/** Aparece quando há versão nova do app (ou enquanto ela baixa). */
@Composable
fun UpdateDialog() {
    val state by Updater.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    when (val s = state) {
        is Updater.State.Available -> AlertDialog(
            onDismissRequest = Updater::dismiss,
            title = { Text("nova versão: ${s.release.name}") },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    Text("Você tem a ${BuildConfig.VERSION_NAME}.", style = MaterialTheme.typography.bodySmall)
                    if (s.release.notes.isNotBlank()) {
                        Text(s.release.notes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { scope.launch { Updater.downloadAndInstall(context, s.release) } }) { Text("instalar") }
            },
            dismissButton = { TextButton(onClick = Updater::dismiss) { Text("depois") } },
        )
        is Updater.State.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("baixando atualização") },
            text = {
                LinearProgressIndicator(
                    progress = { s.progress },
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {},
        )
        is Updater.State.Installing -> AlertDialog(
            onDismissRequest = Updater::dismiss,
            title = { Text("instalando atualização") },
            text = { Text("O Tubo vai fechar e abrir na versão nova.") },
            confirmButton = { TextButton(onClick = Updater::dismiss) { Text("ok") } },
        )
        else -> {}
    }
}
