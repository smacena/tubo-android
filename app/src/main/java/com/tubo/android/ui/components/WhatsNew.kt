package com.tubo.android.ui.components

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.tubo.android.BuildConfig

/** Novidades desta versão: trocar o texto a cada versão que tiver algo a contar. */
private const val WHATS_NEW =
    "• Datas no padrão brasileiro na página do vídeo (16/11/2026 às 19:49)\n" +
    "• Datas abreviadas em inglês (\"1 yr ago\") agora em português\n" +
    "• Aba estreias com sino para ser avisado quando o vídeo for ao ar"

/** Janela de novidades: aparece uma única vez, ao abrir uma versão nova. */
@Composable
fun WhatsNewDialog() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("tubo", Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(prefs.getInt("last_seen_version", 0) < BuildConfig.VERSION_CODE) }
    if (!show) return
    fun close() {
        prefs.edit().putInt("last_seen_version", BuildConfig.VERSION_CODE).apply()
        show = false
    }
    AlertDialog(
        onDismissRequest = ::close,
        title = { Text("novidades da ${BuildConfig.VERSION_NAME}") },
        text = { Text(WHATS_NEW) },
        confirmButton = { TextButton(onClick = ::close) { Text("ok") } },
    )
}
