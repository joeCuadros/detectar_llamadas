package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.WhisperThreadBudget
import org.junit.Assert.assertEquals
import org.junit.Test

class WhisperThreadBudgetTest {
    @Test fun keepsConfiguredThreadsWhenAllCoresAreOnline() =
        assertEquals(8, WhisperThreadBudget.forJob(configured = 8, onlineCores = 8))

    @Test fun shrinksWhenTheSystemTakesCoresOffline() {
        // MIUI hot-unplugs cores when hot or low on battery; the job must run on what is left.
        assertEquals(6, WhisperThreadBudget.forJob(configured = 8, onlineCores = 6))
        assertEquals(1, WhisperThreadBudget.forJob(configured = 8, onlineCores = 1))
    }

    @Test fun neverReturnsLessThanOne() =
        assertEquals(1, WhisperThreadBudget.forJob(configured = 8, onlineCores = 0))
}
