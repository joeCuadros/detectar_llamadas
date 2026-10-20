package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.context.fraud.FraudPattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AlertMessageFormatterTest {
    private val lima = TimeZone.getTimeZone("America/Lima")
    private val at = Calendar.getInstance(lima).apply { clear(); set(2026, Calendar.OCTOBER, 6, 10, 42) }.timeInMillis
    private val rosa = AlertRecipient("Rosa", "hija", "51911111111")
    private val juan = AlertRecipient("Juan Pérez", "", "51922222222")

    private fun content(
        level: AlertLevel = AlertLevel.RED,
        caller: String? = "51987654321",
        patterns: List<FraudPattern> = listOf(FraudPattern.REMOTE_ACCESS_PRESSURE),
        indicators: List<String> = listOf("Alto riesgo de fraude: piden instalar algo"),
        transcript: String = "Le llamo del banco. Instale esta aplicación ahora.",
    ) = AlertContent(level, caller, at, patterns, indicators, transcript, "Carmen")

    private fun format(c: AlertContent = content(), to: AlertRecipient = rosa) = AlertMessageFormatter.messages(c, to, lima)

    @Test fun formatsTheFullRedMessageAddressedToTheRecipient() {
        val expected = "Hola Rosa:\n" +
            "ALERTA DE POSIBLE ESTAFA TELEFÓNICA\n" +
            "Carmen está en una llamada con alto riesgo de estafa. Lo que detectamos:\n" +
            "- le están pidiendo instalar una aplicación para controlar su celular\n" +
            "Nivel: ROJO (alto riesgo)\n" +
            "Llamada de: +51 987 654 321\n" +
            "Hora: 06/10/2026 10:42\n" +
            "Qué hacer: llama ahora a Carmen por otra línea y dile que cuelgue. Que no dé claves, códigos ni dinero.\n" +
            "Este aviso es automático y puede equivocarse: no confirma que sea una estafa.\n" +
            "No se envía audio: el dispositivo solo transcribe.\n" +
            "Lo que se dijo hasta ahora:\n" +
            "\"Le llamo del banco. Instale esta aplicación ahora.\""
        assertEquals(listOf(expected), format())
    }

    @Test fun eachRecipientIsGreetedByName() {
        assertTrue(format(to = rosa).single().startsWith("Hola Rosa:\n"))
        assertTrue(format(to = juan).single().startsWith("Hola Juan Pérez:\n"))
    }

    @Test fun everyPatternHasAPlainExplanation() {
        val expected = mapOf(
            FraudPattern.REMOTE_ACCESS_PRESSURE to "le están pidiendo instalar una aplicación para controlar su celular",
            FraudPattern.CREDENTIAL_HARVEST to "le están pidiendo claves o códigos",
            FraudPattern.PAYMENT_PRESSURE to "le presionan para transferir o depositar dinero",
            FraudPattern.FAMILY_EMERGENCY_MONEY to "alguien dice ser un familiar en emergencia y pide dinero",
            FraudPattern.IMPERSONATION_PRESSURE to "alguien dice ser de un banco, empresa o autoridad y le presiona por sus datos o su dinero",
            FraudPattern.SENSITIVE_DATA_PRESSURE to "le presionan para que entregue datos privados, como claves o códigos",
            FraudPattern.COERCIVE_REQUEST to "le exigen algo con un plazo y con amenazas",
            FraudPattern.EXTORTION_THREAT to "le amenazan con hacerle daño o dañar a su familia (posible extorsión)",
        )
        assertEquals(FraudPattern.entries.toSet(), expected.keys)
        expected.forEach { (pattern, text) ->
            assertTrue(pattern.name, format(content(patterns = listOf(pattern))).single().contains("\n- $text\n"))
        }
    }

    @Test fun severalPatternsAreListedOnceEach() {
        val text = format(content(patterns = listOf(FraudPattern.CREDENTIAL_HARVEST, FraudPattern.PAYMENT_PRESSURE,
            FraudPattern.CREDENTIAL_HARVEST))).single()
        assertTrue(text.contains("- le están pidiendo claves o códigos\n- le presionan para transferir o depositar dinero\n"))
        assertEquals(1, Regex("claves o códigos\n").findAll(text).count())
    }

    @Test fun withoutPatternsFallsBackToIndicatorHeadings() {
        val text = format(content(patterns = emptyList(), indicators = listOf("Posible fraude: te apuran", " "))).single()
        assertTrue(text.contains("- Posible fraude: te apuran\n"))
        val bare = format(content(patterns = emptyList(), indicators = emptyList())).single()
        assertTrue(bare.contains("- la conversación tiene señales de estafa\n"))
    }

    @Test fun yellowLevelIsWordedAsPossible() {
        val text = format(content(level = AlertLevel.YELLOW)).single()
        assertTrue(text.contains("Carmen está en una llamada con señales de posible estafa."))
        assertTrue(text.contains("Nivel: AMARILLO (posible estafa)\n"))
        assertTrue(text.contains("Qué hacer: llama a Carmen por otra línea para confirmar que está bien. " +
            "Si le piden claves, códigos o dinero, dile que cuelgue.\n"))
    }

    @Test fun extortionAddsPoliceGuidance() {
        val red = format(content(patterns = listOf(FraudPattern.EXTORTION_THREAT))).single()
        assertTrue(red.contains("Qué hacer: llama ahora a Carmen por otra línea y dile que cuelgue. Que no dé claves, códigos ni dinero. " +
            "Si hay amenazas, llamen a la policía (105).\n"))
        val yellow = format(content(level = AlertLevel.YELLOW, patterns = listOf(FraudPattern.EXTORTION_THREAT))).single()
        assertTrue(yellow.contains("Si hay amenazas, llamen a la policía (105).\n"))
        assertFalse(format().single().contains("105"))
    }

    @Test fun unknownCallerIsExplicit() =
        assertTrue(format(content(caller = null)).single().contains("Llamada de: número no disponible\n"))

    @Test fun neverClaimsCertaintyAndNeverPromisesAudio() {
        val text = format().single()
        assertTrue(text.contains("no confirma que sea una estafa"))
        assertTrue(text.contains("No se envía audio: el dispositivo solo transcribe."))
        assertFalse(text.contains("es una estafa."))
    }

    @Test fun transcriptMarkersAreRemovedAndWhitespaceCollapsed() {
        val raw = "hola\n\n  señora\n[PROVISIONAL 3000 ms; recalculable]\nsu clave\n[Incompleta: gap]\n"
        assertTrue(format(content(transcript = raw)).single().endsWith("\"hola señora su clave\""))
        assertTrue(format(content(transcript = " [Incompleta: x] ")).single()
            .endsWith("Lo que se dijo hasta ahora: todavía no hay transcripción."))
    }

    @Test fun mediumTranscriptIsSentCompleteInLabelledFollowUps() {
        // Fits the two follow-up parts, so nothing is dropped.
        val sentences = (1..150).map { "Frase número $it del que llama." }
        val transcript = sentences.joinToString(" ")
        val messages = format(content(transcript = transcript))
        assertEquals(3, messages.size)
        assertTrue(messages.all { it.length <= AlertMessageFormatter.MAX_MESSAGE })
        assertTrue(messages[0].endsWith("La conversación completa queda en el Historial de la app."))
        val parts = messages.drop(1)
        parts.forEachIndexed { i, part -> assertTrue(part, part.startsWith("Transcripción (${i + 1}/${parts.size}):\n")) }
        val rebuilt = parts.joinToString(" ") { it.substringAfter(":\n") }
        assertEquals(transcript, rebuilt)
        // Parts end on a sentence boundary when one is available.
        parts.dropLast(1).forEach { assertTrue(it.endsWith(".")) }
    }

    @Test fun splitFallsBackToWordsThenHardCuts() {
        assertEquals(listOf("aaa bbb", "ccc"), AlertMessageFormatter.split("aaa bbb ccc", 8))
        assertEquals(listOf("abcde", "fghij"), AlertMessageFormatter.split("abcdefghij", 5))
        assertEquals(listOf("Uno. Dos", "tres."), AlertMessageFormatter.split("Uno. Dos tres.", 9))
        assertEquals(emptyList<String>(), AlertMessageFormatter.split("  ", 10))
    }

    @Test fun shortTranscriptStaysInTheFirstMessage() {
        val transcript = "palabra ".repeat(300).trim()
        val messages = format(content(transcript = transcript))
        assertEquals(1, messages.size)
        assertTrue(messages[0].length <= AlertMessageFormatter.MAX_MESSAGE)
    }

    @Test fun testMessageIsClearlyLabelledAndPersonalized() {
        val messages = AlertMessageFormatter.testMessages(rosa, "Carmen", at, lima)
        val text = messages.single()
        assertTrue(text.startsWith("Hola Rosa:\nMENSAJE DE PRUEBA. No es una alerta real y no hay ninguna llamada en riesgo.\n"))
        assertTrue(text.contains("Así te avisaremos si una llamada de Carmen parece una estafa:"))
        assertTrue(text.contains("- le están pidiendo claves o códigos"))
        assertTrue(text.endsWith("Fin del mensaje de prueba. No necesitas responder."))
        assertEquals(1, Regex("Hola Rosa:").findAll(text).count())
    }

    @Test fun longCallSendsAtMostTwoTranscriptPartsWithTheMostRecentSpeech() {
        val long = (1..4000).joinToString(" ") { "frase$it." } + " ultima frase de la llamada."
        val messages = format(content(transcript = long))
        assertTrue(messages.size <= 3)
        assertTrue(messages.first().contains("Historial"))
        assertTrue(messages.last().contains("ultima frase de la llamada."))
        assertTrue(messages.drop(1).first().contains("..."))
        messages.forEach { assertTrue(it.length <= AlertMessageFormatter.MAX_MESSAGE) }
    }

    @Test fun messagesContainNoEmoji() {
        val all = format(content(transcript = "x. ".repeat(3000))) + AlertMessageFormatter.testMessages(rosa, "Carmen", at, lima)
        all.forEach { text -> assertFalse(text.codePoints().anyMatch { it >= 0x2190 && it != 0x00FC }) }
    }
}
