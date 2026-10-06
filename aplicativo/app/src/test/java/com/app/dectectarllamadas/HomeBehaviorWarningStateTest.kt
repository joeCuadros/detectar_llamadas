package com.app.dectectarllamadas

import com.app.dectectarllamadas.ui.screen.home.HomeBehaviorWarning
import com.app.dectectarllamadas.ui.screen.home.HomeState
import org.junit.Assert.*
import org.junit.Test

class HomeBehaviorWarningStateTest {
    private val warning=HomeBehaviorWarning("Presión observada","No confirma fraude",true)
    @Test fun concernDependsOnTypedWarningsNotSummaryWords() {
        assertFalse(HomeState(extractorSummary="Precaución fraude riesgo").hasBehaviorConcern)
        assertTrue(HomeState(behaviorWarnings=listOf(warning)).hasBehaviorConcern)
    }
    @Test fun correctionOrResetClearsConcernWithoutChangingTranscript() {
        val active=HomeState(transcript="Texto original").withExtractorObservations("Pendiente",listOf(warning))
        val corrected=active.withExtractorObservations("Información insuficiente",emptyList())
        assertFalse(corrected.hasBehaviorConcern)
        assertEquals("Texto original",corrected.transcript)
        assertTrue(corrected.behaviorWarnings.isEmpty())
    }
    @Test fun replacementDoesNotAccumulateOldWarningsAndCopiesInputList() {
        val source=mutableListOf(warning)
        val active=HomeState().withExtractorObservations("Uno",source)
        source.clear()
        assertEquals(1,active.behaviorWarnings.size)
        val final=warning.copy(heading="Final",revisable=false)
        val replaced=active.withExtractorObservations("Dos",listOf(final))
        assertEquals(listOf(final),replaced.behaviorWarnings)
        assertFalse(replaced.behaviorWarnings.single().revisable)
    }
}
