package com.app.dectectarllamadas.context.extractor

import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.dectectarllamadas.context.fraud.CallRiskAccumulator
import com.app.dectectarllamadas.context.fraud.ContextualFraudWarning
import com.app.dectectarllamadas.context.fraud.FraudTrafficLight
import java.util.ArrayDeque
import java.util.Collections
import kotlin.concurrent.thread

/** Isolated bounded nonblocking snapshot queue. No callbacks or inference in offer. */
internal class ContextExtractorShadowWorker(private val capacity: Int=8,
    private val journal: ContextExtractorJournal?=null, startImmediately: Boolean=true,
    private val evaluate: (ContextSnapshot)->ScopedEvaluation = { ScopedSnapshotEvaluator().evaluate(it) }): AutoCloseable {
    private data class Pending(val snapshot: ContextSnapshot,val sequence: Long,val enqueueNs: Long,val degraded: Boolean)
    private val lock=Object()
    private val queue=ArrayDeque<Pending>()
    private val owner=Any()
    private var sequence=0L
    private var stopped=false
    private var generation=-1L
    private var session: com.app.dectectarllamadas.asr.MelSession?=null
    private var retired=mutableSetOf<com.app.dectectarllamadas.asr.MelSession>()
    private var coverageLost=false
    /** Touched only by the worker thread. */
    private val fraudAccumulator=CallRiskAccumulator()
    @Volatile var drops=0L; private set
    @Volatile var errors=0L; private set
    init { require(capacity>0); ContextExtractorPublishedState.claim(owner) }
    private val worker=thread(start=false,name="ClauseExtractorShadow",isDaemon=true) {
        try {
            while(true) {
                val pending=synchronized(lock) {
                    while(!stopped && queue.isEmpty()) lock.wait()
                    if(stopped) null else queue.removeFirst()
                } ?: break
                val begin=System.nanoTime()
                val baseResult=try {
                    val evaluated=evaluate(pending.snapshot)
                    if(pending.degraded || pending.snapshot.closed) insufficient() else freeze(evaluated)
                } catch(_: Exception) { errors++; insufficient() }
                // Call-level contextual fraud evidence: independent of the rule baseline and of its failures.
                val fraud=try { fraudAccumulator.update(pending.snapshot) } catch(_: Exception) { null }
                val result=fraud?.let { ContextualFraudWarning.from(it) }?.let { warning ->
                    baseResult.copy(behaviorWarnings=Collections.unmodifiableList((listOf(warning)+baseResult.behaviorWarnings).take(64)))
                } ?: baseResult
                val elapsed=System.nanoTime()-begin
                val accepted=ContextExtractorPublishedState.publish(owner,ExtractorPublication(
                    pending.sequence,result,summary(result),elapsed,drops,
                    fraud?.let { FraudTrafficLight.of(it) } ?: FraudTrafficLight.GREEN,
                    fraud?.patterns?.map { it.pattern }?.distinct().orEmpty()))
                journal?.offer(ContextExtractorJournalRecord(pending.sequence,pending.snapshot.generation,
                    pending.enqueueNs,System.nanoTime(),elapsed,result.state,result.incomplete,
                    pending.snapshot.resultsComplete && !pending.degraded && !pending.snapshot.closed,
                    pending.snapshot.pendingProvisional,accepted,drops,errors,result.decisions,result.behaviorWarnings,result.behaviorWarningsOverflow,fraud))
            }
        } finally { journal?.close() }
    }
    init { if(startImmediately) worker.start() }
    internal fun start() { worker.start() }
    fun offer(snapshot: ContextSnapshot): Boolean = synchronized(lock) {
        if(stopped) { drops++; return@synchronized false }
        val inputSession=snapshot.session ?: return@synchronized false
        if(inputSession in retired || (session==inputSession && snapshot.generation<generation)) return@synchronized false
        if(session!=inputSession) {
            if(retired.size>=64) { coverageLost=true; reject(); return@synchronized false }
            session?.let { retired.add(it) }; session=inputSession; generation=snapshot.generation
            drops+=queue.size; queue.clear(); coverageLost=false
        } else if(snapshot.generation>generation) {
            generation=snapshot.generation; drops+=queue.size; queue.clear(); coverageLost=false
        }
        val seq=++sequence
        if(!ContextExtractorPublishedState.reserve(owner,seq)) return@synchronized false
        if(snapshot.revisions.size>64 || snapshot.revisions.sumOf { it.rawText.length.toLong() }>16000 || queue.size>=capacity) {
            drops++; coverageLost=true
            ContextExtractorPublishedState.publish(owner,ExtractorPublication(seq,summary="Información insuficiente · capacidad del extractor agotada",queueDrops=drops))
            return@synchronized false
        }
        val bounded=snapshot.copy(revisions=Collections.unmodifiableList(snapshot.revisions.map { it.copy() }),
            unknownReasons=Collections.unmodifiableList(snapshot.unknownReasons.takeLast(16).toList()),
            unknownRanges=Collections.unmodifiableList(snapshot.unknownRanges.takeLast(16).map { it.copy() }))
        queue.addLast(Pending(bounded,seq,System.nanoTime(),coverageLost));lock.notifyAll();true
    }
    private fun reject() {
        drops++; val seq=++sequence
        if(ContextExtractorPublishedState.reserve(owner,seq)) ContextExtractorPublishedState.publish(owner,
            ExtractorPublication(seq,summary="Información insuficiente · capacidad de sesiones agotada",queueDrops=drops))
    }
    override fun close() = synchronized(lock) {
        if(!stopped) { stopped=true; drops+=queue.size;queue.clear();ContextExtractorPublishedState.close(owner,++sequence,drops);lock.notifyAll() }
    }
    fun awaitClosed(timeoutMs: Long): Boolean { worker.join(timeoutMs);return !worker.isAlive }
    companion object {
        private fun insufficient()=ScopedEvaluation(ScopedDecisionState.INSUFFICIENT,emptyList(),true,emptyList())
        private fun freeze(e: ScopedEvaluation)=e.copy(decisions=Collections.unmodifiableList(e.decisions.map { d ->
            d.copy(fact=d.fact.copy(tactics=Collections.unmodifiableSet(d.fact.tactics.toSet()),
                fieldSupports=Collections.unmodifiableMap(d.fact.fieldSupports.toMap())),
                supports=Collections.unmodifiableList(d.supports.toList())) }),reasons=Collections.unmodifiableList(e.reasons.toList()),
            behaviorWarnings=Collections.unmodifiableList(e.behaviorWarnings.map { warning ->
                warning.copy(evidence=Collections.unmodifiableList(warning.evidence.toList())) }))
        private fun summary(e: ScopedEvaluation): String {
            val heading=when(e.state) {
                ScopedDecisionState.INSUFFICIENT -> "Información insuficiente"
                ScopedDecisionState.PRECAUTION_CANDIDATE -> "Precaución candidata · no confirma fraude"
                ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED -> "Solicitud observada · finalidad no verificada"
                ScopedDecisionState.OBSERVATION_ONLY -> "Observaciones lingüísticas · no equivalen a legitimidad"
            }
            val behavior=e.behaviorWarnings.take(4).joinToString("\n") { warning ->
                "${warning.heading}${if(warning.revisable) " · provisional, revisable" else ""}\n${warning.detail}"
            }
            val coverage=if(e.incomplete) "\nCobertura o comprensión parcial: faltan datos; las conductas indicadas tienen soporte local." else ""
            return (if(behavior.isNotBlank()) "$behavior\nEstado contextual: $heading$coverage" else heading)+e.decisions.takeLast(4).joinToString("",prefix="") { d ->
                "\n${d.fact.modality}: ${d.fact.requester} → ${d.fact.actor}; ${d.fact.action}/${d.fact.objectType}; destinatario ${d.fact.recipient}; ${d.fact.channel}; finalidad ${if(d.fact.declaredPurpose==null) "desconocida" else "declarada, no verificada"}"
            }
        }
    }
}
