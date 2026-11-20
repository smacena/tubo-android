package com.tubo.android.cast

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro da última transmissão (aparelho, endereço, qualidades tentadas, erros),
 * para a pessoa copiar e mandar quando algo não funciona. Fica só na memória.
 */
object CastLog {
    private const val MAX_LINES = 200
    private val lines = ArrayDeque<String>()
    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text.asStateFlow()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    @Synchronized
    fun clear() {
        lines.clear()
        _text.value = ""
    }

    @Synchronized
    fun add(message: String) {
        lines.addLast(time.format(Date()) + "  " + message)
        while (lines.size > MAX_LINES) lines.removeFirst()
        _text.value = lines.joinToString("\n")
    }
}
