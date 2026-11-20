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

    /** "em 3 h · 24/11, 14:10" (curto: o mais importante primeiro, cabe ao lado do sino) */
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
            diff < 2 * 24 * 60 * 60_000 -> "amanhã"
            else -> "em ${diff / (24 * 60 * 60_000)} dias"
        }
        return "$rel · $day, $time"
    }

    /** "16/11/2026 às 19:49", no fuso do celular. */
    fun dateTime(ms: Long): String {
        val at = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        return "%02d/%02d/%04d às %02d:%02d".format(at.dayOfMonth, at.monthValue, at.year, at.hour, at.minute)
    }

    /** "2026-11-16T14:49:23-08:00" → "16/11/2026 às 19:49"; outros textos passam como estão. */
    fun isoToBrazilian(text: String?): String? {
        if (text.isNullOrBlank()) return text
        return runCatching { dateTime(java.time.OffsetDateTime.parse(text.trim()).toInstant().toEpochMilli()) }
            .recoverCatching { java.time.LocalDate.parse(text.trim()).let { "%02d/%02d/%04d".format(it.dayOfMonth, it.monthValue, it.year) } }
            .getOrDefault(text)
    }

    /** A biblioteca devolve datas em inglês ("8 minutes ago", "1 yr ago"): mostra em português. */
    fun ago(text: String?): String? {
        if (text.isNullOrBlank()) return text
        val m = Regex("""(?i)^(streamed |premiered )?(\d+) ?(seconds?|secs?|minutes?|mins?|hours?|hrs?|hr|days?|weeks?|wks?|months?|mos?|years?|yrs?)\.? ago$""")
            .find(text.trim()) ?: return isoToBrazilian(text)
        val n = m.groupValues[2].toInt()
        val raw = m.groupValues[3].lowercase()
        val unit = when {
            raw.startsWith("s") -> "s"
            raw.startsWith("mi") -> "min"
            raw.startsWith("h") -> "h"
            raw.startsWith("d") -> if (n == 1) "dia" else "dias"
            raw.startsWith("w") -> if (n == 1) "semana" else "semanas"
            raw.startsWith("mo") -> if (n == 1) "mês" else "meses"
            else -> if (n == 1) "ano" else "anos"
        }
        val prefix = when (m.groupValues[1].trim().lowercase()) {
            "streamed" -> "transmitido há "
            "premiered" -> "estreou há "
            else -> "há "
        }
        return "$prefix$n $unit"
    }

    fun joinDot(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
}
