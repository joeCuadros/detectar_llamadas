package com.app.dectectarllamadas.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallOriginReducerTest {
    private val reducer = CallOriginReducer()

    @Test fun idleWithoutCallIsNull() = assertNull(reducer.onPhoneState(PhoneState.IDLE, null, 5))

    @Test fun incomingCallCapturesNumberFromTheSecondBroadcast() {
        // Android 9+ delivers PHONE_STATE twice: once without number, once with it (READ_CALL_LOG granted).
        assertEquals(CallOrigin(null, 100, CallDirection.INCOMING, true), reducer.onPhoneState(PhoneState.RINGING, null, 100))
        assertEquals(CallOrigin("987654321", 100, CallDirection.INCOMING, true), reducer.onPhoneState(PhoneState.RINGING, "987654321", 101))
        assertEquals(CallOrigin("987654321", 100, CallDirection.INCOMING, true), reducer.onPhoneState(PhoneState.OFFHOOK, null, 200))
    }

    @Test fun hangUpKeepsTheLastOriginAsInactive() {
        reducer.onPhoneState(PhoneState.RINGING, "987654321", 100)
        val ended = reducer.onPhoneState(PhoneState.IDLE, null, 300)!!
        assertFalse(ended.active)
        assertEquals("987654321", ended.number)
    }

    @Test fun offhookWithoutRingingIsOutgoing() {
        val origin = reducer.onPhoneState(PhoneState.OFFHOOK, "+51987654321", 50)!!
        assertEquals(CallDirection.OUTGOING, origin.direction)
        assertEquals(50, origin.startedAtMillis)
        assertTrue(origin.active)
    }

    @Test fun outgoingNumberFromNewOutgoingCall() {
        reducer.onOutgoingNumber("987654321", 40)
        val origin = reducer.onPhoneState(PhoneState.OFFHOOK, null, 50)!!
        assertEquals("987654321", origin.number)
        assertEquals(CallDirection.OUTGOING, origin.direction)
    }

    @Test fun newCallReplacesThePreviousEndedOne() {
        reducer.onPhoneState(PhoneState.RINGING, "987654321", 100)
        reducer.onPhoneState(PhoneState.IDLE, null, 200)
        val next = reducer.onPhoneState(PhoneState.RINGING, null, 500)!!
        assertNull(next.number)
        assertEquals(500, next.startedAtMillis)
    }

    @Test fun blankNumberIsTreatedAsUnavailable() =
        assertNull(reducer.onPhoneState(PhoneState.RINGING, " ", 1)!!.number)

    @Test fun parsesTelephonyStateStrings() {
        assertEquals(PhoneState.RINGING, PhoneState.parse("RINGING"))
        assertEquals(PhoneState.OFFHOOK, PhoneState.parse("OFFHOOK"))
        assertEquals(PhoneState.IDLE, PhoneState.parse("IDLE"))
        assertNull(PhoneState.parse(null))
    }
}
