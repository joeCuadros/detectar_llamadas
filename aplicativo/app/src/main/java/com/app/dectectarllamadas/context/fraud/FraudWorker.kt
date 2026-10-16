package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.dectectarllamadas.context.extractor.ScopedDecisionState
import com.app.dectectarllamadas.context.extractor.ScopedEvaluation
import java.util.ArrayDeque
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Bounded nonblocking snapshot queue that owns the call-level [CallRiskAccumulator].
 * It is the only publisher of the traffic light and fraud patterns ([FraudPublishedState]).
 * No callbacks or inference run in [offer].
 */
internal class FraudWorker(private val capacity: Int=8, startImmediately: Boolean=true,
    private val evaluate: (ContextSnapshot)->ScopedEvaluation = { empty() }): AutoCloseable {
    private data class Pending(val snapshot: ContextSnapshot,val sequence: Long,val degraded: Boolean)
    private val lock=Object()
    private val queue=ArrayDeque<Pending>()
    private val owner=Any()
    private var sequence=0L
    private var stopped=false
    private var generation=-1L
    private var session: MelSession?=null
    private var retired=mutableSetOf<MelSession>()
    private var coverageLost=false
    /** Touched only by the worker thread. */
    private val fraudAccumulator=CallRiskAccumulator()
    @Volatile var drops=0L; private set
    @Volatile var errors=0L; private set
    init { require(capacity>0); FraudPublishedState.claim(owner) }
    private val worker=thread(start=false,name="FraudWorker",isDaemon=true) {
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
            // Call-level fraud evidence: independent of the optional evaluation and of its failures.
            val fraud=try { fraudAccumulator.update(pending.snapshot) } catch(_: Exception) { null }
            val result=fraud?.let { ContextualFraudWarning.from(it) }?.let { warning ->
                baseResult.copy(behaviorWarnings=Collections.unmodifiableList((listOf(warning)+baseResult.behaviorWarnings).take(64)))
            } ?: baseResult
            val elapsed=System.nanoTime()-begin
            FraudPublishedState.publish(owner,FraudPublication(
                pending.sequence,result,elapsed,drops,
                fraud?.let { FraudTrafficLight.of(it) } ?: FraudTrafficLight.GREEN,
                fraud?.patterns?.map { it.pattern }?.distinct().orEmpty()))
        }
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
        if(!FraudPublishedState.reserve(owner,seq)) return@synchronized false
        if(snapshot.revisions.size>64 || snapshot.revisions.sumOf { it.rawText.length.toLong() }>16000 || queue.size>=capacity) {
            drops++; coverageLost=true
            FraudPublishedState.publish(owner,FraudPublication(seq,queueDrops=drops))
            return@synchronized false
        }
        val bounded=snapshot.copy(revisions=Collections.unmodifiableList(snapshot.revisions.map { it.copy() }),
            unknownReasons=Collections.unmodifiableList(snapshot.unknownReasons.takeLast(16).toList()),
            unknownRanges=Collections.unmodifiableList(snapshot.unknownRanges.takeLast(16).map { it.copy() }))
        queue.addLast(Pending(bounded,seq,coverageLost));lock.notifyAll();true
    }
    private fun reject() {
        drops++; val seq=++sequence
        if(FraudPublishedState.reserve(owner,seq)) FraudPublishedState.publish(owner,FraudPublication(seq,queueDrops=drops))
    }
    override fun close() = synchronized(lock) {
        if(!stopped) { stopped=true; drops+=queue.size;queue.clear();FraudPublishedState.close(owner,++sequence,drops);lock.notifyAll() }
    }
    fun awaitClosed(timeoutMs: Long): Boolean { worker.join(timeoutMs);return !worker.isAlive }
    companion object {
        /** No clause evaluation: the fraud warning is the only behavior warning by default. */
        fun empty()=ScopedEvaluation(ScopedDecisionState.INSUFFICIENT,emptyList(),false,emptyList())
        private fun insufficient()=ScopedEvaluation(ScopedDecisionState.INSUFFICIENT,emptyList(),true,emptyList())
        private fun freeze(e: ScopedEvaluation)=e.copy(decisions=Collections.unmodifiableList(e.decisions.map { d ->
            d.copy(fact=d.fact.copy(tactics=Collections.unmodifiableSet(d.fact.tactics.toSet()),
                fieldSupports=Collections.unmodifiableMap(d.fact.fieldSupports.toMap())),
                supports=Collections.unmodifiableList(d.supports.toList())) }),reasons=Collections.unmodifiableList(e.reasons.toList()),
            behaviorWarnings=Collections.unmodifiableList(e.behaviorWarnings.map { warning ->
                warning.copy(evidence=Collections.unmodifiableList(warning.evidence.toList())) }))
    }
}
