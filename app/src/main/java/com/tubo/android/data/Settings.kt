package com.tubo.android.data

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Preferências simples, guardadas no celular. */
object Settings {
    private lateinit var prefs: SharedPreferences
    private lateinit var connectivity: ConnectivityManager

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

    fun init(context: Context) {
        prefs = context.getSharedPreferences("tubo", Context.MODE_PRIVATE)
        connectivity = context.getSystemService(ConnectivityManager::class.java)
        _qualityWifi.value = prefs.getInt("quality_wifi", 1080)
        _qualityMobile.value = prefs.getInt("quality_mobile", 480)
        _autoPip.value = prefs.getBoolean("auto_pip", true)
        _darkTheme.value = prefs.getBoolean("dark_theme", true)
        _accent.value = prefs.getLong("accent", ACCENTS.first())
        _hideShorts.value = prefs.getBoolean("hide_shorts", true)
        _pauseHistory.value = prefs.getBoolean("pause_history", false)
        _sponsorCategories.value = prefs.getStringSet("sponsor_categories", null)?.toSet()
            ?: defaultSponsorCategories()
    }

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
    fun isOnMeteredNetwork(): Boolean = connectivity.isActiveNetworkMetered

    fun preferredQuality(): Int =
        if (isOnMeteredNetwork()) qualityMobile.value else qualityWifi.value
}
