package com.tubo.android.ui

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Formatação de números e tempos em português. */
object Format {
    private val ptBR = Locale.forLanguageTag("pt-BR")
    private val oneDecimal = DecimalFormat("#,##0.#", DecimalFormatSymbols(ptBR))

    fun compact(n: Long): String = when {
        n < 0 -> ""
        n < 1_000 -> n.toString()
        n < 1_000_000 -> "${oneDecimal.format(n / 1_000.0)} mil"
        n < 1_000_000_000 -> "${oneDecimal.format(n / 1_000_000.0)} mi"
        else -> "${oneDecimal.format(n / 1_000_000_000.0)} bi"
    }

    fun views(n: Long): String = when {
        n < 0 -> ""
        n == 1L -> "1 visualização"
        else -> "${compact(n)} de visualizações".replace("mil de", "mil")
    }

    fun subscribers(n: Long): String = if (n < 0) "" else "${compact(n)} inscritos"

    fun duration(seconds: Long): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun speed(speed: Float): String = DecimalFormat("0.##", DecimalFormatSymbols(ptBR)).format(speed.toDouble()) + "x"

    fun joinDot(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
}
