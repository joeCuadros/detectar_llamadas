package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.security.InMemorySecureStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertSettingsRepositoryTest {
    private val store = InMemorySecureStore()
    private val repo = AlertSettingsRepository(store)

    @Test fun defaultsToRedOnlyAndNoToken() {
        assertEquals(AlertThreshold.RED_ONLY, repo.threshold())
        assertNull(repo.token())
    }

    @Test fun persistsThresholdAndTrimmedToken() {
        repo.setThreshold(AlertThreshold.YELLOW_AND_RED)
        repo.setToken("  abc123  ")
        val reloaded = AlertSettingsRepository(store)
        assertEquals(AlertThreshold.YELLOW_AND_RED, reloaded.threshold())
        assertEquals("abc123", reloaded.token())
    }

    @Test fun blankTokenClearsIt() {
        repo.setToken("abc")
        repo.setToken("   ")
        assertNull(repo.token())
    }

    @Test fun unknownStoredThresholdFallsBackToRedOnly() {
        store.put(AlertSettingsRepository.KEY_THRESHOLD, "BLUE")
        assertEquals(AlertThreshold.RED_ONLY, repo.threshold())
    }

    @Test fun maskShowsOnlyTheLastFourCharacters() {
        assertEquals("", AlertSettingsRepository.mask(null))
        assertEquals("••••", AlertSettingsRepository.mask("abc"))
        assertEquals("••••••••7890", AlertSettingsRepository.mask("abcdef1234567890"))
    }
}
