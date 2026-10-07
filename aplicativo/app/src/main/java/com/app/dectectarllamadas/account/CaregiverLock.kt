package com.app.dectectarllamadas.account

/**
 * Gate for the caregiver areas (Familia, Ajustes). An unlock lasts [UNLOCK_DURATION_MS] or until
 * the app goes to the background, whichever comes first. Use a monotonic clock in production.
 */
class CaregiverLock(private val clock: () -> Long) {
    private var unlockedAt: Long? = null

    @Synchronized fun unlock() { unlockedAt = clock() }

    @Synchronized fun lock() { unlockedAt = null }

    fun onAppBackgrounded() = lock()

    @Synchronized fun isUnlocked(): Boolean {
        val since = unlockedAt ?: return false
        val elapsed = clock() - since
        return elapsed in 0 until UNLOCK_DURATION_MS
    }

    companion object {
        const val UNLOCK_DURATION_MS = 5 * 60 * 1000L
    }
}
