package com.tubo.android.ui.components

import com.tubo.android.platform.Context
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
import com.tubo.android.platform.LocalContext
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
        listOf("Áudio estourado/diferente do navegador em quase todos os vídeos: agora usa sempre a faixa AAC em vez da Opus (o VLC tinha bugs conhecidos com o Opus do YouTube)"),
    ),
    Release(
        "0.1.14",
        listOf(
            "Controles de tocar/pausar, avançar e voltar agora ficam centralizados no vídeo; botões de próximo/anterior ao lado",
            "Barra de tempo e os números da duração não ficam mais colados na borda da tela cheia",
            "Botão para trocar a faixa de áudio (dublagem) quando o vídeo tiver mais de uma",
            "Botão para voltar direto ao menu principal, ao lado da seta de voltar",
            "Todos os botões abaixo do vídeo aparecem de uma vez (antes alguns ficavam escondidos)",
            "Vídeo com áudio mudo: o Tubo detecta e tenta de novo com outra faixa de áudio",
            "Corrigido: trocar a qualidade com o vídeo pausado travava \"carregando\" para sempre",
            "Vídeo só para membros do canal: mensagem clara, sem \"tentar de novo\"",
        ),
    ),
    Release(
        "0.1.13",
        listOf("Vídeo indisponível no seu país: o Tubo descobre onde ele está liberado e tenta abrir sozinho, sem mudar os Ajustes"),
    ),
    Release(
        "0.1.12",
        listOf(
            "Tela cheia de verdade: some a barra da janela, o painel e o menu lateral do Ubuntu",
            "Controles da tela cheia mais baixos",
            "Clicar no vídeo pausa e toca; a tecla espaço também",
            "Setas ← e → do teclado trocam de aba no menu principal",
            "Se o vídeo trava ao abrir ou ao trocar a qualidade, o Tubo tenta de novo sozinho",
        ),
    ),
    Release(
        "0.1.11",
        listOf("O nome na barra de tarefas agora aparece como Tubo, com o ícone do programa"),
    ),
    Release(
        "0.1.9",
        listOf("A tela do vídeo abre já no tamanho final, sem abrir expandida e depois encolher"),
    ),
    Release(
        "0.1.8",
        listOf("Melhorias de performance"),
    ),
    Release(
        "0.1.7",
        listOf(
            "Histórico de buscas: a lista não some mais ao clicar (clicar na busca, no X e em apagar histórico)",
            "Erros agora mostram o motivo e ficam gravados no arquivo de registro, junto com cliques, teclas e tela cheia, para achar os defeitos",
        ),
    ),
    Release(
        "0.1.6",
        listOf(
            "Tela cheia agora usa a própria janela (a barra de título não some mais)",
            "Controles da tela cheia mais acima, para o pé do monitor não cortar",
            "Clique duplo ao abrir um vídeo não ativa mais a tela cheia sem querer",
            "Erro dos comentários agora mostra o motivo",
        ),
    ),
    Release(
        "0.1.5",
        listOf(
            "Corrigido o bloco da biblioteca que girando aparecia por cima da aba busca e o artefato que subia pela esquerda ao trocar de tela",
        ),
    ),
    Release(
        "0.1.4",
        listOf(
            "Histórico de buscas e sugestões: clicar numa linha agora faz a busca",
            "Seta de voltar do vídeo com fundo escuro, para aparecer também sobre vídeos claros",
        ),
    ),
    Release(
        "0.1.3",
        listOf(
            "Tela cheia refeita: abre numa janela própria sem borda e sai sempre pelo botão, pelo F11 ou pelo Esc",
            "Vídeo mais leve para o computador (menos processador e memória)",
        ),
    ),
    Release(
        "0.1.2",
        listOf(
            "Tela cheia: o F11 agora entra e sai sempre, e o duplo clique no vídeo não abre mais a tela cheia",
            "Ajustes só com o que faz sentido no computador: uma única qualidade (sem Wi-Fi/dados móveis) e sem chave do GitHub",
            "Botão direito do mouse abre o menu dos vídeos e dos canais",
            "\"Segundo plano\" virou \"minimizar tocando\" e os textos falam em computador e cliques",
            "Quando o vídeo não toca, o erro aparece com a opção de copiar e fica registrado em ~/.cache/tubo/tubo.log",
        ),
    ),
    Release(
        "0.1.1",
        listOf(
            "Primeira versão do Tubo para Linux (Ubuntu 22.04), com tudo o que o Tubo do celular já faz",
            "Teclas de mídia do teclado, janela flutuante no lugar do picture-in-picture e ícone na bandeja",
            "Legendas traduzidas só online (a tradução sem internet não existe no computador)",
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
