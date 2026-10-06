package com.app.dectectarllamadas.context.semantic

import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Bounded metadata-only diagnostics: never writes transcript, inferred identities or alert state. */
internal class SemanticShadowJournal(private val directory:File):AutoCloseable {
    private val queue=ArrayBlockingQueue<String>(128)
    private val stopped=AtomicBoolean()
    @Volatile var drops=0L; private set
    @Volatile var errors=0L; private set
    private val worker=thread(name="SemanticJournal",isDaemon=true) {
        try {
            directory.mkdirs()
            val file=File(directory,"semantic-shadow-${System.currentTimeMillis()}-${System.nanoTime()}.jsonl")
            file.createNewFile()
            file.bufferedWriter().use { out ->
                while(!stopped.get() || queue.isNotEmpty()) {
                    val line=queue.poll(100,TimeUnit.MILLISECONDS) ?: continue
                    out.write(line); out.newLine(); out.flush()
                }
            }
        } catch(_:Exception) { errors++ }
    }
    fun offer(fields:Map<String,Any?>) {
        if(stopped.get()) return
        fun escaped(s:String)="\""+s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r")+"\""
        val line=fields.entries.joinToString(",","{","}"){(key,value) -> escaped(key)+":"+when(value) {
            null -> "null"; is Number,is Boolean -> value.toString()
            is List<*> -> value.take(32).joinToString(",","[","]") { item ->
                if(item is Number || item is Boolean) item.toString() else escaped(item.toString().take(256)) }
            else -> escaped(value.toString().take(256)) } }
        if(!queue.offer(line)) drops++
    }
    fun offerHistory(event:SemanticHistoryEvent) {
        val entry=event.entry
        offer(mapOf("event" to "historical_window","action" to event.action.name,
            "monotonic_ns" to System.nanoTime(),"started_ns" to entry.startedNs,"completed_ns" to entry.completedNs,
            "fingerprint" to entry.input.fingerprint,"request_key" to entry.result.windowHypothesis?.requestKey,
            "boot" to entry.input.session?.boot,"session" to entry.input.session?.session,
            "generation" to entry.input.generation,"capture_incomplete" to entry.input.incomplete,
            "window_truncated" to entry.input.truncated,"category" to entry.result.windowHypothesis?.category?.name,
            "model" to entry.result.model?.name,"model_revision" to entry.result.model?.revision,
            "model_sha256" to entry.result.model?.artifactSha256,
            "evaluation_profile" to entry.result.evaluationProfile.id,
            "prompt_sha256" to entry.result.evaluationProfile.promptSha,
            "schema_sha256" to entry.result.evaluationProfile.schemaSha,
            "envelope_kind" to entry.result.evaluationProfile.envelopeKind,
            "source_starts" to entry.input.components.flatMap{it.segments}.map{it.start},
            "source_ends" to entry.input.components.flatMap{it.segments}.map{it.end},
            "source_revision_ns" to entry.input.components.flatMap{it.segments}.map{it.revisionNs},
            "historical_only" to true,"current_assessment" to false,"actionable_alert" to false) +
            (entry.result.windowPlan?.journalFields() ?: emptyMap()))
    }
    override fun close() { stopped.set(true) } // no join on audio/main
}
