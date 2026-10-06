package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import org.junit.Assert.*
import org.junit.Test

class ContextAssessmentPresentationTest {
    @Test fun noIndicationsCannotOverruleInsufficientEvidence() {
        val assessment=ContextAssessment(risk=ContextRisk.NO_INDICATIONS,sufficiency=ContextSufficiency.INSUFFICIENT)
        assertTrue(assessment.summary.lineSequence().first().contains("Información insuficiente"))
        assertTrue(assessment.summary.contains("no permite descartar riesgo"))
        assertFalse(assessment.summary.contains("Sin indicios observados"))
        assertEquals(ContextRisk.NO_INDICATIONS,assessment.risk)
        assertEquals(ContextSufficiency.INSUFFICIENT,assessment.sufficiency)
    }

    @Test fun incompleteCaptureIsNotDisplayedAsSafeAbsence() {
        val assessment=ContextAssessment(risk=ContextRisk.NO_INDICATIONS,sufficiency=ContextSufficiency.INCOMPLETE,
            limitations=listOf("Hueco en captura"))
        assertTrue(assessment.summary.lineSequence().first().contains("Información insuficiente"))
        assertTrue(assessment.summary.contains("Captura incompleta"))
        assertTrue(assessment.summary.contains("Hueco en captura"))
        assertFalse(assessment.summary.contains("Sin indicios observados"))
    }

    @Test fun partialEvidenceWithoutPatternRemainsInconclusive() {
        val assessment=ContextAssessment(risk=ContextRisk.NO_INDICATIONS,sufficiency=ContextSufficiency.PARTIAL)
        assertTrue(assessment.summary.lineSequence().first().contains("Evidencia parcial"))
        assertTrue(assessment.summary.contains("sin conclusión sobre el riesgo"))
        assertFalse(assessment.summary.contains("Sin indicios observados"))
    }

    @Test fun evenConvergentNoPatternDoesNotCertifySafety() {
        val assessment=ContextAssessment(risk=ContextRisk.NO_INDICATIONS,sufficiency=ContextSufficiency.CONVERGENT)
        assertTrue(assessment.summary.contains("Sin patrón detectado en el texto evaluado"))
        assertTrue(assessment.summary.contains("no acredita seguridad"))
        assertTrue(assessment.summary.contains("SHADOW"))
        assertTrue(assessment.summary.contains("No determina legitimidad, no bloquea y no identifica robocalls"))
    }

    @Test fun limitedCoveragePreservesExistingWarningAndRawEvidence() {
        val evidence=ContextEvidence("Solicitud", "Texto literal",0,100,false)
        val assessment=ContextAssessment(risk=ContextRisk.ELEVATED,sufficiency=ContextSufficiency.INCOMPLETE,evidence=listOf(evidence))
        assertTrue(assessment.summary.lineSequence().first().contains("Información insuficiente"))
        assertTrue(assessment.summary.contains("Sospecha elevada en el texto disponible"))
        assertTrue(assessment.summary.contains("Texto literal"))
        assertEquals(ContextRisk.ELEVATED,assessment.risk)
        assertEquals(listOf(evidence),assessment.evidence)
    }

    @Test fun completeDrainedSnapshotWithGapCannotProduceReassuringHeading() {
        val session=MelSession(900,1)
        val snapshot=ContextSnapshot(session,1,
            listOf(ContextEvent.Revision(session,1,0,100,"Hoy compré pan.",false,"synthetic",0,0)),
            unknownReasons=listOf("gap"),ended=true,incomplete=true,resultsComplete=true,
            unknownRanges=listOf(ContextEvent.Unknown(session,1,"gap",offset=100,endOffset=200)))
        val assessment=ContextRuleClassifier().evaluate(snapshot)
        assertTrue(assessment.summary.lineSequence().first().contains("Información insuficiente"))
        assertFalse(assessment.summary.contains("Sin indicios observados"))
    }
}
