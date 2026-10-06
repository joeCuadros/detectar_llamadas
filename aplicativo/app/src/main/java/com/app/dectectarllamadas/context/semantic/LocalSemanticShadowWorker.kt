package com.app.dectectarllamadas.context.semantic

import android.content.Context
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.semanticbridge.LocalWindowModel
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Shadow diagnostics only: never updates baseline/UI or generates fraud warnings. */
internal class LocalSemanticShadowWorker(context:Context):AutoCloseable {
    companion object {
        // Process-wide owner survives service generations: old native completion/cleanup
        // must precede a successor's engine preparation, not overlap on another executor.
        private val sdkOwner=Executors.newSingleThreadExecutor { r ->
            Thread(r,"SemanticLocalOwner").apply{isDaemon=true} }
    }
    private val stopped=AtomicBoolean()
    private val executor=sdkOwner
    private val journal=SemanticShadowJournal(File(context.filesDir,"diagnostics"))
    private lateinit var coordinator:SemanticInferenceCoordinator
    @Volatile private var scorer:LocalSemanticScorer?=null
    init {
        fun ownerScorer():LocalSemanticScorer {
            scorer?.let{return it}
            check(!stopped.get())
            val prompt=context.assets.open("semantic/v8-prompt.txt").use{it.readBytes().toString(Charsets.UTF_8)}
            val schema=context.assets.open("semantic/v8-schema.json").use{it.readBytes().toString(Charsets.UTF_8)}
            val runtime=LocalWindowModel(context,File(context.filesDir,"models/gemma-4-E2B-it.litertlm"),prompt,schema)
            return LocalSemanticScorer(runtime,{coordinator.isCurrent(it)},
                {coordinator.isSourceCompatible(it)},journal).also{scorer=it}
        }
        coordinator=SemanticInferenceCoordinator(SemanticScorer{ownerScorer().score(it)},{value ->
            journal.offer(mapOf("event" to "publication","monotonic_ns" to System.nanoTime(),
                "fingerprint" to value.input.fingerprint,"generation" to value.input.generation,
                "boot" to value.input.session?.boot,"session" to value.input.session?.session,
                "status" to value.result.status.name,"category" to value.result.windowHypothesis?.category?.name,
                "capture_incomplete" to value.input.incomplete,"window_truncated" to value.input.truncated,
                "fragment_count" to value.input.components.sumOf{it.segments.size},
                "fragment_utf16_lengths" to value.input.components.flatMap{it.segments}.map{it.text.length},
                "fragment_source_starts" to value.input.components.flatMap{it.segments}.map{it.start},
                "fragment_source_ends" to value.input.components.flatMap{it.segments}.map{it.end},
                "fragment_revision_ns" to value.input.components.flatMap{it.segments}.map{it.revisionNs},
                "fragment_provisional" to value.input.components.flatMap{it.segments}.map{it.provisional},
                "fragment_original_sha256s" to value.input.components.flatMap{it.segments}.map { segment ->
                    java.security.MessageDigest.getInstance("SHA-256").digest(segment.text.toByteArray(Charsets.UTF_8))
                        .joinToString(""){"%02x".format(it.toInt() and 255)} },
                "shadow_only" to true,"revisable" to value.revisable))
        },executor=executor,shutdownExecutorOnClose=false,onHistory={journal.offerHistory(it)})
        executor.execute{if(!stopped.get()) ownerScorer().prepare()}
    }
    fun offer(snapshot:ContextSnapshot) {
        if(!stopped.get()) coordinator.submit(snapshot) // bounded input builder + scheduling only
    }
    override fun close() {
        if(!stopped.compareAndSet(false,true)) return
        scorer?.requestStop(); coordinator.close()
        executor.execute{try{scorer?.close()}finally{journal.close()}}
        // Shared owner remains idle for a later service generation. It holds no model after cleanup.
    }
}
