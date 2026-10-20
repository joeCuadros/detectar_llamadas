package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.context.fraud.FraudPattern
import com.app.dectectarllamadas.family.PeruPhone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Plain-text Spanish WhatsApp alert, one set of messages per recipient. The first message is the
 * alert addressed by name; when the full transcript does not fit, it follows in labelled parts.
 * No emoji, never claims certainty, never promises audio.
 */
internal object AlertMessageFormatter {
    /** Upper bound for every WhatsApp message we send. */
    const val MAX_MESSAGE = 3500
    private const val MAX_EXPLANATIONS = 4
    private val WHITESPACE = Regex("\\s+")
    /** Worker markers such as "[PROVISIONAL ...]" or "[Incompleta: ...]" are not speech. */
    private val MARKER_LINE = Regex("^\\s*\\[[^\\]]*]\\s*$")
    /** Follow-up transcript messages per recipient; longer calls send only the most recent speech. */
    const val MAX_TRANSCRIPT_PARTS = 2
    private const val FOLLOW_UP = "La parte más reciente de la conversación va en los siguientes mensajes. " +
        "La conversación completa queda en el Historial de la app."
    private const val NO_TRANSCRIPT = "Lo que se dijo hasta ahora: todavía no hay transcripción."
    private const val POLICE = "Si hay amenazas, llamen a la policía (105)."
    private const val TEST_HEADER = "MENSAJE DE PRUEBA. No es una alerta real y no hay ninguna llamada en riesgo."
    private const val TEST_FOOTER = "Fin del mensaje de prueba. No necesitas responder."
    private const val TEST_TRANSCRIPT = "(Ejemplo) Le llamo del banco, necesito el código que le llegó por mensaje."

    fun messages(content: AlertContent, recipient: AlertRecipient, timeZone: TimeZone = TimeZone.getDefault()): List<String> {
        val head = greeting(recipient) + "\n" + body(content, timeZone)
        val transcript = cleanTranscript(content.transcript)
        if (transcript.isEmpty()) return listOf("$head\n$NO_TRANSCRIPT")
        val inline = "$head\nLo que se dijo hasta ahora:\n\"$transcript\""
        if (inline.length <= MAX_MESSAGE) return listOf(inline)
        // Reserve room for the "Transcripción (nn/nn):\n" label. A family member must not receive
        // dozens of messages: keep only the latest speech, cut at a word and marked with "...".
        // Slack keeps sentence-boundary splitting inside the part limit.
        val budget = (MAX_MESSAGE - 32) * MAX_TRANSCRIPT_PARTS - 500
        val recent = if (transcript.length <= budget) transcript else {
            val window = transcript.takeLast(budget - 4)
            "... " + window.substring((window.indexOf(' ') + 1).coerceAtMost(window.length))
        }
        val chunks = split(recent, MAX_MESSAGE - 32).takeLast(MAX_TRANSCRIPT_PARTS)
        return listOf("$head\n$FOLLOW_UP") +
            chunks.mapIndexed { i, chunk -> "Transcripción (${i + 1}/${chunks.size}):\n$chunk" }
    }

    /** Sample alert wrapped in an explicit test label, sent from Ajustes. */
    fun testMessages(recipient: AlertRecipient, protectedName: String, atMillis: Long,
                     timeZone: TimeZone = TimeZone.getDefault()): List<String> {
        val sample = AlertContent(AlertLevel.RED, null, atMillis, listOf(FraudPattern.CREDENTIAL_HARVEST),
            emptyList(), "", protectedName)
        val name = protectedName.trim()
        return listOf(greeting(recipient) + "\n" + TEST_HEADER + "\n" +
            "Así te avisaremos si una llamada de $name parece una estafa:\n" +
            body(sample, timeZone) + "\n" +
            "Lo que se dijo hasta ahora:\n\"$TEST_TRANSCRIPT\"\n" +
            TEST_FOOTER)
    }

    private fun greeting(recipient: AlertRecipient): String {
        val name = recipient.name.trim()
        return if (name.isEmpty()) "Hola:" else "Hola $name:"
    }

    private fun body(content: AlertContent, timeZone: TimeZone): String {
        val name = content.protectedName.trim()
        val red = content.level == AlertLevel.RED
        val situation = if (red) "$name está en una llamada con alto riesgo de estafa."
        else "$name está en una llamada con señales de posible estafa."
        val level = if (red) "ROJO (alto riesgo)" else "AMARILLO (posible estafa)"
        val action = if (red) "llama ahora a $name por otra línea y dile que cuelgue. Que no dé claves, códigos ni dinero."
        else "llama a $name por otra línea para confirmar que está bien. Si le piden claves, códigos o dinero, dile que cuelgue."
        val police = if (FraudPattern.EXTORTION_THREAT in content.patterns) " $POLICE" else ""
        val caller = content.callerNumber?.let(PeruPhone::display) ?: "número no disponible"
        val time = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).apply { this.timeZone = timeZone }
            .format(Date(content.atMillis))
        return "ALERTA DE POSIBLE ESTAFA TELEFÓNICA\n" +
            "$situation Lo que detectamos:\n" +
            explanations(content).joinToString("") { "- $it\n" } +
            "Nivel: $level\n" +
            "Llamada de: $caller\n" +
            "Hora: $time\n" +
            "Qué hacer: $action$police\n" +
            "Este aviso es automático y puede equivocarse: no confirma que sea una estafa.\n" +
            "No se envía audio: el dispositivo solo transcribe."
    }

    private fun explanations(content: AlertContent): List<String> {
        val fromPatterns = content.patterns.distinct().map(FraudPatternCopy::familyExplanation).distinct()
        val lines = fromPatterns.ifEmpty { content.indicators.map(String::trim).filter(String::isNotEmpty).distinct() }
        return lines.take(MAX_EXPLANATIONS).ifEmpty { listOf("la conversación tiene señales de estafa") }
    }

    /** Drops worker marker lines and collapses whitespace into one readable paragraph. */
    fun cleanTranscript(raw: String): String =
        raw.lines().filterNot { MARKER_LINE.matches(it) }.joinToString(" ").replace(WHITESPACE, " ").trim()

    /**
     * Splits [text] into pieces of at most [limit] chars. Prefers a sentence end in the second half
     * of the window, then the last space, then a hard cut. Joining the pieces with one space gives
     * back the (whitespace-collapsed) text.
     */
    fun split(text: String, limit: Int): List<String> {
        require(limit > 0)
        var rest = text.replace(WHITESPACE, " ").trim()
        val out = ArrayList<String>()
        while (rest.isNotEmpty()) {
            if (rest.length <= limit) { out += rest; break }
            val window = rest.substring(0, limit + 1)
            val sentence = (window.length - 1 downTo limit / 2 + 1).firstOrNull { i ->
                i > 0 && window[i] == ' ' && window[i - 1] in ".?!…"
            }
            val cut = sentence ?: window.lastIndexOf(' ').takeIf { it > 0 }
            if (cut == null) {
                out += rest.substring(0, limit); rest = rest.substring(limit).trim()
            } else {
                out += rest.substring(0, cut).trim(); rest = rest.substring(cut + 1).trim()
            }
        }
        return out
    }
}
