package com.tubo.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tubo.android.BuildConfig
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.tubo.android.data.Backup
import com.tubo.android.data.Updater
import com.tubo.android.data.Library
import com.tubo.android.data.Settings
import com.tubo.android.ui.components.ImportDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.tubo.android.data.SponsorBlock
import com.tubo.android.ui.components.MetroTitle

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val qualityWifi by Settings.qualityWifi.collectAsState()
    val qualityMobile by Settings.qualityMobile.collectAsState()
    val autoPip by Settings.autoPip.collectAsState()
    val dark by Settings.darkTheme.collectAsState()
    val accent by Settings.accent.collectAsState()
    val hideShorts by Settings.hideShorts.collectAsState()
    val sponsorCats by Settings.sponsorCategories.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) }
    val pauseHistory by Settings.pauseHistory.collectAsState()
    val speedPerChannel by Settings.speedPerChannel.collectAsState()
    val dailyLimit by Settings.dailyLimit.collectAsState()
    val limitBlocks by Settings.dailyLimitBlocks.collectAsState()
    val feedWords by Settings.feedBlockedWords.collectAsState()
    val feedMin by Settings.feedMinMinutes.collectAsState()
    val dearrowTitles by Settings.dearrowTitles.collectAsState()
    val dearrowThumbs by Settings.dearrowThumbs.collectAsState()
    val translatedSubs by Settings.translatedSubtitles.collectAsState()
    val githubToken by Settings.githubToken.collectAsState()
    val updateState by Updater.state.collectAsState()
    val castQuality by Settings.castQuality.collectAsState()
    val queueAutoplay by Settings.queueAutoplay.collectAsState()
    val liveTiles by Settings.liveTiles.collectAsState()
    val autoQuality by Settings.autoQuality.collectAsState()
    val contentCountry by Settings.contentCountry.collectAsState()
    val contentLanguage by Settings.contentLanguage.collectAsState()
    val roundBar by Settings.roundButtonBar.collectAsState()
    val discoverOn by Settings.discoverEnabled.collectAsState()
    val blockedCount = Settings.blockedChannels.collectAsState().value.size
    var lumiaMessage by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            backupMessage = runCatching {
                val json = Backup.export()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(json) }
                }
                "backup salvo"
            }.getOrElse { "erro ao salvar: ${it.localizedMessage}" }
        }
    }
    val restorer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            backupMessage = runCatching {
                val json = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                }
                val s = Backup.restore(json)
                "restaurado: ${s.subscriptions} inscrições, ${s.playlists} playlists, ${s.history} vídeos no histórico"
            }.getOrElse { "erro ao restaurar: ${it.localizedMessage}" }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "voltar", tint = MaterialTheme.colorScheme.onBackground)
            }
            MetroTitle("tubo")
        }
        Text(
            "ajustes",
            style = MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Section("reprodução")
        SettingRow("qualidade no Wi-Fi", "${qualityWifi}p") { dialog = "wifi" }
        SettingRow("qualidade nos dados móveis", "${qualityMobile}p") { dialog = "mobile" }
        SwitchRow(
            "qualidade automática",
            "Ajusta sozinha conforme a sua internet para não travar, sem passar das qualidades máximas acima",
            autoQuality, Settings::setAutoQuality,
        )
        SwitchRow("janela flutuante ao sair do app", "Ao apertar o botão de início com um vídeo tocando", autoPip, Settings::setAutoPip)
        BatteryRow()

        SwitchRow("tocar o próximo da fila sozinho", "Ao terminar um vídeo, ele sai da fila e começa o próximo", queueAutoplay, Settings::setQueueAutoplay)
        SwitchRow("legendas traduzidas", "Oferece legenda em português quando o vídeo não tem", translatedSubs, Settings::setTranslatedSubtitles)
        SwitchRow("lembrar velocidade por canal", "Cada canal volta na velocidade que você usou nele", speedPerChannel, Settings::setSpeedPerChannel)

        SettingRow("qualidade na TV (Chromecast)", if (castQuality >= 2160) "até 4K" else "até ${castQuality}p") { dialog = "castQuality" }
        SettingRow("registro da última transmissão", "o que aconteceu ao transmitir para a TV, para enviar se der problema") { dialog = "castLog" }
        SettingRow("botões abaixo do vídeo", "escolher a ordem e esconder os que não usa") { dialog = "actions" }
        SwitchRow(
            "botões numa barra de ícones redondos",
            "Estilo Windows Phone: ícones no rodapé; os \"•••\" mostram os nomes e o resto. Segue a ordem acima",
            roundBar, Settings::setRoundButtonBar,
        )

        Section("descobrir")
        SwitchRow("aba descobrir", "Recomendações feitas no celular a partir do seu histórico, sem conta", discoverOn, Settings::setDiscoverEnabled)
        if (blockedCount > 0) {
            SettingRow("canais que não recomendo", "$blockedCount canal(is) · tocar para liberar todos") { Settings.clearBlockedChannels() }
        }

        Section("controle do tempo")
        SwitchRow("esconder Shorts", "Na busca, nos relacionados, nos canais e no feed", hideShorts, Settings::setHideShorts)
        SettingRow(
            "limite diário",
            if (dailyLimit == 0) "sem limite" else "$dailyLimit min por dia · hoje: ${Settings.watchedTodayMs() / 60_000} min",
        ) { dialog = "limit" }
        if (dailyLimit > 0) {
            SwitchRow("bloquear ao passar do limite", "Desligado: só avisa", limitBlocks, Settings::setDailyLimitBlocks)
        }
        SettingRow(
            "esconder do feed por palavra",
            feedWords.ifBlank { "nenhuma (ex.: reagindo, live)" },
        ) { dialog = "words" }
        SettingRow(
            "duração mínima no feed",
            if (feedMin == 0) "qualquer duração" else "só acima de $feedMin min",
        ) { dialog = "minDuration" }

        Section("dearrow")
        SwitchRow("títulos da comunidade", "Troca títulos caça-cliques por títulos honestos", dearrowTitles, Settings::setDearrowTitles)
        SwitchRow("miniaturas da comunidade", "Troca miniaturas sensacionalistas por cenas do vídeo", dearrowThumbs, Settings::setDearrowThumbs)

        Section("sponsorblock")
        Text(
            "Pula trechos marcados pela comunidade. Escolha o que pular:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        SponsorBlock.CATEGORIES.forEach { cat ->
            SwitchRow(cat.label, null, cat.key in sponsorCats) { Settings.setSponsorCategory(cat.key, it) }
        }

        Section("histórico")
        SwitchRow("pausar histórico", "Os vídeos assistidos e as buscas deixam de ser registrados", pauseHistory, Settings::setPauseHistory)
        SettingRow("apagar histórico", "remove tudo do histórico") { confirmClear = true }
        val searchCount = com.tubo.android.data.SearchHistory.items.collectAsState().value.size
        SettingRow("apagar histórico de buscas", if (searchCount == 0) "nenhuma busca guardada" else "$searchCount busca(s) guardada(s) no celular") {
            com.tubo.android.data.SearchHistory.clear()
        }

        Section("dados")
        SettingRow("importar inscrições do YouTube", "Google Takeout (subscriptions.csv) ou lista colada") { importing = true }
        SettingRow("fazer backup", "inscrições, grupos, playlists, histórico e ajustes num arquivo") {
            exporter.launch("tubo-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()) + ".json")
        }
        SettingRow("restaurar backup", "junta com o que já está no app, sem apagar nada") {
            restorer.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
        }
        backupMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp))
        }

        Section("país e idioma")
        SettingRow("país", Settings.countryName(contentCountry)) { dialog = "country" }
        SettingRow("idioma do YouTube", Settings.languageName(contentLanguage)) { dialog = "language" }
        Text(
            "O que o Tubo informa ao YouTube nas buscas, em alta e na tradução dos títulos. O YouTube também leva em conta o país da sua internet (IP). Os textos do app continuam em português.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        Section("aparência")
        SettingRow("abas da tela inicial", "escolher quais aparecem e em que ordem") { dialog = "tabs" }
        SwitchRow("tema escuro", null, dark, Settings::setDarkTheme)
        SwitchRow("blocos animados (Live Tiles)", "Os blocos da biblioteca viram mostrando o último vídeo", liveTiles, Settings::setLiveTiles)
        Text(
            "cor de destaque",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        FlowRow(
            Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Settings.ACCENTS.forEach { c ->
                Box(
                    Modifier
                        .size(48.dp)
                        .background(Color(c))
                        .then(if (c == accent) Modifier.border(3.dp, MaterialTheme.colorScheme.onBackground) else Modifier)
                        .clickable { Settings.setAccent(c) },
                )
            }
        }

        Section("lumia")
        SettingRow("sincronizar inscrições com o Lumia", lumiaMessage ?: "junta os canais dos dois aparelhos (abra o Tubo no Lumia antes)") {
            dialog = "lumia"
        }

        Section("atualizações")
        SettingRow(
            "procurar atualização",
            when (val u = updateState) {
                is Updater.State.Checking -> "conferindo…"
                is Updater.State.UpToDate -> "você tem a versão mais nova (${BuildConfig.VERSION_NAME})"
                is Updater.State.Error -> u.message
                else -> "versão atual: ${BuildConfig.VERSION_NAME}"
            },
        ) { scope.launch { Updater.check() } }
        SettingRow(
            "chave de acesso do GitHub",
            if (githubToken.isEmpty()) "não precisa se o repositório for público" else "configurada",
        ) { dialog = "token" }

        Section("sobre")
        SettingRow("novidades das versões", "o que mudou em cada atualização") { dialog = "changelog" }
        Text(
            "Tubo ${BuildConfig.VERSION_NAME}\nSem anúncios, sem conta, sem rastreamento. Usa o NewPipeExtractor (GPLv3) e a fonte Tubo Sans, baseada na Selawik da Microsoft (licença SIL Open Font).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Box(Modifier.padding(bottom = 32.dp))
    }

    if (importing) ImportDialog(onDismiss = { importing = false })
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("apagar todo o histórico?") },
            confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch { Library.clearHistory() } }) { Text("apagar") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("cancelar") } },
        )
    }

    if (dialog == "actions") ActionOrderDialog(onDismiss = { dialog = null })
    if (dialog == "changelog") com.tubo.android.ui.components.ChangelogDialog(onDismiss = { dialog = null })

    when (dialog) {
        "country" -> ChoiceDialog(
            "país",
            Settings.COUNTRY_OPTIONS.map { Settings.countryName(it) to it }.sortedBy { it.first },
            contentCountry, { dialog = null },
        ) { Settings.setContentCountry(it); dialog = null }
        "language" -> ChoiceDialog(
            "idioma do YouTube",
            Settings.LANGUAGE_OPTIONS.map { it.second to it.first },
            contentLanguage, { dialog = null },
        ) { Settings.setContentLanguage(it); dialog = null }
        "tabs" -> TabOrderDialog { dialog = null }
        "castLog" -> CastLogDialog { dialog = null }
        "castQuality" -> ChoiceDialog(
            "qualidade na TV",
            Settings.CAST_QUALITY_OPTIONS.map { (if (it >= 2160) "4K (2160p)" else "${it}p") to it },
            castQuality, { dialog = null },
        ) { Settings.setCastQuality(it); dialog = null }
        "lumia" -> com.tubo.android.ui.components.LumiaPickerDialog("sincronizar com o Lumia", onDismiss = { dialog = null }) { lumia ->
            dialog = null
            lumiaMessage = "sincronizando com ${lumia.name}…"
            scope.launch {
                val r = com.tubo.android.lumia.LumiaBridge.syncSubscriptions(lumia)
                lumiaMessage = if (r == null) "o Lumia não respondeu. O Tubo está aberto lá?"
                else "pronto: ${r.toAndroid} canais vieram do Lumia, ${r.toLumia} foram para o Lumia"
            }
        }
        "token" -> com.tubo.android.ui.components.TextInputDialog(
            "chave de acesso (só leitura)", initial = githubToken, confirmLabel = "salvar", onDismiss = { dialog = null },
        ) { Settings.setGithubToken(it); dialog = null }
        "limit" -> ChoiceDialog(
            "limite diário",
            listOf("sem limite" to 0, "15 min" to 15, "30 min" to 30, "45 min" to 45, "1 hora" to 60, "1h30" to 90, "2 horas" to 120, "3 horas" to 180),
            dailyLimit, { dialog = null },
        ) {
            Settings.setDailyLimit(it)
            com.tubo.android.player.PlayerModes.setLimitReached(false)
            dialog = null
        }
        "words" -> com.tubo.android.ui.components.TextInputDialog(
            "palavras separadas por vírgula", initial = feedWords, onDismiss = { dialog = null },
        ) { Settings.setFeedBlockedWords(it); dialog = null }
        "minDuration" -> ChoiceDialog(
            "duração mínima no feed",
            listOf("qualquer" to 0, "2 min" to 2, "5 min" to 5, "10 min" to 10, "20 min" to 20),
            feedMin, { dialog = null },
        ) { Settings.setFeedMinMinutes(it); dialog = null }
        "wifi" -> ChoiceDialog("qualidade no Wi-Fi", Settings.QUALITY_OPTIONS.reversed().map { "${it}p" to it }, qualityWifi, { dialog = null }) {
            Settings.setQualityWifi(it); dialog = null
        }
        "mobile" -> ChoiceDialog("qualidade nos dados móveis", Settings.QUALITY_OPTIONS.reversed().map { "${it}p" to it }, qualityMobile, { dialog = null }) {
            Settings.setQualityMobile(it); dialog = null
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp),
    )
}

@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
        )
    }
}

/**
 * Aviso discreto, só aqui nos ajustes (sem janelas nem lembretes): aparece enquanto o
 * sistema pode fechar o Tubo para economizar bateria, e some quando a pessoa libera.
 */
@Composable
private fun BatteryRow() {
    val context = LocalContext.current
    val power = context.getSystemService(android.os.PowerManager::class.java)
    fun exempt() = power?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    var isExempt by remember { mutableStateOf(exempt()) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) isExempt = exempt()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val tip = remember { brandBatteryTip() }
    val pkg = android.net.Uri.parse("package:" + context.packageName)
    fun openAppDetails() = runCatching {
        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
    }
    if (!isExempt) {
        SettingRow(
            "tocar sem interrupção com a tela desligada",
            "Alguns celulares fecham apps para economizar bateria e o vídeo ou podcast pode parar. Toque para liberar o Tubo" +
                (tip?.let { "\nDepois, no seu ${it.brand}: ${it.text}" } ?: ""),
        ) {
            runCatching {
                @android.annotation.SuppressLint("BatteryLife")
                val i = android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
                context.startActivity(i)
            }.recoverCatching { openAppDetails().getOrThrow() }
        }
    } else if (tip != null) {
        // Já liberado no Android; a marca tem uma trava a mais, só dela
        SettingRow("dica para celulares ${tip.brand}", "Se o vídeo ou podcast parar com a tela desligada: ${tip.text}") {
            val opened = tip.screens.any { component ->
                runCatching {
                    context.startActivity(
                        android.content.Intent().setComponent(component)
                            .putExtra("package_name", context.packageName)
                            .putExtra("package_label", "Tubo")
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.isSuccess
            }
            if (!opened) openAppDetails()
        }
    }
}

private class BatteryTip(val brand: String, val text: String, val screens: List<android.content.ComponentName> = emptyList())

/** Trava de bateria própria de cada marca (além do ajuste padrão do Android). */
private fun brandBatteryTip(): BatteryTip? {
    fun c(pkg: String, cls: String) = android.content.ComponentName(pkg, cls)
    val maker = android.os.Build.MANUFACTURER.lowercase()
    val brand = android.os.Build.BRAND.lowercase()
    fun any(vararg names: String) = names.any { maker.contains(it) || brand.contains(it) }
    return when {
        any("xiaomi", "redmi", "poco") -> BatteryTip(
            "Xiaomi",
            "em Bateria, escolha \"Sem restrições\" e ative \"Início automático\".",
            listOf(
                c("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
                c("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ),
        )
        any("samsung") -> BatteryTip(
            "Samsung",
            "em Bateria, escolha \"Irrestrito\" e confira se o Tubo não está em \"Apps em suspensão\".",
            listOf(c("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")),
        )
        any("oppo", "realme", "oneplus") -> BatteryTip(
            if (any("realme")) "Realme" else if (any("oneplus")) "OnePlus" else "Oppo",
            "em Uso da bateria, ative \"Permitir atividade em segundo plano\".",
            listOf(c("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity")),
        )
        any("vivo", "iqoo") -> BatteryTip(
            "Vivo",
            "em Bateria, permita \"Consumo alto em segundo plano\".",
            listOf(c("com.vivo.abe", "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity")),
        )
        any("huawei", "honor") -> BatteryTip(
            if (any("honor")) "Honor" else "Huawei",
            "em Iniciar apps, desative \"Gerenciar automaticamente\" e deixe as três opções ligadas.",
            listOf(c("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
        )
        any("asus") -> BatteryTip("Asus", "no Gerenciador móvel, permita o Tubo em \"Início automático\".")
        any("tecno", "infinix", "itel") -> BatteryTip("Transsion", "em Gerenciamento de bateria, permita o Tubo rodar em segundo plano.")
        else -> null // Motorola, Nokia, Pixel e outros: o ajuste padrão do Android basta
    }
}

/** Abas da tela inicial: setas para subir/descer e caixinha para mostrar. */
@Composable
private fun TabOrderDialog(onDismiss: () -> Unit) {
    val order by Settings.tabOrder.collectAsState()
    val hidden by Settings.hiddenTabs.collectAsState()
    val discoverOn by Settings.discoverEnabled.collectAsState()
    fun visible(tab: String) = tab == "busca" || (if (tab == "descobrir") discoverOn else tab !in hidden)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("abas da tela inicial") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(order.size, key = { order[it] }) { i ->
                    val tab = order[i]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = visible(tab),
                            onCheckedChange = { Settings.setTabVisible(tab, it) },
                            // A busca fica sempre (é a da lupa no topo)
                            enabled = tab != "busca",
                        )
                        Text(
                            tab,
                            color = if (visible(tab)) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { Settings.moveTab(tab, -1) }, enabled = i > 0) {
                            Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp, "subir")
                        }
                        IconButton(onClick = { Settings.moveTab(tab, 1) }, enabled = i < order.lastIndex) {
                            Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown, "descer")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("pronto") } },
        dismissButton = { TextButton(onClick = Settings::resetTabs) { Text("ordem padrão") } },
    )
}

@Composable
private fun CastLogDialog(onDismiss: () -> Unit) {
    val log by com.tubo.android.cast.CastLog.text.collectAsState()
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("registro da transmissão") },
        text = {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(
                    log.ifEmpty { "Nenhuma transmissão desde que o app foi aberto." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = {
            if (log.isNotEmpty()) TextButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, "Registro da transmissão do Tubo\n\n$log")
                context.startActivity(android.content.Intent.createChooser(send, "enviar registro"))
            }) { Text("enviar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("fechar") } },
    )
}

/** Ordem dos botões abaixo do vídeo: setas para subir/descer e caixinha para mostrar. */
@Composable
private fun ActionOrderDialog(onDismiss: () -> Unit) {
    val order by Settings.actionOrder.collectAsState()
    val hidden by Settings.hiddenActions.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("botões do vídeo") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(order.size, key = { order[it].name }) { i ->
                    val action = order[i]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = action !in hidden,
                            onCheckedChange = { Settings.setActionVisible(action, it) },
                        )
                        Text(
                            action.label,
                            color = if (action in hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { Settings.moveAction(action, -1) }, enabled = i > 0) {
                            Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp, "subir")
                        }
                        IconButton(onClick = { Settings.moveAction(action, 1) }, enabled = i < order.lastIndex) {
                            Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown, "descer")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("pronto") } },
        dismissButton = { TextButton(onClick = Settings::resetActions) { Text("ordem padrão") } },
    )
}
