package com.tubo.android.ui.components

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tubo.android.BuildConfig

/** O que mudou em cada versão. A primeira (versão null) é a atual. */
private data class Release(val version: String?, val items: List<String>)

/**
 * Histórico de versões. A cada versão nova: acrescentar uma entrada com version = null no
 * topo e trocar o null da anterior pelo número que ela recebeu.
 */
private val CHANGELOG = listOf(
    Release(
        null,
        listOf("Comentários: toque em \"respostas\" para ler as respostas embaixo do comentário"),
    ),
    Release(
        "0.1.47",
        listOf("Melhorias de performance"),
    ),
    Release(
        "0.1.46",
        listOf("Tela cheia: vídeos em pé (como Shorts) agora ficam em pé e ocupam a tela toda"),
    ),
    Release(
        "0.1.45",
        listOf(
            "Botões próximo e anterior no vídeo (também em tela cheia) e na barra de transmissão para a TV: andam pela fila. Aparecem quando há vídeo na fila para onde ir",
        ),
    ),
    Release(
        "0.1.44",
        listOf(
            "Histórico de buscas: toque no campo de busca para ver e repetir as anteriores",
            "Qualidade automática: ajusta conforme a sua internet, sem passar das qualidades máximas (ajustes ou botão de qualidade do vídeo)",
        ),
    ),
    Release(
        "0.1.43",
        listOf(
            "Tablets e celulares dobráveis: vídeo com relacionados ao lado e listas em colunas",
            "Em tela grande, girar não liga mais a tela cheia sozinho",
            "Ajustes: dica de bateria específica para a marca do seu celular",
        ),
    ),
    Release(
        "0.1.42",
        listOf(
            "Se a internet cair, o vídeo continua sozinho quando ela voltar",
            "Transmissão para a TV continua sozinha se o Wi-Fi cair e voltar",
            "A atualização automática espera você terminar de ver ou ouvir",
            "Mensagens de erro mais claras e em português",
        ),
    ),
    Release(
        "0.1.41",
        listOf(
            "Ajustes: escolha quais abas aparecem na tela inicial e em que ordem",
            "Transmissão para a TV mais confiável: funciona com os dados móveis ligados e tenta qualidades menores sozinha se a TV recusar",
            "Ajustes: registro da última transmissão, para enviar se der problema",
        ),
    ),
    Release(
        "0.1.40",
        listOf("Melhorias de performance"),
    ),
    Release(
        "0.1.39",
        listOf("Melhorias de performance"),
    ),
    Release(
        "0.1.37",
        listOf(
            "Novidades mais leves: voltar à aba não busca tudo de novo antes de 30 minutos, e a lista só muda quando chega vídeo novo",
            "Filtro de data na busca de vídeos: hoje, esta semana, este mês ou este ano",
            "Ajustes: escolha o país e o idioma informados ao YouTube",
            "Nome \"tubo\" maior no topo",
        ),
    ),
    Release(
        "0.1.36",
        listOf(
            "Troca de abas mais leve, sem travadas",
            "Efeito cascata agora aparece ao abrir cada aba",
        ),
    ),
    Release(
        "0.1.35",
        listOf(
            "Inscrições com lista de letras: toque numa letra para pular direto ao canal",
            "Blocos animados (Live Tiles) na biblioteca; dá para desligar nos ajustes",
            "Fonte no estilo do Windows Phone",
            "Listas entram em cascata ao abrir as telas",
            "Novo menu de toque longo no estilo Windows Phone",
            "Opção nos ajustes para os botões do vídeo numa barra de ícones redondos",
        ),
    ),
    Release(
        "0.1.34",
        listOf(
            "Descrição dos vídeos no idioma original (o YouTube estava traduzindo para o inglês)",
            "Carregamento com pontinhos no estilo Windows Phone, no lugar da bolinha",
            "Histórico das versões nesta janela",
        ),
    ),
    Release("0.1.33", listOf("Datas no padrão brasileiro na página do vídeo", "Datas abreviadas (\"1 yr ago\") em português")),
    Release("0.1.32", listOf("Texto das estreias mais curto", "Atualização de novidades mais rápida e discreta", "Datas em português")),
    Release("0.1.31", listOf("Nova aba estreias, com sino para ser avisado", "Títulos no idioma original")),
    Release("0.1.30", listOf("Busca na aba inscrições", "Silenciar canal direto na lista")),
    Release("0.1.29", listOf("Transmitindo para a TV: volume do celular controla a TV", "Botões de −30 s e +30 s na transmissão")),
    Release("0.1.28", listOf("Janela de novidades (teste da atualização automática)")),
    Release("0.1.27", listOf("Atualização automática para todos, sem chave de acesso")),
    Release("0.1.25", listOf("Aba descobrir: recomendações feitas no celular, sem conta", "Em alta no Brasil")),
    Release("0.1.24", listOf("Fila \"a seguir\"")),
    Release("0.1.23", listOf("Transmissão para a TV em até 4K")),
    Release("0.1.22", listOf("Ordem dos botões do vídeo configurável", "Botão para abrir no app do YouTube")),
    Release("0.1.21", listOf("Integração com o Tubo do Lumia")),
    Release("0.1.20", listOf("DeArrow mantém títulos no idioma original")),
    Release("0.1.19", listOf("Visual Metro: transições, blocos coloridos e efeito ao tocar")),
    Release("0.1.18", listOf("Transmitir para Chromecast e Smart TV")),
    Release(
        "0.1.1 a 0.1.17",
        listOf(
            "Busca, player, segundo plano e janela flutuante",
            "Inscrições sem conta, feed, SponsorBlock e sem Shorts",
            "Grupos, playlists, histórico, importação e backup",
            "DeArrow, capítulos, modo podcast, notas e limite diário",
            "Downloads e legendas traduzidas",
        ),
    ),
)

/** Janela de novidades: aparece uma única vez, ao abrir uma versão nova. */
@Composable
fun WhatsNewDialog() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("tubo", Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(prefs.getInt("last_seen_version", 0) < BuildConfig.VERSION_CODE) }
    if (!show) return
    ChangelogDialog(onDismiss = {
        prefs.edit().putInt("last_seen_version", BuildConfig.VERSION_CODE).apply()
        show = false
    })
}

/** Novidades da versão atual e, ao tocar, das anteriores. Também abre pelos ajustes. */
@Composable
fun ChangelogDialog(onDismiss: () -> Unit) {
    var showOld by remember { mutableStateOf(false) }
    val current = CHANGELOG.first()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("novidades da ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                current.items.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)) }
                Text(
                    if (showOld) "esconder versões anteriores" else "versões anteriores",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 12.dp).clickable { showOld = !showOld },
                )
                if (showOld) {
                    CHANGELOG.drop(1).forEach { r ->
                        Text(
                            r.version ?: "",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                        )
                        r.items.forEach {
                            Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ok") } },
    )
}
