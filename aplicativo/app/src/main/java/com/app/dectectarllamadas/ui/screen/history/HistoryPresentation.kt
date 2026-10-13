package com.app.dectectarllamadas.ui.screen.history

import com.app.dectectarllamadas.alert.FraudPatternCopy
import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.family.PeruPhone
import com.app.dectectarllamadas.history.AlertOutcome
import com.app.dectectarllamadas.history.CallRecord
import com.app.dectectarllamadas.history.HistoryLight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One directory line of the Historial list. */
data class HistoryEntry(
    val id: String,
    val dateLine: String,
    val callerLine: String,
    val light: HistoryLight,
    val lightLabel: String,
    val durationLine: String,
    val alertLine: String?,
)

/** Plain-Spanish lines for the Historial screens. Pure so it can be unit-tested. */
object HistoryPresentation {
    fun entry(r: CallRecord, timeZone: TimeZone = TimeZone.getDefault()) = HistoryEntry(
        id = r.id,
        dateLine = "${format("dd/MM/yyyy", r.startedAt, timeZone)} · ${format("HH:mm", r.startedAt, timeZone)}",
        callerLine = callerLine(r),
        light = r.maxLight,
        lightLabel = lightLabel(r.maxLight),
        durationLine = duration(r),
        alertLine = alertLine(r),
    )

    fun lightLabel(light: HistoryLight) = when (light) {
        HistoryLight.GREEN -> "Verde"
        HistoryLight.YELLOW -> "Amarillo"
        HistoryLight.RED -> "Rojo"
        HistoryLight.UNKNOWN -> "Sin dato"
    }

    fun callerLine(r: CallRecord): String {
        val number = r.callerNumber?.let(PeruPhone::displayLocal) ?: return "Número no disponible"
        return if (r.direction == CallDirection.OUTGOING) "Llamada a $number" else "Llamada de $number"
    }

    fun duration(r: CallRecord): String {
        if (r.imported) return "Duración desconocida"
        val end = r.endedAt ?: return if (r.finalized) "Duración desconocida" else "En curso"
        val seconds = ((end - r.startedAt) / 1000).coerceAtLeast(0)
        return if (seconds < 60) "$seconds s" else "${seconds / 60} min ${"%02d".format(Locale.US, seconds % 60)} s"
    }

    fun alertLine(r: CallRecord): String? {
        val delivered = r.alerts.filter { it.outcome != AlertOutcome.FAILED }.map { it.recipientName }.distinct()
        val failed = r.alerts.filter { it.outcome == AlertOutcome.FAILED }.map { it.recipientName }.distinct() - delivered.toSet()
        return when {
            delivered.isNotEmpty() -> "Alerta enviada a ${delivered.joinToString(", ")}" +
                if (failed.isEmpty()) "" else " · no llegó a ${failed.joinToString(", ")}"
            r.alerts.isNotEmpty() -> "Alerta no enviada: ${r.alerts.firstNotNullOfOrNull { it.error } ?: "no se pudo enviar el mensaje."}"
            r.alertSkipped != null -> "Alerta no enviada: ${r.alertSkipped}"
            else -> null
        }
    }

    /** One line per state change: "10:42:31 · Rojo: presión para acceso remoto". */
    fun timeline(r: CallRecord, timeZone: TimeZone = TimeZone.getDefault()): List<String> = r.lightChanges.map { c ->
        val labels = patternLabels(c.patterns)
        val detail = labels.ifEmpty {
            when (c.light) {
                HistoryLight.GREEN -> "sin indicios"
                HistoryLight.YELLOW -> "señales de posible estafa"
                HistoryLight.RED -> "patrón de estafa"
                HistoryLight.UNKNOWN -> "sin dato"
            }
        }
        "${format("HH:mm:ss", c.atMillis, timeZone)} · ${lightLabel(c.light)}: $detail"
    }

    fun alertLines(r: CallRecord, timeZone: TimeZone = TimeZone.getDefault()): List<String> = r.alerts.map { a ->
        val level = lightLabel(a.level).lowercase(Locale.ROOT)
        val head = "${a.recipientName} · ${format("HH:mm:ss", a.atMillis, timeZone)}"
        when (a.outcome) {
            AlertOutcome.SENT -> "$head · enviada ($level)"
            AlertOutcome.PARTIAL -> "$head · enviada ($level); la transcripción no llegó completa: ${a.error ?: "error desconocido"}"
            AlertOutcome.FAILED -> "$head · no enviada ($level): ${a.error ?: "error desconocido"}"
        }
    } + listOfNotNull(r.alertSkipped?.let { "No se envió: $it" })

    fun summary(r: CallRecord, timeZone: TimeZone = TimeZone.getDefault()): String {
        val max = r.maxLight
        return when {
            max == HistoryLight.UNKNOWN -> if (r.imported) "Llamada registrada antes del historial: no se guardó el semáforo."
                else "No se guardó el semáforo de esta llamada."
            max == HistoryLight.GREEN -> "Sin indicios de fraude durante la llamada."
            else -> {
                val at = r.maxLightAt?.let { " a las ${format("HH:mm:ss", it, timeZone)}" }.orEmpty()
                val labels = patternLabels(r.patterns)
                "Llegó a ${lightLabel(max).lowercase(Locale.ROOT)}$at" + if (labels.isEmpty()) "." else ": $labels."
            }
        }
    }

    private fun patternLabels(names: List<String>) =
        names.mapNotNull(FraudPatternCopy::parse).map(FraudPatternCopy::shortLabel).distinct().joinToString("; ")

    private fun format(pattern: String, millis: Long, timeZone: TimeZone) =
        SimpleDateFormat(pattern, Locale.US).apply { this.timeZone = timeZone }.format(Date(millis))
}
