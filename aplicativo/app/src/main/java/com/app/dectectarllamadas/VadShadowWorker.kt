package com.app.dectectarllamadas

import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

internal interface VadBackend : AutoCloseable {
    fun reset()
    fun score(samples: FloatArray): Float
}
internal data class VadAnnotation(val key: VadKey?, val start: Long, val end: Long, val kind: String,
    val score: Float? = null, val paddedSamples: Int = 0, val melIdentityMatched: Boolean = false,
    val generation: Long = 0)

/** Inference owner only. Gaps stay UNKNOWN; never insert waveform zeros for missing data. */
internal class VadAccumulator(private val backend: VadBackend, private val emit: (VadAnnotation)->Unit) {
    private var key: VadKey?=null
    private var next: Long?=null
    private val pending=FloatArray(256)
    private var used=0
    private var start=0L
    private val retired=ArrayDeque<VadKey>()
    fun reset() { backend.reset();key=null;next=null;used=0 }
    fun discard(reason:String):VadAnnotation? {
        val annotation=if(used>0)VadAnnotation(key,start,start+used,reason) else null
        reset();return annotation
    }
    private fun retire(k: VadKey) { retired.add(k);if(retired.size>64)retired.removeFirst() }
    fun accept(p: VadPacket) {
        if(p.heartbeat || p.key in retired)return
        if(key!=p.key) {
            key?.let { retire(it) }
            if(p.endSession) {
                emit(VadAnnotation(p.key,0,p.offset,"UNKNOWN_EOS_WITHOUT_DATA"))
                emit(VadAnnotation(p.key,p.offset,p.offset,"EOS"));retire(p.key);reset();return
            }
            reset();key=p.key;next=p.offset
            if(p.offset>0)emit(VadAnnotation(key,0,p.offset,"UNKNOWN_LATE_JOIN"))
        }
        val expected=next?:p.offset
        if(p.offset<expected)return // duplicates/reordered data cannot repeat inference
        if(p.offset>expected) {
            val unknownStart=if(used>0)start else expected
            emit(VadAnnotation(key,unknownStart,p.offset,"UNKNOWN_GAP"))
            backend.reset();used=0
        }
        if(p.endSession) {
            if(used>0) {
                pending.fill(0f,used,256) // EOS decision only, annotated actual source span
                emit(VadAnnotation(key,start,start+used,"SCORE_EOS",backend.score(pending.copyOf()),256-used))
            }
            emit(VadAnnotation(key,p.offset,p.offset,"EOS"));retire(p.key);reset();return
        }
        for(i in p.samples.indices) {
            if(used==0)start=p.offset+i
            pending[used++]=p.samples[i]/32768f
            if(used==256) {
                emit(VadAnnotation(key,start,start+256,"SCORE",backend.score(pending.copyOf())))
                used=0
            }
        }
        next=p.offset+p.samples.size
    }
}

/** offer() is bounded/nonblocking; only this daemon creates, calls and closes the backend. */
internal class VadShadowWorker(private val factory:()->VadBackend, private val emit:(VadAnnotation)->Unit,
    private val capacity:Int=32) : AutoCloseable {
    private data class Job(val epoch:Long,val packet:VadPacket)
    private val lock=Object()
    private val queue=ArrayBlockingQueue<Job>(capacity)
    private var epoch=0L
    private var key:VadKey?=null
    private var melKey:VadKey?=null
    private val retired=ArrayDeque<VadKey>()
    private var stopped=false
    @Volatile var drops=0L;private set
    @Volatile var failures=0L;private set
    @Volatile var invalidations=0L;private set
    @Volatile var completed=false;private set
    init { require(capacity>0);thread(name="SileroShadow",isDaemon=true) { run() } }
    fun melIdentity(boot:Long,session:Long)=synchronized(lock) { melKey=VadKey(boot,session) }
    fun offer(packet:VadPacket):Boolean=synchronized(lock) {
        if(stopped)return false
        if(packet.heartbeat)return true
        if(packet.key in retired)return false
        if(key!=packet.key) {
            if(key!=null) {
                invalidations++
                emit(VadAnnotation(key,0,0,"UNKNOWN_SESSION_QUEUE_INVALIDATION",generation=epoch))
            }
            key?.let { retired.add(it);if(retired.size>64)retired.removeFirst() }
            epoch++;queue.clear();key=packet.key
        }
        if(packet.endSession) { retired.add(packet.key);if(retired.size>64)retired.removeFirst() }
        if(!queue.offer(Job(epoch,packet))) {
            drops++;epoch++;queue.clear()
            invalidations++
            emit(VadAnnotation(packet.key,0,0,"UNKNOWN_OVERFLOW_QUEUE_INVALIDATION",generation=epoch))
            queue.offer(Job(epoch,packet)) // new epoch discards buffered/in-flight old state
            lock.notifyAll();return false
        }
        lock.notifyAll();true
    }
    override fun close()=synchronized(lock) { stopped=true;epoch++;queue.clear();lock.notifyAll() }
    private fun run() {
        var backend:VadBackend?=null
        try {
            backend=factory()
            var active=-1L
            var jobEpoch=-1L
            fun publish(annotation:VadAnnotation)=synchronized(lock) {
                if(!stopped && jobEpoch==epoch)emit(annotation.copy(generation=jobEpoch,melIdentityMatched=annotation.key!=null && annotation.key==melKey))
            }
            val accumulator=VadAccumulator(backend,::publish)
            while(true) {
                val job=synchronized(lock) {
                    while(queue.isEmpty() && !stopped)lock.wait()
                    if(stopped)null else queue.poll()
                }?:break
                jobEpoch=job.epoch
                if(job.epoch!=active) {
                    accumulator.discard("UNKNOWN_GENERATION_PARTIAL_DISCARDED")?.let(::publish)
                    active=job.epoch
                }
                try { accumulator.accept(job.packet) }
                catch(_:Exception) {
                    failures++
                    accumulator.discard("UNKNOWN_BACKEND_FAILURE")?.let(::publish)
                }
            }
        } catch(_:Exception) {
            failures++
            synchronized(lock) { if(!stopped)emit(VadAnnotation(key,0,0,"UNKNOWN_WORKER_FAILED",generation=epoch)) }
        }
        finally {
            try { backend?.close() }catch(_:Exception){}
            synchronized(lock) { stopped=true;epoch++;queue.clear() }
            completed=true
        }
    }
}
