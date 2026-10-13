package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.call.CallOrigin
import com.app.dectectarllamadas.context.fraud.FraudPattern
import com.app.dectectarllamadas.context.fraud.FraudTrafficLight
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Delayed task seam: production uses one background thread, tests a manual clock. */
interface TaskScheduler {
    fun schedule(delayMs: Long, task: () -> Unit)
    fun shutdown()
}

class ExecutorTaskScheduler(
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "FamilyAlert").apply { isDaemon = true }
    },
) : TaskScheduler {
    override fun schedule(delayMs: Long, task: () -> Unit) {
        if (!executor.isShutdown) executor.schedule({ runCatching(task) }, delayMs, TimeUnit.MILLISECONDS)
    }
    /** Graceful: already scheduled sends and retries still run, new work is refused. */
    override fun shutdown() = executor.shutdown()
}

/**
 * Sends the family WhatsApp alert once per call session when the traffic light reaches the
 * configured threshold. With [AlertThreshold.YELLOW_AND_RED] an escalation YELLOW -> RED sends a
 * second message; otherwise only RED sends. Each recipient gets its own personalized messages (the
 * alert, then transcript parts when it is long), sent in order; every message gets up to
 * [MAX_ATTEMPTS] attempts with [BACKOFF_MS] delays on retryable failures. All network work runs on
 * [scheduler], never on the caller thread. Final outcomes are reported to [listener].
 */
internal class AlertDispatcher(
    private val sender: AlertSender,
    private val config: () -> AlertConfig?,
    private val origin: () -> CallOrigin?,
    private val transcript: () -> String,
    private val clock: () -> Long,
    private val scheduler: TaskScheduler,
    private val timeZone: TimeZone = TimeZone.getDefault(),
    private val mutableStatus: MutableStateFlow<AlertStatus> = MutableStateFlow(AlertStatus.Idle),
    private val listener: (AlertEvent) -> Unit = {},
) {
    val status: StateFlow<AlertStatus> = mutableStatus.asStateFlow()

    private val lock = Any()
    private var sessionKey: String? = null
    private var sentRank = 0
    private var dispatchId = 0L
    private var closed = false

    /** Identity of the current call. A different key re-arms the alert; the same key is a no-op. */
    fun beginSession(key: String) = synchronized(lock) {
        if (key == sessionKey) return@synchronized
        sessionKey = key
        sentRank = 0
        dispatchId++
        mutableStatus.value = AlertStatus.Idle
    }

    fun onPublication(light: FraudTrafficLight, patterns: List<FraudPattern>, indicators: List<String>) {
        val level = when (light) {
            FraudTrafficLight.GREEN -> return
            FraudTrafficLight.YELLOW -> AlertLevel.YELLOW
            FraudTrafficLight.RED -> AlertLevel.RED
        }
        val cfg = config()
        val threshold = cfg?.threshold ?: AlertThreshold.RED_ONLY
        val rank = rank(level)
        val now = clock()
        val id: Long
        val key: String
        synchronized(lock) {
            if (closed || rank < rank(threshold) || rank <= sentRank) return
            sentRank = rank
            id = ++dispatchId
            key = sessionKey.orEmpty()
            val problem = when {
                cfg == null || cfg.token.isBlank() -> NO_TOKEN_MESSAGE
                cfg.recipients.isEmpty() -> NO_RECIPIENTS_MESSAGE
                else -> null
            }
            if (problem != null) {
                mutableStatus.value = AlertStatus.Failed(level, now, problem)
                notify(AlertEvent.Skipped(key, level, now, problem))
                return
            }
            mutableStatus.value = AlertStatus.Sending(level, now)
        }
        cfg!!
        val content = AlertContent(level, origin()?.number, now, patterns, indicators, transcript(), cfg.protectedName)
        val dispatch = Dispatch(id, key, level, now, cfg.recipients.size)
        cfg.recipients.forEach { to ->
            val messages = AlertMessageFormatter.messages(content, to, timeZone)
            scheduler.schedule(0) { attempt(dispatch, cfg.token, Outbox(to, messages), 1) }
        }
    }

    /** Stops accepting new alerts. Sends and retries already scheduled still finish. */
    fun close() {
        synchronized(lock) { closed = true }
        scheduler.shutdown()
    }

    private class Dispatch(val id: Long, val key: String, val level: AlertLevel, val atMillis: Long, val total: Int) {
        var delivered = 0
        var finished = 0
        var lastFailure: String? = null
    }

    /** One recipient's ordered messages; [next] is the index being sent. */
    private class Outbox(val to: AlertRecipient, val messages: List<String>) {
        var next = 0
        var error: String? = null
    }

    private fun attempt(dispatch: Dispatch, token: String, box: Outbox, attempt: Int) {
        val result = sender.sendText(token, box.to.phoneDigits, box.messages[box.next])
        if (result is SendResult.Failed && result.retryable && attempt < MAX_ATTEMPTS) {
            scheduler.schedule(BACKOFF_MS[attempt - 1]) { attempt(dispatch, token, box, attempt + 1) }
            return
        }
        if (result == SendResult.Sent) {
            box.next++
            if (box.next < box.messages.size) {
                // Same task, not a new one: a stopped scheduler refuses new work, and the
                // follow-ups of an alert already being sent must still go out.
                attempt(dispatch, token, box, 1)
                return
            }
        } else {
            box.error = (result as SendResult.Failed).message
        }
        finish(dispatch, box)
    }

    private fun finish(dispatch: Dispatch, box: Outbox) {
        val event = AlertEvent.Delivery(dispatch.key, dispatch.level, box.to, clock(), box.next, box.messages.size, box.error)
        notify(event)
        synchronized(lock) {
            if (event.delivered) dispatch.delivered++ else dispatch.lastFailure = box.error
            dispatch.finished++
            if (dispatch.finished < dispatch.total || dispatch.id != dispatchId) return
            mutableStatus.value = if (dispatch.delivered > 0)
                AlertStatus.Sent(dispatch.level, dispatch.atMillis, dispatch.delivered, dispatch.total)
            else AlertStatus.Failed(dispatch.level, dispatch.atMillis, dispatch.lastFailure ?: GENERIC_FAILURE)
        }
    }

    private fun notify(event: AlertEvent) = runCatching { listener(event) }

    private fun rank(level: AlertLevel) = if (level == AlertLevel.RED) 2 else 1
    private fun rank(threshold: AlertThreshold) = if (threshold == AlertThreshold.RED_ONLY) 2 else 1

    companion object {
        const val MAX_ATTEMPTS = 3
        val BACKOFF_MS = longArrayOf(2_000L, 8_000L)
        const val NO_TOKEN_MESSAGE = "Falta la API key de wapi. Configúrala en Ajustes."
        const val NO_RECIPIENTS_MESSAGE = "No hay familiares marcados para recibir alertas."
        const val GENERIC_FAILURE = "No se pudo enviar el mensaje."
    }
}
