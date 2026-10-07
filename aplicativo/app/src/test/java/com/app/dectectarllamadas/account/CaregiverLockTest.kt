package com.app.dectectarllamadas.account

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaregiverLockTest {
    private var now = 1_000L
    private val lock = CaregiverLock(clock = { now })

    @Test fun startsLocked() = assertFalse(lock.isUnlocked())

    @Test fun unlockLastsFiveMinutes() {
        lock.unlock()
        now += CaregiverLock.UNLOCK_DURATION_MS - 1
        assertTrue(lock.isUnlocked())
        now += 1
        assertFalse(lock.isUnlocked())
    }

    @Test fun goingToBackgroundRelocks() {
        lock.unlock()
        lock.onAppBackgrounded()
        assertFalse(lock.isUnlocked())
    }

    @Test fun explicitLockRelocks() {
        lock.unlock()
        lock.lock()
        assertFalse(lock.isUnlocked())
    }

    @Test fun clockGoingBackwardsDoesNotExtendUnlock() {
        lock.unlock()
        now -= 10
        assertFalse(lock.isUnlocked())
    }
}
