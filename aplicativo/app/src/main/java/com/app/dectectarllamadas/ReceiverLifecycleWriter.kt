package com.app.dectectarllamadas

import java.io.File
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal data class ReceiverLifecycleRecord(val event:String,val monotonicMs:Long,
    val receiver:Long,val epoch:Long,val reason:String?=null,val boot:Long?=null,
    val session:Long?=null,val offset:Long?=null,val endOffset:Long?=null,
    val rawBytes:Long?=null,val melFrames:Long?=null,val rejected:Long?=null,
    val framerDiscarded:Long?=null,val vadDrops:Long?=null,val vadFailures:Long?=null,
    val wallTimeMs:Long=System.currentTimeMillis())

/** PRIVATE metadata only. Receiver enqueues bounded records; only this worker
 * touches disk. No addresses, speech, exception messages or arbitrary text.
 * Existing files are preserved. Quota/cap/drop/errors remain explicit.
 */
internal class ReceiverLifecycleWriter(directory:File,private val maxBytes:Int=2*1024*1024,
    private val capacity:Int=128,private val maxFiles:Int=64,
    private val writerFactory:(File)->java.io.BufferedWriter={ it.bufferedWriter() }):AutoCloseable {
    private val queue=ArrayBlockingQueue<ReceiverLifecycleRecord>(capacity)
    private val lifecycle=Any()
    private val completed=Object()
    @Volatile private var stopping=false
    @Volatile private var done=false
    @Volatile var drops=0L;private set
    @Volatile var errors=0L;private set
    init {
        require(maxBytes>0 && capacity>0 && maxFiles>0)
        thread(name="ReceiverLifecycleDisk",isDaemon=true) {
            try {
                check(directory.exists() || directory.mkdirs())
                if((directory.listFiles { f -> f.name.startsWith("RECEIVER_LIFECYCLE_") }?.size ?: 0)>=maxFiles) {
                    errors++;return@thread
                }
                writerFactory(File(directory,"RECEIVER_LIFECYCLE_${UUID.randomUUID()}.jsonl")).use { writer ->
                    var bytes=0
                    while(!stopping || queue.isNotEmpty()) {
                        val record=queue.poll(100,TimeUnit.MILLISECONDS) ?: continue
                        val line=serialize(record)+"\n"
                        if(bytes+line.length<=maxBytes) { writer.write(line);writer.flush();bytes+=line.length }
                        else drops++
                    }
                }
            } catch(_:Exception) { errors++ }
            finally { synchronized(completed) { done=true;completed.notifyAll() } }
        }
    }
    fun offer(record:ReceiverLifecycleRecord)=synchronized(lifecycle) {
        if(stopping || !queue.offer(record))drops++
    }
    override fun close()=synchronized(lifecycle) { stopping=true }
    /** Tests only; never wait from the receiver/native lifecycle. */
    fun awaitClosed(timeoutMs:Long):Boolean {
        val deadline=System.nanoTime()+timeoutMs*1_000_000
        synchronized(completed) {
            while(!done) {
                val ms=(deadline-System.nanoTime())/1_000_000
                if(ms<=0)return false
                completed.wait(ms)
            }
        }
        return true
    }
    companion object {
        internal fun serialize(r:ReceiverLifecycleRecord):String {
            fun label(s:String?)=s?.let { "\""+it.take(96).replace(Regex("[^A-Za-z0-9_/-]"),"_")+"\"" } ?: "null"
            return "{\"event\":${label(r.event)},\"monotonic_ms\":${r.monotonicMs},\"wall_time_ms\":${r.wallTimeMs},\"receiver\":${r.receiver},\"epoch\":${r.epoch},\"reason\":${label(r.reason)},\"boot\":${r.boot},\"session\":${r.session},\"offset\":${r.offset},\"end_offset\":${r.endOffset},\"raw_bytes\":${r.rawBytes},\"mel_frames\":${r.melFrames},\"rejected\":${r.rejected},\"framer_discarded\":${r.framerDiscarded},\"vad_drops\":${r.vadDrops},\"vad_failures\":${r.vadFailures}}"
        }
    }
}
