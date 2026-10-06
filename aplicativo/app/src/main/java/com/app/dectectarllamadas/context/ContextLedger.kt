package com.app.dectectarllamadas.context

import com.app.dectectarllamadas.asr.MelSession
import java.util.ArrayDeque
import kotlin.concurrent.thread

internal sealed class ContextEvent(open val session: MelSession, open val generation: Long) {
    data class Started(override val session: MelSession, override val generation: Long) : ContextEvent(session,generation)
    data class Revision(override val session: MelSession, override val generation: Long,
        val offset: Long, val endOffset: Long, val rawText: String, val provisional: Boolean,
        val model: String, val submittedNs: Long, val acceptedNs: Long,
        val textTruncated: Boolean = false) : ContextEvent(session,generation)
    data class Unknown(override val session: MelSession, override val generation: Long,
        val reason: String, val discontinuity: Boolean = false,
        val offset: Long? = null, val endOffset: Long? = null) : ContextEvent(session,generation)
    data class Drained(override val session: MelSession, override val generation: Long) : ContextEvent(session,generation)
    data class Ended(override val session: MelSession, override val generation: Long,
        val incomplete: Boolean) : ContextEvent(session,generation)
}

internal data class ContextSnapshot(val session: MelSession? = null, val generation: Long = -1,
    val revisions: List<ContextEvent.Revision> = emptyList(), val unknownReasons: List<String> = emptyList(),
    val ended: Boolean = false, val incomplete: Boolean = false,
    val closed: Boolean = false, val resultsComplete: Boolean = false,
    val unknownRanges: List<ContextEvent.Unknown> = emptyList()) {
    // Ended means source EOS observed, NOT that asynchronous ASR has finished.
    val pendingProvisional: Boolean get() = revisions.any { it.provisional }
}

/** Pure bounded history. Raw ASR is never repaired or interpreted as a fraud probability. */
internal class ContextLedger(private val maxRevisions: Int = 64, private val maxTextChars: Int = 16000) {
    init { require(maxRevisions > 0 && maxTextChars > 0) }
    var snapshot = ContextSnapshot(); private set
    fun unknown(reason: String) {
        snapshot = snapshot.copy(incomplete=true,
            unknownReasons=(snapshot.unknownReasons + reason.take(160)).distinct().takeLast(16))
    }
    fun accept(event: ContextEvent) {
        if (snapshot.closed) return
        if (event is ContextEvent.Started) {
            if (event.generation <= snapshot.generation) return
            snapshot = ContextSnapshot(event.session,event.generation); return
        }
        if (event.session != snapshot.session || event.generation < snapshot.generation) return
        if (event is ContextEvent.Unknown && event.discontinuity) {
            snapshot = snapshot.copy(unknownRanges=(snapshot.unknownRanges + event.copy(reason=event.reason.take(160))).takeLast(16))
            snapshot = snapshot.copy(generation=event.generation,
                revisions=snapshot.revisions.filterNot { it.provisional })
            unknown(event.reason); return
        }
        if (event.generation != snapshot.generation) return
        if(event is ContextEvent.Unknown) snapshot = snapshot.copy(
            unknownRanges=(snapshot.unknownRanges + event.copy(reason=event.reason.take(160))).takeLast(16))
        when(event) {
            is ContextEvent.Revision -> {
                if(event.offset < 0 || event.endOffset <= event.offset) { unknown("invalid_source_range"); return }
                val previous = snapshot.revisions.find { it.offset == event.offset }
                if(previous != null && (!previous.provisional ||
                    (event.provisional && event.endOffset < previous.endOffset))) return
                val others = snapshot.revisions.filterNot { it.offset == event.offset }
                if(others.any { event.offset < it.endOffset && it.offset < event.endOffset }) {
                    unknown("overlapping_source_ranges"); return
                }
                var revisions = (others + event).sortedBy { it.offset }
                if(event.rawText.isBlank()) unknown("asr_empty_text:${event.offset}:${event.endOffset}")
                if(event.textTruncated) unknown("raw_text_truncated")
                if(event.rawText.length > maxTextChars) {
                    revisions = revisions.filterNot { it.offset == event.offset } +
                        event.copy(rawText=event.rawText.take(maxTextChars),textTruncated=true)
                    unknown("raw_text_truncated")
                }
                while(revisions.size > maxRevisions || revisions.sumOf { it.rawText.length } > maxTextChars) {
                    revisions = revisions.drop(1); unknown("context_history_truncated")
                }
                snapshot = snapshot.copy(revisions=revisions.toList(),resultsComplete=false)
            }
            is ContextEvent.Drained -> snapshot = snapshot.copy(resultsComplete=snapshot.ended && !snapshot.pendingProvisional)
            is ContextEvent.Unknown -> unknown(event.reason)
            is ContextEvent.Ended -> snapshot = snapshot.copy(ended=true,
                incomplete=snapshot.incomplete || event.incomplete)
            is ContextEvent.Started -> Unit
        }
    }
    fun close() { snapshot = snapshot.copy(closed=true,incomplete=snapshot.incomplete || !snapshot.ended || !snapshot.resultsComplete || snapshot.pendingProvisional) }
}

/** Submit performs bounded copying/queue operations only; no user callbacks, inference or I/O. */
internal class ContextWorker(private val capacity: Int = 32, private val textLimit: Int = 16000,
    startImmediately: Boolean = true, private val decisionWriter: ContextDecisionWriter? = null,
    private val shadowWorker: com.app.dectectarllamadas.context.extractor.ContextExtractorShadowWorker? = null,
    private val onSnapshot: ((ContextSnapshot) -> Unit)? = null) : AutoCloseable {
    init { require(capacity > 0 && textLimit > 0) }
    private val lock = Object()
    private data class Pending(val event: ContextEvent,val enqueuedNs: Long)
    private val queue = ArrayDeque<Pending>()
    @Volatile private var queueDrops=0L
    private var stopped = false
    private var overflow = false
    private var shutdownLost = false
    private val ledger = ContextLedger(maxTextChars=textLimit)
    private val classifier = ContextRuleClassifier()
    private val ownerToken = Any()
    init { ContextPublishedState.claim(ownerToken) }
    @Volatile var snapshot = ContextSnapshot(); private set
    private val worker = thread(start=false,name="CallContext") {
        try {
        while(true) {
            val batch = synchronized(lock) {
                while(!stopped && queue.isEmpty() && !overflow) lock.wait()
                if(stopped) null else Pair(if(queue.isEmpty()) null else queue.removeFirst(),overflow.also { overflow=false })
            } ?: break
            val before=ledger.snapshot
            batch.first?.let { ledger.accept(it.event) }
            if(batch.second) ledger.unknown("context_queue_overflow")
            snapshot = ledger.snapshot
            val revised=batch.first?.event as? ContextEvent.Revision
            assessAndRecord(batch.first?.event,batch.first?.enqueuedNs,before!==snapshot,batch.second,
                replacedProvisional=revised!=null && before.revisions.any { it.offset==revised.offset && it.provisional })
        }
        if(shutdownLost) ledger.unknown("context_pending_events_discarded_on_close")
        ledger.close(); snapshot=ledger.snapshot
        assessAndRecord(null,null,true,false,ContextDecisionEvent.CLOSED)
        } catch (_: Exception) {
            ledger.unknown("context_worker_failure"); ledger.close(); snapshot=ledger.snapshot
            assessAndRecord(null,null,true,false,ContextDecisionEvent.FAILURE)
        } finally { ContextPublishedState.close(ownerToken); decisionWriter?.close(); shadowWorker?.close() }
    }
    init { if(startImmediately) worker.start() }
    internal fun start() { worker.start() }
    fun submit(event: ContextEvent): Boolean = synchronized(lock) {
        if(stopped) return@synchronized false
        val bounded = if(event is ContextEvent.Revision && event.rawText.length > textLimit)
            event.copy(rawText=event.rawText.take(textLimit),textTruncated=true) else event
        if(event is ContextEvent.Started) { queueDrops+=queue.size; queue.clear(); overflow=false }
        if(queue.size >= capacity) {
            overflow=true; queueDrops++; lock.notifyAll(); return@synchronized false
        }
        queue.addLast(Pending(bounded,System.nanoTime())); lock.notifyAll(); true
    }
    override fun close() = synchronized(lock) { ContextPublishedState.close(ownerToken); shadowWorker?.close(); shutdownLost=queue.isNotEmpty() || overflow; stopped=true; queueDrops+=queue.size; queue.clear(); lock.notifyAll() }
    fun awaitClosed(timeoutMs: Long): Boolean { worker.join(timeoutMs); return !worker.isAlive }
    val decisionJournalDrops: Long get()=decisionWriter?.drops ?: 0
    val decisionJournalErrors: Long get()=decisionWriter?.errors ?: 0
    private fun assessAndRecord(event: ContextEvent?,enqueuedNs: Long?,applied: Boolean,
        overflowed: Boolean,terminal: ContextDecisionEvent?=null,replacedProvisional: Boolean=false) {
        val begin=System.nanoTime()
        val assessment=classifier.evaluate(snapshot)
        val elapsed=System.nanoTime()-begin
        val published=ContextPublishedState.publish(ownerToken,assessment)
        // Independent SHADOW queue after baseline assessment; failure never changes ledger/classifier.
        if(applied || overflowed || terminal!=null) {
            try { shadowWorker?.offer(snapshot) } catch(_: Exception) { /* isolated experimental failure */ }
            try { onSnapshot?.invoke(snapshot) } catch(_: Exception) { /* no effect on baseline ledger/audio */ }
        }
        val kind=terminal ?: when(event) {
            is ContextEvent.Started -> ContextDecisionEvent.STARTED
            is ContextEvent.Revision -> ContextDecisionEvent.REVISION
            is ContextEvent.Unknown -> ContextDecisionEvent.UNKNOWN
            is ContextEvent.Ended -> ContextDecisionEvent.ENDED
            is ContextEvent.Drained -> ContextDecisionEvent.DRAINED
            null -> ContextDecisionEvent.UNKNOWN
        }
        val revision=event as? ContextEvent.Revision
        val unknown=event as? ContextEvent.Unknown
        val operation=when {
            revision==null -> ContextRevisionOperation.NONE
            replacedProvisional -> ContextRevisionOperation.REPLACE_PROVISIONAL
            revision.provisional -> ContextRevisionOperation.PROVISIONAL
            else -> ContextRevisionOperation.FINAL
        }
        decisionWriter?.offer(ContextDecisionRecord(kind,System.nanoTime(),System.currentTimeMillis(),
            enqueuedNs,elapsed,snapshot.session?.boot,snapshot.session?.session,snapshot.generation,
            revision?.offset ?: unknown?.offset,revision?.endOffset ?: unknown?.endOffset,applied,operation,
            assessment.risk,assessment.sufficiency,snapshot.resultsComplete,snapshot.incomplete,snapshot.pendingProvisional,
            assessment.observedFacts.map { it.type },assessment.candidates.map { it.type },
            snapshot.unknownRanges.map { it.offset to it.endOffset },overflowed,published,queueDrops,
            event?.session?.boot,event?.session?.session,event?.generation))
    }
}
