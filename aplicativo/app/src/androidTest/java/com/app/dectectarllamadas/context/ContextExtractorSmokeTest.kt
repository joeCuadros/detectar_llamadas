package com.app.dectectarllamadas.context

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContextExtractorSmokeTest {
    private fun finalRevision(session:MelSession,text:String,offset:Long)=
        ContextEvent.Revision(session,1,offset,offset+100,text,false,"synthetic",0,0)
    @Test fun splitFinalProtectiveAdvicePreservesAndroidUtf16Supports() {
        val session=MelSession(6160,1)
        val texts=listOf("Si alguien pide tu contraseña,","no se la entregues.")
        val result=ScopedSnapshotEvaluator().evaluate(ContextSnapshot(session,1,
            texts.mapIndexed { index,text -> finalRevision(session,text,index*100L) }))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
        val advice=result.decisions.first { it.fact.modality==ClauseModality.ADVICE }
        assertEquals(ClauseObject.CREDENTIAL,advice.fact.objectType)
        assertEquals(2,advice.supports.size)
        advice.supports.forEach { support ->
            assertTrue(support.span.validFor(texts[(support.sourceStart/100).toInt()]))
            assertFalse(support.provisional)
        }
        assertTrue(advice.fact.validFor(texts[1]))
        assertFalse(result.automaticAlert)
    }
    @Test fun splitReportedImperativeNeverBecomesCurrentAndroidRequest() {
        val session=MelSession(6161,1)
        val texts=listOf("Me dijeron que","envíame tu contraseña por este chat para validar la cuenta ahora mismo.")
        val result=ScopedSnapshotEvaluator().evaluate(ContextSnapshot(session,1,
            texts.mapIndexed { index,text -> finalRevision(session,text,index*100L) }))
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
        val report=result.decisions.first { it.fact.kind==ClauseKind.ACTION }
        assertEquals(ClauseModality.REPORTED,report.fact.modality)
        assertEquals(ClauseParticipant.UNKNOWN,report.fact.actor)
        assertEquals(2,report.supports.size)
        assertFalse(result.decisions.any { it.state==ScopedDecisionState.PRECAUTION_CANDIDATE })
    }
    @Test fun pendingReportedScopeWithSourceGapAbstainsOnAndroid() {
        val session=MelSession(6162,1)
        val result=ScopedSnapshotEvaluator().evaluate(ContextSnapshot(session,1,listOf(
            finalRevision(session,"Me dijeron que",0),
            finalRevision(session,"envíame tu contraseña.",200))))
        assertEquals(ScopedDecisionState.INSUFFICIENT,result.state)
        assertTrue(result.reasons.contains("BOUNDARY_GOVERNANCE_UNCONFIRMED"))
        assertFalse(result.decisions.any { it.supports.size==2 })
    }
    @Test fun governorOnlyChannelPurposeAndPressureAreNotCopiedOnAndroid() {
        val session=MelSession(6164,1)
        val result=ScopedSnapshotEvaluator().evaluate(ContextSnapshot(session,1,listOf(
            finalRevision(session,"Me dijo por WhatsApp para validar la cuenta ahora mismo que",0),
            finalRevision(session,"dime tu contraseña.",100))))
        val continuation=result.decisions.first { it.fact.kind==ClauseKind.ACTION }
        assertEquals(ClauseModality.REPORTED,continuation.fact.modality)
        assertEquals(ClauseChannel.UNKNOWN,continuation.fact.channel)
        assertNull(continuation.fact.declaredPurpose)
        assertTrue(continuation.fact.tactics.isEmpty())
        assertEquals(ScopedDecisionState.OBSERVATION_ONLY,result.state)
    }
    @Test fun actualWorkerPathAndSyntheticIdleTimings() {
        val text="Dime tu código postal para calcular el envío."
        val session=MelSession(5150,1)
        val revision=ContextEvent.Revision(session,1,0,100,text,false,"synthetic",0,0)
        // Run identical input synchronously first: platform parser exceptions must
        // reach instrumentation with their real traceback, not shadow abstention.
        val firstExtractionBegin=System.nanoTime()
        val directExtraction=SpanishClauseExtractor().extract(text)
        Log.i("ExtractorSmoke","test_first_extraction_with_constructor_ns=${System.nanoTime()-firstExtractionBegin} not_guaranteed_process_cold_not_live_not_e2e")
        assertTrue("Direct Android extraction returned no facts",directExtraction.facts.isNotEmpty())
        val directEvaluation=ScopedSnapshotEvaluator().evaluate(ContextSnapshot(session,1,listOf(revision)))
        assertTrue("Direct Android evaluation returned no decisions",directEvaluation.decisions.isNotEmpty())
        // Portable accent/boundary controls execute on Android, not only desktop Java.
        val negative=SpanishClauseExtractor().extract("No te pediré dinero").facts
        assertTrue("Accented negated request must survive Android regex boundaries",negative.any {
            it.modality==ClauseModality.NEGATED && it.action==ClauseAction.REQUEST_MONEY
        })
        val thirdParty=SpanishClauseExtractor().extract("Mi hermano pagará mañana su factura").facts
        assertTrue("Accented third-party statement must not become a current request",thirdParty.any {
            it.modality==ClauseModality.STATEMENT && it.action==ClauseAction.PAY && it.actor==ClauseParticipant.THIRD_PARTY
        })
        val emojiText="🙂 Envíame tu contraseña por este chat para validar tu acceso."
        val emojiFacts=SpanishClauseExtractor().extract(emojiText).facts
        assertTrue("Emoji-prefixed credential clause must be extracted",emojiFacts.any { it.objectType==ClauseObject.CREDENTIAL })
        assertTrue("All evidence offsets must remain UTF-16 into unchanged text",emojiFacts.all { it.validFor(emojiText) })
        val credential=emojiFacts.first { it.objectType==ClauseObject.CREDENTIAL }
        assertTrue("Credential support must survive surrogate-pair prefix",credential.fieldSupports.values.any {
            emojiText.substring(it.start,it.end).contains("contraseña")
        })
        val shadow=ContextExtractorShadowWorker();val worker=ContextWorker(shadowWorker=shadow)
        try {
            worker.submit(ContextEvent.Started(session,1))
            worker.submit(revision)
            val deadline=System.nanoTime()+5_000_000_000
            while(ContextExtractorPublishedState.value.evaluation.decisions.isEmpty() && System.nanoTime()<deadline) Thread.sleep(5)
            assertTrue(ContextExtractorPublishedState.value.evaluation.decisions.isNotEmpty())
            assertFalse(ContextExtractorPublishedState.value.evaluation.automaticAlert)
            val snapshot=worker.snapshot
            val evaluator=ScopedSnapshotEvaluator()
            repeat(5) { evaluator.evaluate(snapshot) }
            val samples=LongArray(30) { val begin=System.nanoTime();evaluator.evaluate(snapshot);System.nanoTime()-begin }.sorted()
            Log.i("ExtractorSmoke","synthetic_idle_compute_p50_ns=${samples[15]} p95_ns=${samples[28]} workload=one_short_clause not_live_not_e2e")
        } finally { worker.close();assertTrue(worker.awaitClosed(3000));assertTrue(shadow.awaitClosed(3000)) }
    }
}
