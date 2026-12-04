package com.tubo.android.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Vídeos que ficaram para trás ao andar pela fila (botão "anterior").
 * Fica só na memória; começa de novo quando a pessoa abre outro vídeo por conta própria.
 */
object QueueNav {
    data class Entry(
        val url: String,
        val title: String,
        val channelName: String?,
        val channelUrl: String?,
        val thumbnail: String?,
        val durationSeconds: Long,
    )

    const val NEXT = "tubo.fila.proximo"
    const val PREVIOUS = "tubo.fila.anterior"

    private val _back = MutableStateFlow<List<Entry>>(emptyList())
    val back: StateFlow<List<Entry>> = _back.asStateFlow()

    fun push(entry: Entry) {
        _back.value = (_back.value.filterNot { it.url == entry.url } + entry).takeLast(50)
    }

    fun pop(): Entry? = _back.value.lastOrNull()?.also { _back.value = _back.value.dropLast(1) }

    fun clear() { _back.value = emptyList() }
}
