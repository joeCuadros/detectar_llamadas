package com.app.dectectarllamadas

import com.app.dectectarllamadas.ui.screen.home.HomeBehaviorWarning
import com.app.dectectarllamadas.ui.screen.home.HomeState
import org.junit.Assert.*
import org.junit.Test

class HomeBehaviorWarningStateTest {
    private val warning=HomeBehaviorWarning("Presión observada","No confirma fraude",true)
    @Test fun concernDependsOnTypedWarnings() {
        assertFalse(HomeState(transcript="Precaución fraude riesgo").hasBehaviorConcern)
        assertTrue(HomeState(behaviorWarnings=listOf(warning)).hasBehaviorConcern)
    }
    @Test fun correctionOrResetClearsConcernWithoutChangingTranscript() {
        val active=HomeState(transcript="Texto original").withFraudObservations(listOf(warning))
        val corrected=active.withFraudObservations(emptyList())
        assertFalse(corrected.hasBehaviorConcern)
        assertEquals("Texto original",corrected.transcript)
        assertTrue(corrected.behaviorWarnings.isEmpty())
    }
    @Test fun replacementDoesNotAccumulateOldWarningsAndCopiesInputList() {
        val source=mutableListOf(warning)
        val active=HomeState().withFraudObservations(source)
        source.clear()
        assertEquals(1,active.behaviorWarnings.size)
        val final=warning.copy(heading="Final",revisable=false)
        val replaced=active.withFraudObservations(listOf(final))
        assertEquals(listOf(final),replaced.behaviorWarnings)
        assertFalse(replaced.behaviorWarnings.single().revisable)
    }
}
