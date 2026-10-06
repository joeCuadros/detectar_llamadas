package com.app.dectectarllamadas.context

import java.io.File
import java.io.BufferedWriter
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

internal enum class ContextDecisionEvent { STARTED, REVISION, UNKNOWN, ENDED, DRAINED, CLOSED, FAILURE }
internal enum class ContextRevisionOperation { NONE, PROVISIONAL, REPLACE_PROVISIONAL, FINAL }
/** Metadata whitelist: no raw text, arbitrary reasons, model output, phone IDs or credentials. */
internal data class ContextDecisionRecord(
    val event: ContextDecisionEvent, val monotonicNs: Long, val wallTimeMs: Long,
    val enqueuedNs: Long?, val classifierNs: Long, val boot: Long?, val session: Long?,
    val generation: Long, val offset: Long?, val endOffset: Long?, val eventApplied: Boolean,
    val operation: ContextRevisionOperation, val risk: ContextRisk, val sufficiency: ContextSufficiency,
    val resultsComplete: Boolean, val incomplete: Boolean, val provisional: Boolean,
    val observed: List<ContextFactType>, val candidates: List<ContextFactType>,
    val unknownRanges: List<Pair<Long?,Long?>>, val queueOverflow: Boolean,
    val publicationAccepted: Boolean, val workerQueueDrops: Long,
    val inputBoot: Long?=null, val inputSession: Long?=null, val inputGeneration: Long?=null
)

/** Private bounded asynchronous journal of COMPUTED assessments, not Compose-rendered alerts.
 * All disk I/O happens on this writer thread. Caps preserve prior files instead of deleting them.
 * Close is nonblocking; only tests/shutdown diagnostics may explicitly await completion.
 */
internal class ContextDecisionWriter(private val directory: File,
    private val capacity: Int=128, private val maxBytes: Int=2*1024*1024,
    private val maxFiles: Int=64,
    private val writerFactory: (File)->BufferedWriter = { it.bufferedWriter() }): AutoCloseable {
    private val queue=ArrayBlockingQueue<ContextDecisionRecord>(capacity)
    private val lifecycle=Any()
    private val complete=Object()
    private val dropped=AtomicLong()
    private val failed=AtomicLong()
    @Volatile private var stopping=false
    @Volatile private var done=false
    val drops: Long get()=dropped.get()
    val errors: Long get()=failed.get()
    init {
        require(capacity>0 && maxBytes>=1024 && maxFiles>0)
        thread(name="ContextDecisionDisk",isDaemon=true) {
            try {
                check(directory.exists() || directory.mkdirs())
                check((directory.listFiles { f -> f.name.startsWith("CONTEXT_DECISIONS_") }?.size ?: 0)<maxFiles)
                writerFactory(File(directory,"CONTEXT_DECISIONS_${UUID.randomUUID()}.jsonl")).use { writer ->
                    var bytes=0
                    while(!stopping || queue.isNotEmpty()) {
                        val record=queue.poll(100,TimeUnit.MILLISECONDS) ?: continue
                        val line=serialize(record,drops,errors)+"\n"
                        // Reserve room for a terminal status: quota losses stay visible in-file.
                        if(bytes+line.length<=maxBytes-256) {
                            writer.write(line); writer.flush(); bytes+=line.length
                        } else dropped.incrementAndGet()
                    }
                    writer.write("{\"event\":\"JOURNAL_CLOSED\",\"monotonic_ns\":${System.nanoTime()},\"drops\":$drops,\"errors\":$errors}\n")
                    writer.flush()
                }
            } catch(_: Exception) {
                synchronized(lifecycle) {
                    stopping=true; failed.incrementAndGet(); dropped.addAndGet(queue.size.toLong()); queue.clear()
                }
            }
            finally { synchronized(complete) { done=true; complete.notifyAll() } }
        }
    }
    fun offer(record: ContextDecisionRecord): Boolean = synchronized(lifecycle) {
        if(stopping || done || !queue.offer(record)) { dropped.incrementAndGet(); false } else true
    }
    override fun close() = synchronized(lifecycle) { stopping=true }
    fun awaitClosed(timeoutMs: Long): Boolean {
        val deadline=System.nanoTime()+timeoutMs*1_000_000
        synchronized(complete) {
            while(!done) {
                val ms=(deadline-System.nanoTime())/1_000_000
                if(ms<=0)return false
                complete.wait(ms)
            }
        }
        return true
    }
    companion object {
        internal fun serialize(r: ContextDecisionRecord,drops: Long,errors: Long): String {
            fun types(v: List<ContextFactType>)=v.take(32).joinToString(",","[","]") { "\"${it.name}\"" }
            val ranges=r.unknownRanges.takeLast(16).joinToString(",","[","]") { "[${it.first},${it.second}]" }
            val code=when {
                ContextFactType.ACTION_UNRESOLVED in r.candidates && r.risk==ContextRisk.INSUFFICIENT -> "ACTION_UNRESOLVED_ABSTENTION"
                ContextFactType.AMBIGUOUS_REQUEST in r.candidates -> "WEAK_REQUEST_NOT_CONFIRMED"
                r.sufficiency==ContextSufficiency.INCOMPLETE -> "COVERAGE_INCOMPLETE"
                else -> r.risk.name
            }
            return "{\"version\":1,\"event\":\"${r.event}\",\"scope\":\"stateflow_publication_not_rendered\",\"monotonic_ns\":${r.monotonicNs},\"wall_time_ms\":${r.wallTimeMs},\"enqueued_ns\":${r.enqueuedNs},\"classifier_ns\":${r.classifierNs},\"boot\":${r.boot},\"session\":${r.session},\"generation\":${r.generation},\"input_boot\":${r.inputBoot},\"input_session\":${r.inputSession},\"input_generation\":${r.inputGeneration},\"offset\":${r.offset},\"end_offset\":${r.endOffset},\"event_applied\":${r.eventApplied},\"operation\":\"${r.operation}\",\"risk\":\"${r.risk}\",\"sufficiency\":\"${r.sufficiency}\",\"reason_code\":\"$code\",\"results_complete\":${r.resultsComplete},\"incomplete\":${r.incomplete},\"provisional\":${r.provisional},\"observed_types\":${types(r.observed)},\"candidate_types\":${types(r.candidates)},\"unknown_ranges\":$ranges,\"queue_overflow\":${r.queueOverflow},\"publication_accepted\":${r.publicationAccepted},\"worker_queue_drops\":${r.workerQueueDrops},\"drops\":$drops,\"errors\":$errors}"
        }
    }
}
