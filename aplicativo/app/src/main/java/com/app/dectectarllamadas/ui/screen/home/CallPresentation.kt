package com.app.dectectarllamadas.ui.screen.home

import com.app.dectectarllamadas.alert.AlertStatus
import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.call.CallOrigin
import com.app.dectectarllamadas.family.PeruPhone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Plain-Spanish lines for the Llamada screen. Pure so it can be unit-tested. */
object CallPresentation {
    fun callerLine(origin: CallOrigin?, timeZone: TimeZone = TimeZone.getDefault()): String {
        if (origin == null) return "Sin llamada en curso"
        val time = clock(origin.startedAtMillis, timeZone)
        val number = origin.number?.let(PeruPhone::displayLocal)
        return when {
            !origin.active -> "Última llamada: ${number ?: "número no disponible"} · $time"
            number == null -> if (origin.direction == CallDirection.INCOMING)
                "Llamada de número no disponible · $time" else "Llamada a número no disponible · $time"
            origin.direction == CallDirection.INCOMING -> "Llamada de $number · $time"
            else -> "Llamada a $number · $time"
        }
    }

    fun alertLine(status: AlertStatus, timeZone: TimeZone = TimeZone.getDefault()): String? = when (status) {
        AlertStatus.Idle -> null
        is AlertStatus.Sending -> "Avisando a tu familia por WhatsApp…"
        is AlertStatus.Sent ->
            if (status.delivered == status.total) "Avisamos a tu familia por WhatsApp · ${clock(status.atMillis, timeZone)}"
            else "Avisamos a ${status.delivered} de ${status.total} familiares por WhatsApp · ${clock(status.atMillis, timeZone)}"
        is AlertStatus.Failed -> "No pudimos avisar a tu familia. ${status.message}"
    }

    private val SENTENCE_END = Regex("(?<=[.!?…])\\s+")

    /** Splits Whisper text into short readable lines (line breaks, then sentences); keeps the latest. */
    fun transcriptLines(text: String, max: Int = 40): List<String> =
        text.split('\n').flatMap { it.split(SENTENCE_END) }
            .map(String::trim).filter(String::isNotEmpty).takeLast(max)

    private fun clock(millis: Long, timeZone: TimeZone) =
        SimpleDateFormat("HH:mm", Locale.US).apply { this.timeZone = timeZone }.format(Date(millis))
}
