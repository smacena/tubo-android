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

    /** "estreia em 24/11 às 14:10 · em 3 dias" */
    fun premiere(atMs: Long): String {
        val zone = java.time.ZoneId.systemDefault()
        val at = java.time.Instant.ofEpochMilli(atMs).atZone(zone)
        val day = "%02d/%02d".format(at.dayOfMonth, at.monthValue)
        val time = "%02d:%02d".format(at.hour, at.minute)
        val diff = atMs - System.currentTimeMillis()
        val rel = when {
            diff <= 0 -> "começando"
            diff < 60 * 60_000 -> "em ${diff / 60_000 + 1} min"
            diff < 24 * 60 * 60_000 -> "em ${diff / (60 * 60_000)} h"
            else -> "em ${diff / (24 * 60 * 60_000)} dia(s)"
        }
        return "estreia em $day às $time · $rel"
    }

    fun joinDot(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
}
