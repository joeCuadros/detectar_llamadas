package com.app.dectectarllamadas.call

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CallDirection { INCOMING, OUTGOING }

/** Who is on the line. [number] is null when Android does not share it (permission denied/hidden). */
data class CallOrigin(
    val number: String?,
    val startedAtMillis: Long,
    val direction: CallDirection,
    val active: Boolean,
)

enum class PhoneState {
    IDLE, RINGING, OFFHOOK;

    companion object {
        /** Parses TelephonyManager.EXTRA_STATE values ("IDLE", "RINGING", "OFFHOOK"). */
        fun parse(value: String?): PhoneState? = entries.firstOrNull { it.name == value }
    }
}

/** Pure state machine over PHONE_STATE broadcasts. Keeps the last call after hang-up as inactive. */
class CallOriginReducer {
    private var current: CallOrigin? = null
    private var pendingOutgoing: String? = null

    @Synchronized fun onOutgoingNumber(number: String?, nowMillis: Long) {
        pendingOutgoing = number.clean()
    }

    @Synchronized fun onPhoneState(state: PhoneState, number: String?, nowMillis: Long): CallOrigin? {
        val clean = number.clean()
        val previous = current
        current = when (state) {
            PhoneState.RINGING ->
                if (previous != null && previous.active && previous.direction == CallDirection.INCOMING)
                    previous.copy(number = previous.number ?: clean)
                else CallOrigin(clean, nowMillis, CallDirection.INCOMING, active = true)
            PhoneState.OFFHOOK ->
                if (previous != null && previous.active) previous.copy(number = previous.number ?: clean)
                else CallOrigin(clean ?: pendingOutgoing, nowMillis, CallDirection.OUTGOING, active = true)
                    .also { pendingOutgoing = null }
            PhoneState.IDLE -> previous?.copy(active = false)
        }
        return current
    }

    private fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() }
}

/** Process-wide call origin, fed by [CallStateReceiver]. */
object CallOriginTracker {
    private val reducer = CallOriginReducer()
    private val mutable = MutableStateFlow<CallOrigin?>(null)
    val origin: StateFlow<CallOrigin?> = mutable.asStateFlow()

    fun onPhoneState(state: PhoneState, number: String?, nowMillis: Long = System.currentTimeMillis()) {
        mutable.value = reducer.onPhoneState(state, number, nowMillis)
    }

    fun onOutgoingNumber(number: String?, nowMillis: Long = System.currentTimeMillis()) =
        reducer.onOutgoingNumber(number, nowMillis)
}
