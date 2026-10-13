package com.app.dectectarllamadas.history

import com.app.dectectarllamadas.call.CallDirection

/** Traffic light as stored in the history. UNKNOWN: calls imported from transcripts only. */
enum class HistoryLight {
    GREEN, YELLOW, RED, UNKNOWN;

    internal val rank: Int get() = when (this) { UNKNOWN -> -1; GREEN -> 0; YELLOW -> 1; RED -> 2 }
}

/** The light (and the matched pattern names) from [atMillis] on. */
data class LightChange(val atMillis: Long, val light: HistoryLight, val patterns: List<String>)

enum class AlertOutcome {
    SENT,
    /** The alert arrived but some transcript follow-ups did not. */
    PARTIAL,
    FAILED,
}

/** Final result of the WhatsApp alert for one family member. */
data class AlertAttempt(
    val recipientName: String,
    val phoneDigits: String,
    val level: HistoryLight,
    val atMillis: Long,
    val outcome: AlertOutcome,
    val error: String?,
)

/**
 * One call session as remembered by the app. Transcripts are not copied: [transcriptFile] names the
 * Whisper file in `files/transcripts`. [patterns] are FraudPattern names, kept as text so old records
 * survive renames.
 */
data class CallRecord(
    val id: String,
    val boot: Long?,
    val session: Long?,
    val startedAt: Long,
    val endedAt: Long?,
    val callerNumber: String?,
    val direction: CallDirection?,
    val lightChanges: List<LightChange> = emptyList(),
    val alerts: List<AlertAttempt> = emptyList(),
    val alertSkipped: String? = null,
    val transcriptFile: String? = null,
    val coverageIncomplete: Boolean = false,
    val finalized: Boolean = false,
    val imported: Boolean = false,
) {
    val finalLight: HistoryLight get() = lightChanges.lastOrNull()?.light ?: HistoryLight.UNKNOWN
    val maxLight: HistoryLight get() = lightChanges.maxByOrNull { it.light.rank }?.light ?: HistoryLight.UNKNOWN
    /** First time the worst light was reached. */
    val maxLightAt: Long? get() = lightChanges.firstOrNull { it.light == maxLight }?.atMillis
    val patterns: List<String> get() = lightChanges.flatMap { it.patterns }.distinct()
}
