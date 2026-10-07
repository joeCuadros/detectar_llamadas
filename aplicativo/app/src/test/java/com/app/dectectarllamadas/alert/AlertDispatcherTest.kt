package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.call.CallOrigin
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
    private var config: AlertConfig? = AlertConfig("tok", AlertThreshold.RED_ONLY, listOf("51911111111", "51922222222"), "Rosa Prueba")
    private val dispatcher = AlertDispatcher(
        sender = sender,
        config = { config },
        origin = { CallOrigin("51987654321", 0L, CallDirection.INCOMING, active = true) },
        transcript = { "necesito su clave del banco" },
        clock = { scheduler.now },
        scheduler = scheduler,
        timeZone = TimeZone.getTimeZone("America/Lima"),
    )

    private fun publish(light: FraudTrafficLight, indicators: List<String> = listOf("Pide claves")) {
        dispatcher.onPublication(light, indicators)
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
        assertTrue(sender.sent.all { it.second.contains("Nivel: ALTO RIESGO (rojo)") })
    }

    @Test fun yellowThresholdSendsYellowThenEscalatesToRedOnce() {
        config = config!!.copy(threshold = AlertThreshold.YELLOW_AND_RED, recipients = listOf("51911111111"))
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.YELLOW)
        publish(FraudTrafficLight.YELLOW)
        publish(FraudTrafficLight.RED)
        publish(FraudTrafficLight.YELLOW)
        publish(FraudTrafficLight.RED)
        assertEquals(2, sender.sent.size)
        assertTrue(sender.sent[0].second.contains("POSIBLE FRAUDE (amarillo)"))
        assertTrue(sender.sent[1].second.contains("ALTO RIESGO (rojo)"))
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
        dispatcher.onPublication(FraudTrafficLight.RED, emptyList())
        assertTrue(sender.sent.isEmpty())
        assertTrue(dispatcher.status.value is AlertStatus.Sending)
        scheduler.advance()
        assertEquals(2, sender.sent.size)
    }

    @Test fun retriesTransientFailuresWithBackoffUpToThreeAttempts() {
        config = config!!.copy(recipients = listOf("51911111111"))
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
        config = config!!.copy(recipients = listOf("51911111111"))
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

        config = AlertConfig("tok", AlertThreshold.RED_ONLY, emptyList(), "Rosa")
        dispatcher.beginSession("call-2")
        publish(FraudTrafficLight.RED)
        assertTrue(sender.sent.isEmpty())
        assertEquals(AlertDispatcher.NO_RECIPIENTS_MESSAGE, (dispatcher.status.value as AlertStatus.Failed).message)
    }

    @Test fun messageCarriesOriginTranscriptAndIndicators() {
        dispatcher.beginSession("call-1")
        publish(FraudTrafficLight.RED, listOf("Pide claves"))
        val body = sender.sent.first().second
        assertTrue(body.contains("Llamada de: +51 987 654 321"))
        assertTrue(body.contains("Indicios: Pide claves"))
        assertTrue(body.contains("\"necesito su clave del banco\""))
        assertTrue(body.contains("Llama a Rosa Prueba para verificar."))
    }

    @Test fun closeStopsNewAlertsButLetsPendingRetriesFinish() {
        config = config!!.copy(recipients = listOf("51911111111"))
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
