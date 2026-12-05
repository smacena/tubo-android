package com.tubo.android.data

import com.tubo.android.platform.Context
import com.tubo.android.platform.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Botões que ficam abaixo do vídeo, na ordem padrão. */
enum class VideoAction(val label: String) {
    QUEUE("fila a seguir"),
    SPEED("velocidade"),
    QUALITY("qualidade"),
    SUBTITLES("legendas"),
    CHAPTERS("capítulos"),
    WATCH_LATER("assistir depois"),
    SAVE("salvar em playlist"),
    DOWNLOAD("baixar"),
    CAST("transmitir para a TV"),
    PIP("janela flutuante"),
    BACKGROUND("segundo plano"),
    PODCAST("modo podcast"),
    TIMER("timer para dormir"),
    YOUTUBE("abrir no YouTube"),
    SHARE("compartilhar"),
}

/** Preferências simples, guardadas no celular. */
object Settings {
    private lateinit var prefs: SharedPreferences

    /** Alturas oferecidas como padrão (a escolha manual mostra o que o vídeo tiver). */
    val QUALITY_OPTIONS = listOf(144, 240, 360, 480, 720, 1080)

    /** Cores de destaque no estilo Windows Phone. */
    val ACCENTS = listOf(
        0xFF0050EF, // cobalto
        0xFF1BA1E2, // ciano
        0xFF00ABA9, // azul-petróleo
        0xFF60A917, // verde
        0xFFA4C400, // lima
        0xFFF0A30A, // âmbar
        0xFFFA6800, // laranja
        0xFFE51400, // vermelho
        0xFFD80073, // magenta
        0xFFAA00FF, // violeta
        0xFF6A00FF, // índigo
        0xFF647687, // aço
    )

    private val _qualityWifi = MutableStateFlow(1080)
    val qualityWifi: StateFlow<Int> = _qualityWifi.asStateFlow()

    private val _qualityMobile = MutableStateFlow(480)
    val qualityMobile: StateFlow<Int> = _qualityMobile.asStateFlow()

    private val _volume = MutableStateFlow(100)
    /** Volume do player (0 a 200; 100 = normal). */
    val volume: StateFlow<Int> = _volume.asStateFlow()
    fun setVolume(v: Int) { _volume.value = v; prefs.edit().putInt("volume", v).apply() }

    private val _autoPip = MutableStateFlow(true)
    val autoPip: StateFlow<Boolean> = _autoPip.asStateFlow()

    private val _darkTheme = MutableStateFlow(true)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _accent = MutableStateFlow(ACCENTS.first())
    val accent: StateFlow<Long> = _accent.asStateFlow()

    private val _hideShorts = MutableStateFlow(true)
    val hideShorts: StateFlow<Boolean> = _hideShorts.asStateFlow()

    private val _sponsorCategories = MutableStateFlow(defaultSponsorCategories())
    /** Categorias do SponsorBlock que são puladas (vazio = desligado). */
    val sponsorCategories: StateFlow<Set<String>> = _sponsorCategories.asStateFlow()

    private fun defaultSponsorCategories() =
        SponsorBlock.CATEGORIES.filter { it.defaultOn }.map { it.key }.toSet()

    private val _pauseHistory = MutableStateFlow(false)
    val pauseHistory: StateFlow<Boolean> = _pauseHistory.asStateFlow()

    private val _dearrowTitles = MutableStateFlow(true)
    val dearrowTitles: StateFlow<Boolean> = _dearrowTitles.asStateFlow()
    private val _dearrowThumbs = MutableStateFlow(true)
    val dearrowThumbs: StateFlow<Boolean> = _dearrowThumbs.asStateFlow()

    private val _speedPerChannel = MutableStateFlow(true)
    val speedPerChannel: StateFlow<Boolean> = _speedPerChannel.asStateFlow()

    /** Limite diário em minutos (0 = sem limite). */
    private val _dailyLimit = MutableStateFlow(0)
    val dailyLimit: StateFlow<Int> = _dailyLimit.asStateFlow()
    /** true = bloqueia ao passar do limite; false = só avisa. */
    private val _dailyLimitBlocks = MutableStateFlow(false)
    val dailyLimitBlocks: StateFlow<Boolean> = _dailyLimitBlocks.asStateFlow()

    /** Palavras que escondem vídeos do feed (separadas por vírgula). */
    private val _feedBlockedWords = MutableStateFlow("")
    val feedBlockedWords: StateFlow<String> = _feedBlockedWords.asStateFlow()
    /** Duração mínima dos vídeos do feed, em minutos (0 = qualquer). */
    private val _feedMinMinutes = MutableStateFlow(0)
    val feedMinMinutes: StateFlow<Int> = _feedMinMinutes.asStateFlow()

    private val _translatedSubtitles = MutableStateFlow(true)
    /** Oferece legenda traduzida para português quando o vídeo não tem. */
    val translatedSubtitles: StateFlow<Boolean> = _translatedSubtitles.asStateFlow()

    private val _githubToken = MutableStateFlow("")
    /** Chave de leitura do GitHub (só se o repositório for privado). */
    val githubToken: StateFlow<String> = _githubToken.asStateFlow()

    private val _discoverEnabled = MutableStateFlow(true)
    /** Aba "descobrir" (recomendações calculadas no celular). */
    val discoverEnabled: StateFlow<Boolean> = _discoverEnabled.asStateFlow()
    fun setDiscoverEnabled(on: Boolean) { _discoverEnabled.value = on; prefs.edit().putBoolean("discover", on).apply() }

    private val _blockedChannels = MutableStateFlow<Set<String>>(emptySet())
    /** Canais que nunca aparecem em "descobrir". */
    val blockedChannels: StateFlow<Set<String>> = _blockedChannels.asStateFlow()
    fun blockChannel(url: String) {
        _blockedChannels.value = _blockedChannels.value + url
        prefs.edit().putStringSet("blocked_channels", _blockedChannels.value).apply()
    }
    fun clearBlockedChannels() { _blockedChannels.value = emptySet(); prefs.edit().remove("blocked_channels").apply() }

    private val _queueAutoplay = MutableStateFlow(true)
    /** Ao terminar um vídeo, toca o próximo da fila. */
    val queueAutoplay: StateFlow<Boolean> = _queueAutoplay.asStateFlow()
    fun setQueueAutoplay(on: Boolean) { _queueAutoplay.value = on; prefs.edit().putBoolean("queue_autoplay", on).apply() }

    private val _castQuality = MutableStateFlow(2160)
    /** Qualidade máxima ao transmitir para a TV (o celular continua até 1080p). */
    val castQuality: StateFlow<Int> = _castQuality.asStateFlow()
    val CAST_QUALITY_OPTIONS = listOf(2160, 1440, 1080, 720)

    fun setCastQuality(h: Int) { _castQuality.value = h; prefs.edit().putInt("cast_quality", h).apply() }

    // ---------- País e idioma pedidos ao YouTube ----------

    private val _contentCountry = MutableStateFlow("BR")
    /** País informado ao YouTube (busca, em alta). O YouTube também considera o IP da conexão. */
    val contentCountry: StateFlow<String> = _contentCountry.asStateFlow()

    private val _contentLanguage = MutableStateFlow("pt-BR")
    /** Idioma pedido ao YouTube (títulos traduzidos, datas, buscas). */
    val contentLanguage: StateFlow<String> = _contentLanguage.asStateFlow()

    val COUNTRY_OPTIONS = listOf(
        "BR", "PT", "AO", "MZ", "US", "CA", "MX", "AR", "CL", "CO", "PE", "UY", "PY", "BO", "VE",
        "GB", "IE", "ES", "FR", "DE", "AT", "CH", "IT", "NL", "BE", "LU", "PL", "SE", "NO", "DK", "FI",
        "CZ", "HU", "RO", "GR", "UA", "TR", "RU", "JP", "KR", "IN", "AU", "NZ", "ZA",
    )

    val LANGUAGE_OPTIONS = listOf(
        "pt-BR" to "português (Brasil)", "pt-PT" to "português (Portugal)",
        "en-US" to "inglês (EUA)", "en-GB" to "inglês (Reino Unido)", "es" to "espanhol",
        "fr" to "francês", "de" to "alemão", "it" to "italiano", "nl" to "holandês",
        "pl" to "polonês", "sv" to "sueco", "ru" to "russo", "uk" to "ucraniano", "tr" to "turco",
        "ja" to "japonês", "ko" to "coreano",
    )

    fun countryName(code: String): String =
        java.util.Locale("", code).getDisplayCountry(java.util.Locale("pt", "BR")).ifBlank { code }

    fun languageName(code: String): String = LANGUAGE_OPTIONS.firstOrNull { it.first == code }?.second ?: code

    fun setContentCountry(code: String) {
        _contentCountry.value = code
        prefs.edit().putString("content_country", code).apply()
        applyLocalization()
    }

    fun setContentLanguage(code: String) {
        _contentLanguage.value = code
        prefs.edit().putString("content_language", code).apply()
        applyLocalization()
    }

    fun localization(): org.schabi.newpipe.extractor.localization.Localization {
        val parts = _contentLanguage.value.split('-')
        return if (parts.size > 1) org.schabi.newpipe.extractor.localization.Localization(parts[0], parts[1])
        else org.schabi.newpipe.extractor.localization.Localization(parts[0])
    }

    fun country() = org.schabi.newpipe.extractor.localization.ContentCountry(_contentCountry.value)

    /** Passa a valer na hora, na próxima busca ou lista aberta. */
    private fun applyLocalization() {
        runCatching { org.schabi.newpipe.extractor.NewPipe.setupLocalization(localization(), country()) }
    }

    private val _autoQuality = MutableStateFlow(false)
    /** Qualidade automática: ajusta conforme a internet, sem passar do máximo de Wi-Fi/dados. */
    val autoQuality: StateFlow<Boolean> = _autoQuality.asStateFlow()
    fun setAutoQuality(on: Boolean) { _autoQuality.value = on; prefs.edit().putBoolean("auto_quality", on).apply() }

    private val _liveTiles = MutableStateFlow(true)
    /** Blocos da biblioteca "viram" mostrando a miniatura do último vídeo. */
    val liveTiles: StateFlow<Boolean> = _liveTiles.asStateFlow()
    fun setLiveTiles(on: Boolean) { _liveTiles.value = on; prefs.edit().putBoolean("live_tiles", on).apply() }

    private val _roundButtonBar = MutableStateFlow(false)
    /** Botões do vídeo numa barra de ícones redondos no rodapé (estilo Windows Phone). */
    val roundButtonBar: StateFlow<Boolean> = _roundButtonBar.asStateFlow()
    fun setRoundButtonBar(on: Boolean) { _roundButtonBar.value = on; prefs.edit().putBoolean("round_button_bar", on).apply() }

    private val _actionOrder = MutableStateFlow(VideoAction.entries.toList())
    /** Ordem dos botões abaixo do vídeo. */
    val actionOrder: StateFlow<List<VideoAction>> = _actionOrder.asStateFlow()
    private val _hiddenActions = MutableStateFlow<Set<VideoAction>>(emptySet())
    val hiddenActions: StateFlow<Set<VideoAction>> = _hiddenActions.asStateFlow()

    // ---------- Abas da tela inicial ----------

    /** Abas da tela inicial, na ordem padrão. "busca" não pode ser escondida (é a do ícone de lupa). */
    val ALL_TABS = listOf("novidades", "estreias", "descobrir", "inscrições", "biblioteca", "busca")
    private val _tabOrder = MutableStateFlow(ALL_TABS)
    val tabOrder: StateFlow<List<String>> = _tabOrder.asStateFlow()
    private val _hiddenTabs = MutableStateFlow<Set<String>>(emptySet())
    /** Abas escondidas (a "descobrir" segue a opção [discoverEnabled]). */
    val hiddenTabs: StateFlow<Set<String>> = _hiddenTabs.asStateFlow()

    fun moveTab(tab: String, delta: Int) {
        val list = _tabOrder.value.toMutableList()
        val i = list.indexOf(tab)
        val j = (i + delta).coerceIn(0, list.lastIndex)
        if (i < 0 || i == j) return
        list.removeAt(i)
        list.add(j, tab)
        _tabOrder.value = list
        prefs.edit().putString("tab_order", list.joinToString(",")).apply()
    }

    fun setTabVisible(tab: String, visible: Boolean) {
        if (tab == "busca") return
        if (tab == "descobrir") { setDiscoverEnabled(visible); return }
        val set = if (visible) _hiddenTabs.value - tab else _hiddenTabs.value + tab
        _hiddenTabs.value = set
        prefs.edit().putString("hidden_tabs", set.joinToString(",")).apply()
    }

    fun resetTabs() {
        _tabOrder.value = ALL_TABS
        _hiddenTabs.value = emptySet()
        setDiscoverEnabled(true)
        prefs.edit().remove("tab_order").remove("hidden_tabs").apply()
    }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("tubo", Context.MODE_PRIVATE)
        _qualityWifi.value = prefs.getInt("quality_wifi", 1080)
        _qualityMobile.value = prefs.getInt("quality_mobile", 480)
        _volume.value = prefs.getInt("volume", 100)
        _autoPip.value = prefs.getBoolean("auto_pip", true)
        _darkTheme.value = prefs.getBoolean("dark_theme", true)
        _accent.value = prefs.getLong("accent", ACCENTS.first())
        _hideShorts.value = prefs.getBoolean("hide_shorts", true)
        _pauseHistory.value = prefs.getBoolean("pause_history", false)
        _dearrowTitles.value = prefs.getBoolean("dearrow_titles", true)
        _dearrowThumbs.value = prefs.getBoolean("dearrow_thumbs", true)
        _speedPerChannel.value = prefs.getBoolean("speed_per_channel", true)
        _dailyLimit.value = prefs.getInt("daily_limit", 0)
        _dailyLimitBlocks.value = prefs.getBoolean("daily_limit_blocks", false)
        _feedBlockedWords.value = prefs.getString("feed_blocked_words", "").orEmpty()
        _feedMinMinutes.value = prefs.getInt("feed_min_minutes", 0)
        _translatedSubtitles.value = prefs.getBoolean("translated_subtitles", true)
        _castQuality.value = prefs.getInt("cast_quality", 2160)
        _liveTiles.value = prefs.getBoolean("live_tiles", true)
        _autoQuality.value = prefs.getBoolean("auto_quality", false)
        _contentCountry.value = prefs.getString("content_country", "BR") ?: "BR"
        _contentLanguage.value = prefs.getString("content_language", "pt-BR") ?: "pt-BR"
        _roundButtonBar.value = prefs.getBoolean("round_button_bar", false)
        _queueAutoplay.value = prefs.getBoolean("queue_autoplay", true)
        _discoverEnabled.value = prefs.getBoolean("discover", true)
        _blockedChannels.value = prefs.getStringSet("blocked_channels", null)?.toSet() ?: emptySet()
        val saved = prefs.getString("action_order", "").orEmpty().split(',')
            .mapNotNull { k -> VideoAction.entries.firstOrNull { it.name == k } }
        // Botões novos entram na posição padrão deles
        val merged = saved.toMutableList()
        VideoAction.entries.forEachIndexed { i, a -> if (a !in merged) merged.add(i.coerceAtMost(merged.size), a) }
        _actionOrder.value = merged.distinct()
        _hiddenActions.value = prefs.getString("hidden_actions", "").orEmpty().split(',')
            .mapNotNull { k -> VideoAction.entries.firstOrNull { it.name == k } }.toSet()
        val savedTabs = prefs.getString("tab_order", "").orEmpty().split(',').filter { it in ALL_TABS }
        _tabOrder.value = (savedTabs + ALL_TABS.filter { it !in savedTabs }).distinct()
        _hiddenTabs.value = prefs.getString("hidden_tabs", "").orEmpty().split(',')
            .filter { it in ALL_TABS && it != "busca" && it != "descobrir" }.toSet()
        _githubToken.value = prefs.getString("github_token", "").orEmpty()
        _sponsorCategories.value = prefs.getStringSet("sponsor_categories", null)?.toSet()
            ?: defaultSponsorCategories()
    }

    fun moveAction(action: VideoAction, delta: Int) {
        val list = _actionOrder.value.toMutableList()
        val i = list.indexOf(action)
        val j = (i + delta).coerceIn(0, list.lastIndex)
        if (i < 0 || i == j) return
        list.removeAt(i)
        list.add(j, action)
        _actionOrder.value = list
        prefs.edit().putString("action_order", list.joinToString(",") { it.name }).apply()
    }

    fun setActionVisible(action: VideoAction, visible: Boolean) {
        val set = if (visible) _hiddenActions.value - action else _hiddenActions.value + action
        _hiddenActions.value = set
        prefs.edit().putString("hidden_actions", set.joinToString(",") { it.name }).apply()
    }

    fun resetActions() {
        _actionOrder.value = VideoAction.entries.toList()
        _hiddenActions.value = emptySet()
        prefs.edit().remove("action_order").remove("hidden_actions").apply()
    }

    fun setTranslatedSubtitles(on: Boolean) { _translatedSubtitles.value = on; prefs.edit().putBoolean("translated_subtitles", on).apply() }
    fun setGithubToken(token: String) { _githubToken.value = token.trim(); prefs.edit().putString("github_token", token.trim()).apply() }

    /** Última vez que o app conferiu se há atualização (ms). */
    var lastUpdateCheck: Long
        get() = prefs.getLong("last_update_check", 0)
        set(value) { prefs.edit().putLong("last_update_check", value).apply() }

    fun setDearrowTitles(on: Boolean) { _dearrowTitles.value = on; prefs.edit().putBoolean("dearrow_titles", on).apply() }
    fun setDearrowThumbs(on: Boolean) { _dearrowThumbs.value = on; prefs.edit().putBoolean("dearrow_thumbs", on).apply() }
    fun setSpeedPerChannel(on: Boolean) { _speedPerChannel.value = on; prefs.edit().putBoolean("speed_per_channel", on).apply() }
    fun setDailyLimit(minutes: Int) { _dailyLimit.value = minutes; prefs.edit().putInt("daily_limit", minutes).apply() }
    fun setDailyLimitBlocks(on: Boolean) { _dailyLimitBlocks.value = on; prefs.edit().putBoolean("daily_limit_blocks", on).apply() }
    fun setFeedBlockedWords(text: String) { _feedBlockedWords.value = text; prefs.edit().putString("feed_blocked_words", text).apply() }
    fun setFeedMinMinutes(minutes: Int) { _feedMinMinutes.value = minutes; prefs.edit().putInt("feed_min_minutes", minutes).apply() }

    /** Palavras bloqueadas já separadas e em minúsculas. */
    fun blockedWords(): List<String> =
        feedBlockedWords.value.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    // ---------- Velocidade por canal ----------

    fun speedFor(channelUrl: String?): Float? {
        if (channelUrl.isNullOrEmpty() || !speedPerChannel.value) return null
        return prefs.getFloat("speed:$channelUrl", 0f).takeIf { it > 0f }
    }

    fun rememberSpeed(channelUrl: String?, speed: Float) {
        if (channelUrl.isNullOrEmpty() || !speedPerChannel.value) return
        prefs.edit().apply { if (speed == 1f) remove("speed:$channelUrl") else putFloat("speed:$channelUrl", speed) }.apply()
    }

    // ---------- Tempo assistido hoje (limite diário) ----------

    private fun todayKey() = "watched:" + java.time.LocalDate.now().toString()

    fun watchedTodayMs(): Long = prefs.getLong(todayKey(), 0)

    fun addWatchedMs(ms: Long) {
        val key = todayKey()
        val editor = prefs.edit().putLong(key, prefs.getLong(key, 0) + ms)
        // Apaga os dias anteriores
        prefs.all.keys.filter { it.startsWith("watched:") && it != key }.forEach { editor.remove(it) }
        editor.apply()
    }

    /** Passou do limite diário hoje? */
    fun overDailyLimit(): Boolean = dailyLimit.value > 0 && watchedTodayMs() >= dailyLimit.value * 60_000L

    fun setPauseHistory(on: Boolean) { _pauseHistory.value = on; prefs.edit().putBoolean("pause_history", on).apply() }

    fun setHideShorts(on: Boolean) { _hideShorts.value = on; prefs.edit().putBoolean("hide_shorts", on).apply() }

    fun setSponsorCategory(key: String, on: Boolean) {
        val set = if (on) _sponsorCategories.value + key else _sponsorCategories.value - key
        _sponsorCategories.value = set
        prefs.edit().putStringSet("sponsor_categories", set).apply()
    }

    fun setQualityWifi(height: Int) { _qualityWifi.value = height; prefs.edit().putInt("quality_wifi", height).apply() }
    fun setQualityMobile(height: Int) { _qualityMobile.value = height; prefs.edit().putInt("quality_mobile", height).apply() }
    fun setAutoPip(on: Boolean) { _autoPip.value = on; prefs.edit().putBoolean("auto_pip", on).apply() }
    fun setDarkTheme(on: Boolean) { _darkTheme.value = on; prefs.edit().putBoolean("dark_theme", on).apply() }
    fun setAccent(color: Long) { _accent.value = color; prefs.edit().putLong("accent", color).apply() }

    /** Rede "medida" = dados móveis (ou Wi-Fi marcado como limitado). */
    fun isOnMeteredNetwork(): Boolean = com.tubo.android.net.Connectivity.isMetered()

    fun preferredQuality(): Int =
        if (isOnMeteredNetwork()) qualityMobile.value else qualityWifi.value
}
