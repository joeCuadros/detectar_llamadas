package com.app.dectectarllamadas.alert

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AlertLevel { YELLOW, RED }

/** Which traffic-light level triggers the family alert. */
enum class AlertThreshold { RED_ONLY, YELLOW_AND_RED }

/** A family member who receives the WhatsApp alert, addressed by name. */
data class AlertRecipient(val name: String, val relationship: String, val phoneDigits: String)

/** Facts about the call at trigger time. [patterns] are the matched fraud patterns, strongest first. */
internal data class AlertContent(
    val level: AlertLevel,
    val callerNumber: String?,
    val atMillis: Long,
    val patterns: List<com.app.dectectarllamadas.context.fraud.FraudPattern>,
    val indicators: List<String>,
    val transcript: String,
    val protectedName: String,
)

/** Everything the dispatcher needs at trigger time, read fresh for every alert. */
data class AlertConfig(
    val token: String,
    val threshold: AlertThreshold,
    val recipients: List<AlertRecipient>,
    val protectedName: String,
)

/** Per-call alert outcomes, reported to the call history. */
sealed interface AlertEvent {
    val sessionKey: String
    val level: AlertLevel

    /** No message left the phone (missing API key or no recipients). */
    data class Skipped(override val sessionKey: String, override val level: AlertLevel, val atMillis: Long,
        val reason: String) : AlertEvent

    /**
     * Final outcome for one recipient. [delivered] means the alert message itself arrived; follow-up
     * transcript parts may still have failed ([messagesSent] < [messagesTotal], [error] set).
     */
    data class Delivery(override val sessionKey: String, override val level: AlertLevel, val recipient: AlertRecipient,
        val atMillis: Long, val messagesSent: Int, val messagesTotal: Int, val error: String?) : AlertEvent {
        val delivered: Boolean get() = messagesSent > 0
    }
}

sealed interface AlertStatus {
    data object Idle : AlertStatus
    data class Sending(val level: AlertLevel, val atMillis: Long) : AlertStatus
    data class Sent(val level: AlertLevel, val atMillis: Long, val delivered: Int, val total: Int) : AlertStatus
    data class Failed(val level: AlertLevel, val atMillis: Long, val message: String) : AlertStatus
}

/** Process-wide last alert status, written by the service-owned dispatcher, read by the UI. */
object AlertPublishedState {
    internal val mutable = MutableStateFlow<AlertStatus>(AlertStatus.Idle)
    val status: StateFlow<AlertStatus> = mutable.asStateFlow()
}
