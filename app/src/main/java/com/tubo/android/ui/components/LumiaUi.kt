package com.tubo.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tubo.android.lumia.LumiaBridge

/**
 * Procura o Tubo do Lumia no Wi-Fi e chama [onChosen] com o escolhido
 * (direto, se só houver um).
 */
@Composable
fun LumiaPickerDialog(title: String, onDismiss: () -> Unit, onChosen: (LumiaBridge.Lumia) -> Unit) {
    val context = LocalContext.current
    var searching by remember { mutableStateOf(true) }
    var found by remember { mutableStateOf<List<LumiaBridge.Lumia>>(emptyList()) }
    LaunchedEffect(Unit) {
        found = LumiaBridge.discover(context)
        searching = false
        if (found.size == 1) onChosen(found.first())
    }
    if (found.size == 1) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                when {
                    searching -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.primary)
                        Text("procurando o Lumia no Wi-Fi…")
                    }
                    found.isEmpty() -> Text("Lumia não encontrado. Abra o Tubo no Lumia e confira se os dois estão no mesmo Wi-Fi.")
                    else -> found.forEach { l ->
                        Text(
                            l.name,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.fillMaxWidth().clickable { onChosen(l) }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("fechar") } },
    )
}
