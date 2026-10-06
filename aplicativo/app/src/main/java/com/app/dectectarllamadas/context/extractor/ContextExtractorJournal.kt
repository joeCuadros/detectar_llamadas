package com.app.dectectarllamadas.context.extractor

import java.io.File
import java.io.BufferedWriter
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Constructor accepts typed results; only categorical fields and offsets reach disk. */
internal data class ContextExtractorJournalRecord(val sequence: Long,val generation: Long,
    val enqueueNs: Long,val processedNs: Long,val computeNs: Long,val state: ScopedDecisionState,
    val incomplete: Boolean,val resultsComplete: Boolean,val provisional: Boolean,
    val ownerAccepted: Boolean,val queueDrops: Long,val workerErrors: Long,val decisions: List<ScopedDecision>,
    val behaviorWarnings:List<ScopedBehaviorWarning> = emptyList(),val behaviorWarningsOverflow:Boolean=false,
    val fraud: com.app.dectectarllamadas.context.fraud.CallRiskAssessment? = null)

/** No raw ASR, identity, purpose, scope keys, reasons, phone or session IDs serialized. */
internal class ContextExtractorJournal(private val directory: File,private val capacity: Int=128,
    private val maxBytes: Int=2*1024*1024,private val maxFiles: Int=64,
    private val writerFactory: (File)->BufferedWriter={ it.bufferedWriter() }): AutoCloseable {
    private val queue=ArrayBlockingQueue<String>(capacity)
    private val lock=Any()
    private val dropped=AtomicLong()
    private val failed=AtomicLong()
    @Volatile private var stopped=false
    val drops get()=dropped.get()
    val errors get()=failed.get()
    init { require(capacity>0 && maxBytes>=1024 && maxFiles>0) }
    private val worker=thread(name="ExtractorJournalDisk",isDaemon=true) {
        try {
            check(directory.exists() || directory.mkdirs())
            check((directory.listFiles { it.name.startsWith("CONTEXT_EXTRACTOR_") }?.size ?: 0)<maxFiles)
            writerFactory(File(directory,"CONTEXT_EXTRACTOR_${UUID.randomUUID()}.jsonl")).use { writer ->
                var bytes=0
                while(!stopped || queue.isNotEmpty()) {
                    val line=queue.poll(100,TimeUnit.MILLISECONDS) ?: continue
                    if(bytes+line.length+1<=maxBytes-256) { writer.write(line);writer.newLine();writer.flush();bytes+=line.length+1 }
                    else dropped.incrementAndGet()
                }
                writer.write("{\"event\":\"JOURNAL_CLOSED\",\"drops\":$drops,\"errors\":$errors}\n");writer.flush()
            }
        } catch(_: Exception) { synchronized(lock) { stopped=true;failed.incrementAndGet();dropped.addAndGet(queue.size.toLong());queue.clear() } }
    }
    fun offer(r: ContextExtractorJournalRecord): Boolean = synchronized(lock) {
        if(stopped || !queue.offer(serialize(r))) { dropped.incrementAndGet();false } else true
    }
    override fun close() = synchronized(lock) { stopped=true }
    fun awaitClosed(timeoutMs: Long): Boolean { worker.join(timeoutMs);return !worker.isAlive }
    companion object {
        internal fun serialize(r: ContextExtractorJournalRecord): String {
            val decisions=r.decisions.take(64).joinToString(",","[","]") { d ->
                val supports=d.supports.take(3).joinToString(",","[","]") {
                    "{\"audio_source_start\":${it.sourceStart},\"audio_source_end\":${it.sourceEnd},\"char_start_utf16\":${it.span.start},\"char_end_utf16\":${it.span.end},\"provisional\":${it.provisional}}"
                }
                "{\"state\":\"${d.state}\",\"kind\":\"${d.fact.kind}\",\"modality\":\"${d.fact.modality}\",\"requester\":\"${d.fact.requester}\",\"actor\":\"${d.fact.actor}\",\"recipient\":\"${d.fact.recipient}\",\"action\":\"${d.fact.action}\",\"object\":\"${d.fact.objectType}\",\"channel\":\"${d.fact.channel}\",\"supports\":$supports}"
            }
            val warnings=r.behaviorWarnings.take(64).joinToString(",","[","]") { warning ->
                val evidence=warning.evidence.take(16).joinToString(",","[","]") { proof ->
                    val support=proof.support
                    "{\"kind\":\"${proof.kind}\",\"audio_source_start\":${support.sourceStart},\"audio_source_end\":${support.sourceEnd},\"char_start_utf16\":${support.span.start},\"char_end_utf16\":${support.span.end},\"provisional\":${support.provisional}}"
                }
                "{\"kind\":\"${warning.kind}\",\"revisable\":${warning.revisable},\"action\":\"${warning.action}\",\"object\":\"${warning.objectType}\",\"evidence_count\":${warning.evidence.size},\"serialized_evidence_count\":${minOf(16,warning.evidence.size)},\"evidence\":$evidence}"
            }
            val fraud=r.fraud?.let { f ->
                // Contextual fraud accumulator: level, patterns, concepts and offsets only; never raw text.
                val patterns=f.patterns.joinToString(",","[","]") { "{\"pattern\":\"${it.pattern}\",\"level\":\"${it.level}\"}" }
                val evidence=f.evidence.take(32).joinToString(",","[","]") {
                    "{\"concept\":\"${it.concept}\",\"audio_source_start\":${it.fragmentOffset},\"audio_source_end\":${it.fragmentEnd},\"char_start_utf16\":${it.span.start},\"char_end_utf16\":${it.span.end},\"provisional\":${it.provisional}}"
                }
                ",\"fraud_level\":\"${f.level}\",\"fraud_score\":${"%.3f".format(java.util.Locale.ROOT,f.score)},\"fraud_coverage_incomplete\":${f.coverageIncomplete},\"fraud_patterns\":$patterns,\"fraud_evidence\":$evidence"
            } ?: ""
            return "{\"version\":1,\"scope\":\"stateflow_publication_not_rendered\",\"baseline\":\"SPANISH_RULE_GRAMMAR_V1\",\"sequence\":${r.sequence},\"generation\":${r.generation},\"enqueue_ns\":${r.enqueueNs},\"processed_ns\":${r.processedNs},\"compute_ns\":${r.computeNs},\"state\":\"${r.state}\",\"incomplete\":${r.incomplete},\"results_complete\":${r.resultsComplete},\"provisional\":${r.provisional},\"owner_accepted\":${r.ownerAccepted},\"queue_drops\":${r.queueDrops},\"worker_errors\":${r.workerErrors},\"decision_count\":${r.decisions.size},\"serialized_decision_count\":${minOf(64,r.decisions.size)},\"behavior_warning_count\":${r.behaviorWarnings.size},\"behavior_warning_overflow\":${r.behaviorWarningsOverflow},\"behavior_warnings\":$warnings$fraud,\"automatic_alert\":false,\"identity_verified\":false,\"decisions\":$decisions}"
        }
    }
}
