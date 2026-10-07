package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.family.PeruPhone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Plain-text Spanish WhatsApp alert. No emoji, never claims certainty. */
object AlertMessageFormatter {
    const val MAX_TRANSCRIPT = 600
    private const val ELLIPSIS = "..."
    private val WHITESPACE = Regex("\\s+")

    fun format(content: AlertContent, timeZone: TimeZone = TimeZone.getDefault()): String {
        val level = when (content.level) {
            AlertLevel.RED -> "ALTO RIESGO (rojo)"
            AlertLevel.YELLOW -> "POSIBLE FRAUDE (amarillo)"
        }
        val caller = content.callerNumber?.let(PeruPhone::display) ?: "Número no disponible"
        val time = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).apply { this.timeZone = timeZone }
            .format(Date(content.atMillis))
        val indicators = content.indicators.map(String::trim).filter(String::isNotEmpty).distinct()
            .joinToString(", ").ifEmpty { "sin detalle" }
        val said = tail(content.transcript)?.let { "\"$it\"" } ?: "(sin transcripción)"
        return "ALERTA de posible fraude telefónico\n" +
            "Nivel: $level\n" +
            "Llamada de: $caller\n" +
            "Hora: $time\n" +
            "Indicios: $indicators\n" +
            "Lo que se dijo: $said\n" +
            "Esta alerta es automática y no confirma el fraude. Llama a ${content.protectedName.trim()} para verificar."
    }

    /** Last [MAX_TRANSCRIPT] characters, cut at a word boundary and marked with "...". */
    private fun tail(transcript: String): String? {
        val text = transcript.replace(WHITESPACE, " ").trim()
        if (text.isEmpty()) return null
        if (text.length <= MAX_TRANSCRIPT) return text
        val window = text.takeLast(MAX_TRANSCRIPT - ELLIPSIS.length)
        val firstSpace = window.indexOf(' ')
        val words = if (firstSpace in 0 until window.length - 1) window.substring(firstSpace + 1) else window
        return ELLIPSIS + words
    }
}
