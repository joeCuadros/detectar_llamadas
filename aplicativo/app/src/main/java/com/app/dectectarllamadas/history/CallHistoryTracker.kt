package com.app.dectectarllamadas.history

import com.app.dectectarllamadas.alert.AlertEvent
import com.app.dectectarllamadas.alert.AlertLevel
import com.app.dectectarllamadas.call.CallOrigin

/**
 * Turns the service's call lifecycle into [CallRecord]s: one record per ESP32 call session,
 * updated when the light or its patterns change, when alerts finish, and finalized when the next
 * call starts or capture stops. Only real changes are written.
 */
class CallHistoryTracker(
    private val repository: CallHistoryRepository,
    private val clock: () -> Long,
    private val origin: () -> CallOrigin?,
    private val transcriptFor: (boot: Long, session: Long) -> String?,
) {
    private val lock = Any()
    private var current: String? = null
    private var lastLight: HistoryLight? = null
    private var lastPatterns: List<String> = emptyList()

    fun begin(boot: Long, session: Long) = synchronized(lock) {
        val id = sessionKey(boot, session)
        if (id == current) return@synchronized
        finishLocked()
        repository.closeInterrupted(exceptId = id)
        val now = clock()
        val active = origin()?.takeIf { it.active }
        repository.begin(CallRecord(
            id = id, boot = boot, session = session, startedAt = now, endedAt = null,
            callerNumber = active?.number, direction = active?.direction,
            lightChanges = listOf(LightChange(now, HistoryLight.GREEN, emptyList()))))
        current = id
        lastLight = HistoryLight.GREEN
        lastPatterns = emptyList()
    }

    fun onLight(light: HistoryLight, patterns: List<String>) = synchronized(lock) {
        val id = current ?: return@synchronized
        if (light == lastLight && patterns == lastPatterns) return@synchronized
        lastLight = light
        lastPatterns = patterns
        val now = clock()
        val caller = origin()?.takeIf { it.active }
        repository.update(id) { r ->
            r.copy(
                lightChanges = (r.lightChanges + LightChange(now, light, patterns)).takeLast(MAX_CHANGES),
                callerNumber = r.callerNumber ?: caller?.number,
                direction = r.direction ?: caller?.direction)
        }
    }

    fun onAlert(event: AlertEvent) {
        repository.update(event.sessionKey) { r ->
            when (event) {
                is AlertEvent.Skipped -> r.copy(alertSkipped = event.reason)
                is AlertEvent.Delivery -> r.copy(alerts = r.alerts + AlertAttempt(
                    event.recipient.name, event.recipient.phoneDigits, light(event.level), event.atMillis,
                    when {
                        !event.delivered -> AlertOutcome.FAILED
                        event.messagesSent < event.messagesTotal -> AlertOutcome.PARTIAL
                        else -> AlertOutcome.SENT
                    }, event.error))
            }
        }
    }

    /** The ESP32 ended the call. Late lights from the final transcription are still recorded. */
    fun end(boot: Long, session: Long, incomplete: Boolean) = synchronized(lock) {
        val id = sessionKey(boot, session)
        if (id != current) return@synchronized
        val now = clock()
        repository.update(id) { it.copy(endedAt = it.endedAt ?: now, coverageIncomplete = it.coverageIncomplete || incomplete) }
    }

    fun markIncomplete() = synchronized(lock) {
        current?.let { id -> repository.update(id) { it.copy(coverageIncomplete = true) } }
    }

    /** Capture stopped: closes the open call. */
    fun finish() = synchronized(lock) { finishLocked() }

    private fun finishLocked() {
        val id = current ?: return
        current = null
        lastLight = null
        val now = clock()
        repository.update(id) { r ->
            val file = r.transcriptFile ?: if (r.boot != null && r.session != null) runCatching { transcriptFor(r.boot, r.session) }.getOrNull() else null
            r.copy(endedAt = r.endedAt ?: now, finalized = true, transcriptFile = file)
        }
    }

    private fun light(level: AlertLevel) = if (level == AlertLevel.RED) HistoryLight.RED else HistoryLight.YELLOW

    companion object {
        private const val MAX_CHANGES = 64
        /** Same key the alert dispatcher uses for the call, so alert outcomes land on the right record. */
        fun sessionKey(boot: Long, session: Long) = "mel-$boot-$session"
    }
}
