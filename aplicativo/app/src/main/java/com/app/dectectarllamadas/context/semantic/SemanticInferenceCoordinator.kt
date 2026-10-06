package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.context.ContextSnapshot
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** One running and one latest pending job. Supersession is scheduling, NOT lost audio.
 * Publications linearize under the monitor. onPublication must only enqueue bounded work;
 * no model work, blocking I/O or UI rendering is permitted in this callback.
 * Every changed accepted input emits PENDING (empty findings) before inference.
 * Consumers replace their full state on every callback, including PENDING/CLOSED;
 * these are withdrawals of current findings, never assertions of safety.
 */
internal class SemanticInferenceCoordinator(
    private val scorer: SemanticScorer,
    private val onPublication: (SemanticPublication) -> Unit,
    private val builder: SemanticInputBuilder = SemanticInputBuilder(),
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r,"semantic-context").apply { isDaemon = true } },
    private val shutdownExecutorOnClose: Boolean = true,
    private val onHistory: (SemanticHistoryEvent) -> Unit = {},
    private val maxHistory: Int = 8
) : AutoCloseable {
    init { require(maxHistory in 1..32) }
    private val lock = Any()
    private var stopped = false
    private var running = false
    private var sequence = 0L
    private var current: SemanticInput? = null
    private var pending: Pair<Long,SemanticInput>? = null
    private var accepted: SemanticPublication? = null
    private val history = mutableListOf<SemanticHistoricalHypothesis>()
    val historical: List<SemanticHistoricalHypothesis> get() = synchronized(lock) { history.toList() }
    val publication: SemanticPublication? get() = synchronized(lock) { accepted }
    val hasPending: Boolean get() = synchronized(lock) { !stopped && (running || pending != null) }
    fun isCurrent(input: SemanticInput): Boolean = synchronized(lock) {
        !stopped && current?.session==input.session && current?.generation==input.generation &&
            current?.fingerprint==input.fingerprint && current?.closed==false
    }
    fun isSourceCompatible(input:SemanticInput):Boolean = synchronized(lock) {
        !stopped && current?.let { SemanticSourceCompatibility.survives(input,it) }==true
    }

    private fun plannedSurvives(result:SemanticModelResult,input:SemanticInput,authoritative:SemanticInput):Boolean =
        result.windowPlan?.let{SemanticWindowPlanner.selectedOriginalsStillPresent(it,authoritative)}
            ?: SemanticSourceCompatibility.survives(input,authoritative)
    private val jobAuthority=object:SemanticJobAuthority {
        override fun current(parent:SemanticInput,sequence:Long):Boolean = synchronized(lock) {
            !stopped && this@SemanticInferenceCoordinator.sequence==sequence && current==parent && !parent.closed
        }
        override fun selectedStillPresent(plan:SemanticWindowPlan):Boolean = synchronized(lock) {
            !stopped && current?.let{SemanticWindowPlanner.selectedOriginalsStillPresent(plan,it)}==true
        }
    }
    fun submit(snapshot: ContextSnapshot): Boolean {
        val input = builder.build(snapshot)
        synchronized(lock) {
            if(stopped || (current != null && ((current!!.closed && input.generation <= current!!.generation) ||
                    input.generation < current!!.generation ||
                    (input.session != current!!.session && input.generation <= current!!.generation)))) return false
            if(current?.fingerprint == input.fingerprint) return false
            // Even a same-call correction may contradict the previous evidence. It cannot
            // remain actionable as the current assessment while its replacement is pending.
            accepted = null
            current = input; sequence++
            val historySequence=sequence
            val removed=history.filter { !plannedSurvives(it.result,it.input,input) }
            history.removeAll(removed.toSet())
            removed.forEach { historyEvent(SemanticHistoryAction.INVALIDATED,it) }
            if(stopped || historySequence!=sequence) return true
            if(input.closed || input.session == null) {
                pending = null
                publish(SemanticPublication(input,SemanticModelResult(
                    if(input.closed) SemanticStatus.CLOSED else SemanticStatus.UNKNOWN),false))
                return true
            }
            pending = sequence to input
            val submittedSequence = sequence
            publish(SemanticPublication(input,SemanticModelResult(SemanticStatus.PENDING),true))
            // The monitor is reentrant: a bounded observer can submit/close synchronously.
            if(stopped || submittedSequence != sequence) return true
            if(!running) {
                running = true
                try { executor.execute(::drain) } catch (_: java.util.concurrent.RejectedExecutionException) {
                    running=false; pending=null
                    publish(SemanticPublication(input,SemanticModelResult(SemanticStatus.UNAVAILABLE),true))
                }
            }
            return true
        }
    }
    private fun drain() {
        while(true) {
            val job = synchronized(lock) {
                if(stopped || pending == null) { running=false; return }
                pending!!.also { pending=null }
            }
            val startedNs=System.nanoTime()
            val result = try {
                if(job.second.components.isEmpty()) SemanticModelResult(SemanticStatus.UNKNOWN)
                else SemanticResultValidator.validate(job.second,scorer.score(job.second,job.first,jobAuthority),job.first)
            } catch (_: Exception) { SemanticModelResult(SemanticStatus.ERROR) }
            synchronized(lock) {
                val authoritative=current
                if(!stopped && result.status==SemanticStatus.AVAILABLE && result.windowHypothesis!=null &&
                    authoritative!=null && plannedSurvives(result,job.second,authoritative)) {
                    val entry=SemanticHistoricalHypothesis(job.second,result,startedNs,System.nanoTime())
                    val evicted=if(history.size==maxHistory) history.removeAt(0) else null
                    history.add(entry)
                    evicted?.let { historyEvent(SemanticHistoryAction.EVICTED,it) }
                    if(!stopped && history.contains(entry)) historyEvent(SemanticHistoryAction.RECORDED,entry)
                }
                if(!stopped && job.first == sequence && current?.fingerprint == job.second.fingerprint)
                    publish(SemanticPublication(job.second,result,
                        job.second.incomplete || job.second.truncated || result.windowPlan?.selectedBinding?.input?.truncated==true ||
                            job.second.components.any { c -> c.segments.any { it.provisional } }))
            }
        }
    }
    private fun publish(value: SemanticPublication) {
        accepted=value
        // A consumer failure must not kill draining or leave running stuck forever.
        try { onPublication(value) } catch (_: Exception) { }
    }
    private fun historyEvent(action:SemanticHistoryAction,entry:SemanticHistoricalHypothesis) {
        // Same bounded/nonblocking observer contract as CURRENT. Observer failure is isolated.
        try { onHistory(SemanticHistoryEvent(action,entry)) } catch(_:Exception) { }
    }
    override fun close() {
        synchronized(lock) {
            if(stopped) return
            stopped=true; sequence++; pending=null
            val removed=history.toList(); history.clear()
            removed.forEach { historyEvent(SemanticHistoryAction.CLEARED,it) }
            current?.let { publish(SemanticPublication(it.copy(closed=true),
                SemanticModelResult(SemanticStatus.CLOSED),false)) }
            accepted=null
        }
        if(shutdownExecutorOnClose) executor.shutdownNow()
    }
}
