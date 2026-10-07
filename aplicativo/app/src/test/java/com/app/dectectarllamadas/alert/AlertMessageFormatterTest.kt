package com.app.dectectarllamadas.alert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AlertMessageFormatterTest {
    private val lima = TimeZone.getTimeZone("America/Lima")
    private val at = Calendar.getInstance(lima).apply { clear(); set(2026, Calendar.OCTOBER, 6, 10, 42) }.timeInMillis

    private fun content(
        level: AlertLevel = AlertLevel.RED,
        caller: String? = "51987654321",
        indicators: List<String> = listOf("Pide claves", "Presión de tiempo"),
        transcript: String = "Le llamo del banco, necesito su clave",
    ) = AlertContent(level, caller, at, indicators, transcript, "Rosa Prueba")

    @Test fun formatsTheFullRedMessage() {
        val expected = "ALERTA de posible fraude telefónico\n" +
            "Nivel: ALTO RIESGO (rojo)\n" +
            "Llamada de: +51 987 654 321\n" +
            "Hora: 06/10/2026 10:42\n" +
            "Indicios: Pide claves, Presión de tiempo\n" +
            "Lo que se dijo: \"Le llamo del banco, necesito su clave\"\n" +
            "Esta alerta es automática y no confirma el fraude. Llama a Rosa Prueba para verificar."
        assertEquals(expected, AlertMessageFormatter.format(content(), lima))
    }

    @Test fun yellowLevelLabel() =
        assertTrue(AlertMessageFormatter.format(content(level = AlertLevel.YELLOW), lima).contains("Nivel: POSIBLE FRAUDE (amarillo)\n"))

    @Test fun unknownCallerAndNoIndicators() {
        val text = AlertMessageFormatter.format(content(caller = null, indicators = emptyList()), lima)
        assertTrue(text.contains("Llamada de: Número no disponible\n"))
        assertTrue(text.contains("Indicios: sin detalle\n"))
    }

    @Test fun duplicateAndBlankIndicatorsAreDropped() {
        val text = AlertMessageFormatter.format(content(indicators = listOf("Pide claves", " ", "Pide claves")), lima)
        assertTrue(text.contains("Indicios: Pide claves\n"))
    }

    @Test fun transcriptIsLimitedToTheLast600Chars() {
        val long = "inicio " + "palabra ".repeat(200) + "final del texto"
        val text = AlertMessageFormatter.format(content(transcript = long), lima)
        val quoted = text.substringAfter("Lo que se dijo: \"").substringBefore("\"\n")
        assertTrue(quoted.length <= 600)
        assertTrue(quoted.endsWith("final del texto"))
        assertTrue(quoted.startsWith("..."))
        assertFalse(quoted.contains("inicio"))
    }

    @Test fun transcriptWhitespaceIsCollapsedAndEmptyIsExplicit() {
        assertTrue(AlertMessageFormatter.format(content(transcript = "hola\n\n  mundo"), lima).contains("\"hola mundo\""))
        assertTrue(AlertMessageFormatter.format(content(transcript = "  "), lima).contains("Lo que se dijo: (sin transcripción)\n"))
    }

    @Test fun messageContainsNoEmoji() {
        val text = AlertMessageFormatter.format(content(), lima)
        assertFalse(text.codePoints().anyMatch { it >= 0x2600 })
    }
}
