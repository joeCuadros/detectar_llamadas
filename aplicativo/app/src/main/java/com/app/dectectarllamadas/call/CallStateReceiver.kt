package com.app.dectectarllamadas.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

/**
 * Manifest receiver for `android.intent.action.PHONE_STATE` (an exempt implicit broadcast).
 * Requires READ_PHONE_STATE; since Android 9 the number is only included when READ_CALL_LOG is
 * also granted, and the broadcast then arrives twice (with and without the number).
 */
class CallStateReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = PhoneState.parse(intent.getStringExtra(TelephonyManager.EXTRA_STATE)) ?: return
        // For outgoing calls the number is usually absent (no PROCESS_OUTGOING_CALLS); origin stays null-safe.
        CallOriginTracker.onPhoneState(state, intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER))
    }
}
