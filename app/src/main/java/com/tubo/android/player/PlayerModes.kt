package com.tubo.android.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Estados do player compartilhados entre a interface e o serviço (mesmo processo). */
object PlayerModes {
    private val _podcast = MutableStateFlow(false)
    /** Modo podcast: só áudio, e o fone pula ±30 s. */
    val podcast: StateFlow<Boolean> = _podcast.asStateFlow()

    private val _sleepAt = MutableStateFlow(0L)
    /** Hora (ms) em que o timer para dormir pausa; 0 = desligado. */
    val sleepAt: StateFlow<Long> = _sleepAt.asStateFlow()

    private val _limitReached = MutableStateFlow(false)
    /** O limite diário bloqueou a reprodução. */
    val limitReached: StateFlow<Boolean> = _limitReached.asStateFlow()

    private val _autoAdvancedTo = MutableStateFlow<String?>(null)
    /** Vídeo que a fila começou sozinha (a interface troca a página para ele). */
    val autoAdvancedTo: StateFlow<String?> = _autoAdvancedTo.asStateFlow()
    fun setAutoAdvanced(url: String?) { _autoAdvancedTo.value = url }

    fun setPodcast(on: Boolean) { _podcast.value = on }

    fun setSleepTimer(minutes: Int) {
        _sleepAt.value = if (minutes <= 0) 0 else System.currentTimeMillis() + minutes * 60_000L
    }

    fun setLimitReached(on: Boolean) { _limitReached.value = on }
}
