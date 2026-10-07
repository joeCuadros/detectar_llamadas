package com.app.dectectarllamadas.ui.screen.home

import com.app.dectectarllamadas.alert.AlertLevel
import com.app.dectectarllamadas.alert.AlertStatus
import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.call.CallOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class CallPresentationTest {
    private val lima = TimeZone.getTimeZone("America/Lima")
    private fun at(h: Int, m: Int) = Calendar.getInstance(lima).apply { clear(); set(2026, Calendar.OCTOBER, 6, h, m) }.timeInMillis

    @Test fun noCall() = assertEquals("Sin llamada en curso", CallPresentation.callerLine(null, lima))

    @Test fun activeIncomingCall() = assertEquals("Llamada de 987 654 321 · 10:42",
        CallPresentation.callerLine(CallOrigin("+51987654321", at(10, 42), CallDirection.INCOMING, true), lima))

    @Test fun activeOutgoingCall() = assertEquals("Llamada a 987 654 321 · 10:42",
        CallPresentation.callerLine(CallOrigin("987654321", at(10, 42), CallDirection.OUTGOING, true), lima))

    @Test fun unknownNumber() = assertEquals("Llamada de número no disponible · 09:05",
        CallPresentation.callerLine(CallOrigin(null, at(9, 5), CallDirection.INCOMING, true), lima))

    @Test fun endedCall() = assertEquals("Última llamada: 987 654 321 · 10:42",
        CallPresentation.callerLine(CallOrigin("987654321", at(10, 42), CallDirection.INCOMING, false), lima))

    @Test fun foreignNumberKeepsInternationalFormat() = assertEquals("Llamada de +34612345678 · 10:42",
        CallPresentation.callerLine(CallOrigin("+34612345678", at(10, 42), CallDirection.INCOMING, true), lima))

    @Test fun transcriptLinesSplitByLineAndSentenceKeepingTheLatest() {
        assertEquals(listOf("Hola.", "¿Quién habla?", "Soy del banco"),
            CallPresentation.transcriptLines("Hola. ¿Quién habla?\n\n  Soy del banco  "))
        assertEquals(listOf("c.", "d."), CallPresentation.transcriptLines("a. b. c. d.", max = 2))
        assertEquals(emptyList<String>(), CallPresentation.transcriptLines("  \n "))
    }

    @Test fun alertLines() {
        assertNull(CallPresentation.alertLine(AlertStatus.Idle, lima))
        assertEquals("Avisando a tu familia por WhatsApp…",
            CallPresentation.alertLine(AlertStatus.Sending(AlertLevel.RED, at(10, 43)), lima))
        assertEquals("Avisamos a tu familia por WhatsApp · 10:43",
            CallPresentation.alertLine(AlertStatus.Sent(AlertLevel.RED, at(10, 43), 2, 2), lima))
        assertEquals("Avisamos a 1 de 2 familiares por WhatsApp · 10:43",
            CallPresentation.alertLine(AlertStatus.Sent(AlertLevel.RED, at(10, 43), 1, 2), lima))
        assertEquals("No pudimos avisar a tu familia. Sin internet.",
            CallPresentation.alertLine(AlertStatus.Failed(AlertLevel.RED, at(10, 43), "Sin internet."), lima))
    }
}
