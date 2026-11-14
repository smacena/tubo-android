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

    fun setPodcast(on: Boolean) { _podcast.value = on }

    fun setSleepTimer(minutes: Int) {
        _sleepAt.value = if (minutes <= 0) 0 else System.currentTimeMillis() + minutes * 60_000L
    }

    fun setLimitReached(on: Boolean) { _limitReached.value = on }
}
