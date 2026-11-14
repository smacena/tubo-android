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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.tubo.android.data.Settings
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
        SwitchRow("janela flutuante ao sair do app", "Ao apertar o botão de início com um vídeo tocando", autoPip, Settings::setAutoPip)

        Section("controle do tempo")
        SwitchRow("esconder Shorts", "Na busca, nos relacionados, nos canais e no feed", hideShorts, Settings::setHideShorts)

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

        Section("aparência")
        SwitchRow("tema escuro", null, dark, Settings::setDarkTheme)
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

        Section("sobre")
        Text(
            "Tubo ${BuildConfig.VERSION_NAME}\nSem anúncios, sem conta, sem rastreamento. Usa o NewPipeExtractor (GPLv3).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Box(Modifier.padding(bottom = 32.dp))
    }

    when (dialog) {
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
