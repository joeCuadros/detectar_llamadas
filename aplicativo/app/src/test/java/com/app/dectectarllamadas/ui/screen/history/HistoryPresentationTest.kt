package com.app.dectectarllamadas.ui.screen.history

import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.history.AlertAttempt
import com.app.dectectarllamadas.history.AlertOutcome
import com.app.dectectarllamadas.history.CallRecord
import com.app.dectectarllamadas.history.HistoryLight
import com.app.dectectarllamadas.history.LightChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class HistoryPresentationTest {
    private val lima = TimeZone.getTimeZone("America/Lima")
    private fun at(h: Int, m: Int, s: Int) =
        Calendar.getInstance(lima).apply { clear(); set(2026, Calendar.OCTOBER, 6, h, m, s) }.timeInMillis

    private val start = at(10, 42, 5)
    private val base = CallRecord(
        id = "mel-1-2", boot = 1, session = 2, startedAt = start, endedAt = start + 185_000,
        callerNumber = "51987654321", direction = CallDirection.INCOMING,
        lightChanges = listOf(LightChange(start, HistoryLight.GREEN, emptyList()),
            LightChange(at(10, 42, 31), HistoryLight.RED, listOf("REMOTE_ACCESS_PRESSURE"))),
        finalized = true)

    private fun sent(name: String, outcome: AlertOutcome = AlertOutcome.SENT, error: String? = null) =
        AlertAttempt(name, "51911111111", HistoryLight.RED, at(10, 42, 40), outcome, error)

    @Test fun entryReadsLikeADirectoryLine() {
        val e = HistoryPresentation.entry(base, lima)
        assertEquals("mel-1-2", e.id)
        assertEquals("06/10/2026 · 10:42", e.dateLine)
        assertEquals("Llamada de 987 654 321", e.callerLine)
        assertEquals(HistoryLight.RED, e.light)
        assertEquals("Rojo", e.lightLabel)
        assertEquals("3 min 05 s", e.durationLine)
        assertNull(e.alertLine)
    }

    @Test fun callerVariants() {
        assertEquals("Llamada a 987 654 321",
            HistoryPresentation.entry(base.copy(direction = CallDirection.OUTGOING), lima).callerLine)
        assertEquals("Número no disponible", HistoryPresentation.entry(base.copy(callerNumber = null), lima).callerLine)
    }

    @Test fun durationVariants() {
        assertEquals("45 s", HistoryPresentation.entry(base.copy(endedAt = start + 45_400), lima).durationLine)
        assertEquals("En curso", HistoryPresentation.entry(base.copy(endedAt = null, finalized = false), lima).durationLine)
        assertEquals("Duración desconocida", HistoryPresentation.entry(base.copy(endedAt = null), lima).durationLine)
        assertEquals("Duración desconocida", HistoryPresentation.entry(base.copy(imported = true), lima).durationLine)
    }

    @Test fun lightLabelsNeverRelyOnColorAlone() {
        assertEquals("Verde", HistoryPresentation.lightLabel(HistoryLight.GREEN))
        assertEquals("Amarillo", HistoryPresentation.lightLabel(HistoryLight.YELLOW))
        assertEquals("Rojo", HistoryPresentation.lightLabel(HistoryLight.RED))
        assertEquals("Sin dato", HistoryPresentation.lightLabel(HistoryLight.UNKNOWN))
    }

    @Test fun alertLineVariants() {
        fun line(r: CallRecord) = HistoryPresentation.entry(r, lima).alertLine
        assertEquals("Alerta enviada a Rosa, Juan", line(base.copy(alerts = listOf(sent("Rosa"), sent("Juan", AlertOutcome.PARTIAL)))))
        assertEquals("Alerta enviada a Rosa · no llegó a Juan",
            line(base.copy(alerts = listOf(sent("Rosa"), sent("Juan", AlertOutcome.FAILED, "sin red")))))
        assertEquals("Alerta no enviada: sin red", line(base.copy(alerts = listOf(sent("Juan", AlertOutcome.FAILED, "sin red")))))
        assertEquals("Alerta no enviada: Falta la API key", line(base.copy(alertSkipped = "Falta la API key")))
        assertEquals("Alerta enviada a Rosa", line(base.copy(alerts = listOf(sent("Rosa"), sent("Rosa")))))
    }

    @Test fun timelineShowsEachChangeWithSecondsAndPatterns() {
        val r = base.copy(lightChanges = base.lightChanges +
            LightChange(at(10, 43, 0), HistoryLight.RED, listOf("REMOTE_ACCESS_PRESSURE", "CREDENTIAL_HARVEST", "UNKNOWN_X")))
        assertEquals(listOf(
            "10:42:05 · Verde: sin indicios",
            "10:42:31 · Rojo: presión para acceso remoto",
            "10:43:00 · Rojo: presión para acceso remoto; piden claves o códigos",
        ), HistoryPresentation.timeline(r, lima))
        assertEquals(listOf("10:42:05 · Amarillo: señales de posible estafa"), HistoryPresentation.timeline(
            base.copy(lightChanges = listOf(LightChange(start, HistoryLight.YELLOW, emptyList()))), lima))
    }

    @Test fun alertDetailLinesPerRecipient() {
        val r = base.copy(alerts = listOf(sent("Rosa"), sent("Juan", AlertOutcome.PARTIAL, "caído"),
            sent("Ana", AlertOutcome.FAILED, "sin red")))
        assertEquals(listOf(
            "Rosa · 10:42:40 · enviada (rojo)",
            "Juan · 10:42:40 · enviada (rojo); la transcripción no llegó completa: caído",
            "Ana · 10:42:40 · no enviada (rojo): sin red",
        ), HistoryPresentation.alertLines(r, lima))
        assertEquals(listOf("No se envió: Falta la API key"),
            HistoryPresentation.alertLines(base.copy(alertSkipped = "Falta la API key"), lima))
        assertTrue(HistoryPresentation.alertLines(base, lima).isEmpty())
    }

    @Test fun headerSummarisesTheWorstMomentAndPatterns() {
        assertEquals("Llegó a rojo a las 10:42:31: presión para acceso remoto.", HistoryPresentation.summary(base, lima))
        assertEquals("Sin indicios de fraude durante la llamada.", HistoryPresentation.summary(
            base.copy(lightChanges = listOf(LightChange(start, HistoryLight.GREEN, emptyList()))), lima))
        assertEquals("Llamada registrada antes del historial: no se guardó el semáforo.",
            HistoryPresentation.summary(base.copy(lightChanges = emptyList(), imported = true), lima))
    }
}
