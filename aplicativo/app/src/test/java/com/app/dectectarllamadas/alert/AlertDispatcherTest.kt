package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.call.CallOrigin
import com.app.dectectarllamadas.context.fraud.FraudPattern
import com.app.dectectarllamadas.context.fraud.FraudTrafficLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class AlertDispatcherTest {
    /** Manual clock + scheduler: tasks run only when time is advanced. */
    private class FakeScheduler : TaskScheduler {
        var now = 1_000_000L
        private val queue = mutableListOf<Pair<Long, () -> Unit>>()
        val delays = mutableListOf<Long>()
        override fun schedule(delayMs: Long, task: () -> Unit) { delays += delayMs; queue += (now + delayMs) to task }
        override fun shutdown() = Unit // graceful: queued work still runs
        fun advance(ms: Long = 0) {
            val target = now + ms
            while (true) {
                val next = queue.filter { it.first <= target }.minByOrNull { it.first } ?: break
                queue.remove(next); now = maxOf(now, next.first); next.second()
            }
            now = target
        }
    }

    private class FakeSender : AlertSender {
        val sent = mutableListOf<Pair<String, String>>()
        var results: (String) -> SendResult = { SendResult.Sent }
        override fun sendText(token: String, to: String, body: String): SendResult {
            sent += to to body
            return results(to)
        }
    }

    private val scheduler = FakeScheduler()
    private val sender = FakeSender()
    private val rosa = AlertRecipient("Rosa", "hija", "51911111111")
    private val juan = AlertRecipient("Juan", "sobrino", "51922222222")
    private var config: AlertConfig? = AlertConfig("tok", AlertThreshold.RED_ONLY, listOf(rosa, juan), "Carmen Prueba")
    private var transcriptText = "necesito su clave del banco"
    private val events = mutableListOf<AlertEvent>()
    private val dispatcher = AlertDispatcher(
        sender = sender,
        config = { config },
        origin = { CallOrigin("51987654321", 0L, CallDirection.INCOMING, active = true) },
        transcript = { transcriptText },
        clock = { scheduler.now },
        scheduler = scheduler,
        timeZone = TimeZone.getTimeZone("America/Lima"),
        listener = { events += it },
    )

    private fun publish(light: FraudTrafficLight, indicators: List<String> = listOf("Pide claves"),
                        patterns: List<FraudPattern> = listOf(FraudPattern.CREDENTIAL_HARVEST)) {
        dispatcher.onPublication(light, patterns, indicators)
        scheduler.advance()
    }

    @Test fun redOnlyIgnoresYellowAndSendsRedOncePerRecipient() {
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.YELLOW)
        assertTrue(sender.sent.isEmpty())
        publish(FraudTrafficLight.RED)
        publish(FraudTrafficLight.RED)
        publish(FraudTrafficLight.YELLOW)
        publish(FraudTrafficLight.RED)
        assertEquals(listOf("51911111111", "51922222222"), sender.sent.map { it.first })
        assertTrue(sender.sent.all { it.second.contains("Nivel: ROJO (alto riesgo)") })
    }

    @Test fun yellowThresholdSendsYellowThenEscalatesToRedOnce() {
        config = config!!.copy(threshold = AlertThreshold.YELLOW_AND_RED, recipients = listOf(rosa))
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.YELLOW)
        publish(FraudTrafficLight.YELLOW)
        publish(FraudTrafficLight.RED)
        publish(FraudTrafficLight.YELLOW)
        publish(FraudTrafficLight.RED)
        assertEquals(2, sender.sent.size)
        assertTrue(sender.sent[0].second.contains("AMARILLO (posible estafa)"))
        assertTrue(sender.sent[1].second.contains("ROJO (alto riesgo)"))
    }

    @Test fun greenNeverSends() {
        config = config!!.copy(threshold = AlertThreshold.YELLOW_AND_RED)
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.GREEN)
        assertTrue(sender.sent.isEmpty())
        assertEquals(AlertStatus.Idle, dispatcher.status.value)
    }

    @Test fun newSessionAllowsAnotherAlertButSameKeyDoesNotReset() {
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        assertEquals(2, sender.sent.size)
        dispatcher.beginSession("call-2")
        assertEquals(AlertStatus.Idle, dispatcher.status.value)
        publish(FraudTrafficLight.RED)
        assertEquals(4, sender.sent.size)
    }

    @Test fun sendingNeverRunsOnTheCallerThread() {
        dispatcher.beginSession("call-1")
        dispatcher.onPublication(FraudTrafficLight.RED, emptyList(), emptyList())
        assertTrue(sender.sent.isEmpty())
        assertTrue(dispatcher.status.value is AlertStatus.Sending)
        scheduler.advance()
        assertEquals(2, sender.sent.size)
    }

    @Test fun retriesTransientFailuresWithBackoffUpToThreeAttempts() {
        config = config!!.copy(recipients = listOf(rosa))
        sender.results = { SendResult.Failed(FailureReason.SERVER, "Whapi.Cloud no responde.", true) }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        assertEquals(1, sender.sent.size)
        scheduler.advance(1_999); assertEquals(1, sender.sent.size)
        scheduler.advance(1); assertEquals(2, sender.sent.size)
        scheduler.advance(7_999); assertEquals(2, sender.sent.size)
        scheduler.advance(1); assertEquals(3, sender.sent.size)
        scheduler.advance(60_000); assertEquals(3, sender.sent.size)
        val status = dispatcher.status.value as AlertStatus.Failed
        assertEquals("Whapi.Cloud no responde.", status.message)
        assertEquals(listOf(0L, 2_000L, 8_000L), scheduler.delays)
    }

    @Test fun recoversAfterANetworkErrorOnRetry() {
        config = config!!.copy(recipients = listOf(rosa))
        var calls = 0
        sender.results = { if (calls++ == 0) SendResult.Failed(FailureReason.NETWORK, "sin red", true) else SendResult.Sent }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        scheduler.advance(2_000)
        val status = dispatcher.status.value as AlertStatus.Sent
        assertEquals(1, status.delivered)
        assertEquals(1, status.total)
    }

    @Test fun doesNotRetryPermanentFailures() {
        sender.results = { SendResult.Failed(FailureReason.UNAUTHORIZED, "token malo", false) }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        scheduler.advance(60_000)
        assertEquals(2, sender.sent.size)
        assertEquals("token malo", (dispatcher.status.value as AlertStatus.Failed).message)
    }

    @Test fun partialDeliveryCountsAsSent() {
        sender.results = { to -> if (to == "51911111111") SendResult.Sent else SendResult.Failed(FailureReason.FORBIDDEN, "no", false) }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        val status = dispatcher.status.value as AlertStatus.Sent
        assertEquals(1, status.delivered)
        assertEquals(2, status.total)
        assertEquals(AlertLevel.RED, status.level)
        assertEquals(scheduler.now, status.atMillis)
    }

    @Test fun missingTokenOrRecipientsReportsFailureWithoutSending() {
        config = config!!.copy(token = "")
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        assertTrue(sender.sent.isEmpty())
        assertEquals(AlertDispatcher.NO_TOKEN_MESSAGE, (dispatcher.status.value as AlertStatus.Failed).message)

        config = AlertConfig("tok", AlertThreshold.RED_ONLY, emptyList(), "Carmen")
        dispatcher.beginSession("call-2")
        publish(FraudTrafficLight.RED)
        assertTrue(sender.sent.isEmpty())
        assertEquals(AlertDispatcher.NO_RECIPIENTS_MESSAGE, (dispatcher.status.value as AlertStatus.Failed).message)
    }

    @Test fun messageIsPersonalizedPerRecipientWithOriginPatternAndTranscript() {
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED, listOf("Pide claves"))
        val (toRosa, toJuan) = sender.sent
        assertEquals("51911111111", toRosa.first)
        assertTrue(toRosa.second.startsWith("Hola Rosa:\n"))
        assertTrue(toJuan.second.startsWith("Hola Juan:\n"))
        assertTrue(toRosa.second.contains("Llamada de: +51 987 654 321"))
        assertTrue(toRosa.second.contains("- le están pidiendo claves o códigos"))
        assertTrue(toRosa.second.contains("\"necesito su clave del banco\""))
        assertTrue(toRosa.second.contains("llama ahora a Carmen Prueba por otra línea"))
    }

    @Test fun longTranscriptIsSentAsOrderedFollowUpsPerRecipient() {
        config = config!!.copy(recipients = listOf(rosa))
        transcriptText = (1..400).joinToString(" ") { "Frase número $it del que llama." }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        assertTrue(sender.sent.size >= 3)
        assertTrue(sender.sent[0].second.startsWith("Hola Rosa:"))
        sender.sent.drop(1).forEachIndexed { i, (_, body) -> assertTrue(body.startsWith("Transcripción (${i + 1}/")) }
        val delivery = events.filterIsInstance<AlertEvent.Delivery>().single()
        assertEquals(sender.sent.size, delivery.messagesSent)
        assertEquals(sender.sent.size, delivery.messagesTotal)
        assertTrue(delivery.delivered)
    }

    @Test fun retriesApplyPerMessageAndAFailedFollowUpStillCountsTheAlertAsDelivered() {
        config = config!!.copy(recipients = listOf(rosa))
        transcriptText = (1..400).joinToString(" ") { "Frase número $it del que llama." }
        sender.results = { _ -> if (sender.sent.size == 1) SendResult.Sent else SendResult.Failed(FailureReason.SERVER, "caído", true) }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        scheduler.advance(60_000)
        // 1 alert + 3 attempts of the first transcript part, then stop.
        assertEquals(4, sender.sent.size)
        val delivery = events.filterIsInstance<AlertEvent.Delivery>().single()
        assertTrue(delivery.delivered)
        assertEquals(1, delivery.messagesSent)
        assertEquals("caído", delivery.error)
        assertTrue(dispatcher.status.value is AlertStatus.Sent)
    }

    @Test fun reportsDeliveriesAndSkipsToTheListener() {
        sender.results = { to -> if (to == rosa.phoneDigits) SendResult.Sent else SendResult.Failed(FailureReason.FORBIDDEN, "no", false) }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        val deliveries = events.filterIsInstance<AlertEvent.Delivery>().sortedBy { it.recipient.name }
        assertEquals(listOf("Juan", "Rosa"), deliveries.map { it.recipient.name })
        assertEquals(listOf(false, true), deliveries.map { it.delivered })
        assertEquals("no", deliveries[0].error)
        assertTrue(deliveries.all { it.sessionKey == "call-1" && it.level == AlertLevel.RED })

        config = config!!.copy(token = "")
        dispatcher.beginSession("call-2")
        publish(FraudTrafficLight.RED)
        val skipped = events.filterIsInstance<AlertEvent.Skipped>().single()
        assertEquals("call-2", skipped.sessionKey)
        assertEquals(AlertDispatcher.NO_TOKEN_MESSAGE, skipped.reason)
    }

    @Test fun closeStopsNewAlertsButLetsPendingRetriesFinish() {
        config = config!!.copy(recipients = listOf(rosa))
        var calls = 0
        sender.results = { if (calls++ == 0) SendResult.Failed(FailureReason.SERVER, "x", true) else SendResult.Sent }
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED)
        dispatcher.close()
        scheduler.advance(2_000)
        assertEquals(2, sender.sent.size)
        assertTrue(dispatcher.status.value is AlertStatus.Sent)
        dispatcher.beginSession("call-2")
        publish(FraudTrafficLight.RED)
        scheduler.advance(60_000)
        assertEquals(2, sender.sent.size)
    }
}
