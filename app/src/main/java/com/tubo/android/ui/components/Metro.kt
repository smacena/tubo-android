package com.tubo.android.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Título grande e fino em minúsculas, como no topo dos apps do Windows Phone. */
@Composable
fun MetroTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.lowercase(),
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 19.sp),
        color = MaterialTheme.colorScheme.onBackground,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Cabeçalhos do Pivot: o selecionado em destaque, os outros apagados. */
@Composable
fun PivotHeaders(
    titles: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val offsets = remember(titles) { IntArray(titles.size) }
    // Como no Windows Phone, a faixa de títulos desliza e o selecionado vai para a esquerda
    androidx.compose.runtime.LaunchedEffect(selected) { scroll.animateScrollTo(offsets.getOrElse(selected) { 0 }) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(start = 12.dp, end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        titles.forEachIndexed { index, title ->
            val alpha by animateFloatAsState(if (index == selected) 1f else 0.4f, label = "pivot")
            val density = androidx.compose.ui.platform.LocalDensity.current
            Text(
                text = title.lowercase(),
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                modifier = Modifier
                    .onGloballyPositioned { offsets[index] = it.positionInParent().x.toInt() - with(density) { 12.dp.roundToPx() } }
                    .alpha(alpha)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(index) }
                    .padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun ErrorMessage(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "algo deu errado",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (onRetry != null) {
            TextButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
                Text("tentar de novo", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun EmptyMessage(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(24.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Mensagem curta de erro amigável. */
fun Throwable.friendlyMessage(): String {
    val name = this::class.java.simpleName
    return when {
        name.contains("UnknownHost") || name.contains("ConnectException") || name.contains("SocketTimeout") ->
            "Sem conexão com a internet."
        (localizedMessage ?: "").contains("Premieres in") || (localizedMessage ?: "").contains("LIVE_STREAM_OFFLINE") ->
            "Esta estreia ainda não começou. Veja a aba estreias para ser avisado."
        name.contains("ReCaptcha") -> "O YouTube pediu uma verificação. Tente de novo em alguns minutos."
        name.contains("AgeRestricted") -> "Vídeo com restrição de idade."
        name.contains("GeographicRestriction") -> "Vídeo indisponível no seu país."
        name.contains("Private") -> "Vídeo privado."
        name.contains("ContentNotAvailable") || name.contains("Unavailable") -> "Conteúdo indisponível."
        name.contains("Paid") || name.contains("Premium") -> "Conteúdo pago ou exclusivo para membros."
        else -> localizedMessage ?: name
    }
}
