package com.app.dectectarllamadas.alert

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AlertLevel { YELLOW, RED }

/** Which traffic-light level triggers the family alert. */
enum class AlertThreshold { RED_ONLY, YELLOW_AND_RED }

data class AlertContent(
    val level: AlertLevel,
    val callerNumber: String?,
    val atMillis: Long,
    val indicators: List<String>,
    val transcript: String,
    val protectedName: String,
)

/** Everything the dispatcher needs at trigger time, read fresh for every alert. */
data class AlertConfig(
    val token: String,
    val threshold: AlertThreshold,
    val recipients: List<String>,
    val protectedName: String,
)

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
