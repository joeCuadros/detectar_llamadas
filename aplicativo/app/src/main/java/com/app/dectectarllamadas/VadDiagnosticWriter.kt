package com.app.dectectarllamadas

import java.io.File
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

/** Callback only enqueues: disk cannot block receiver or inference cancellation lock. */
internal class VadDiagnosticWriter(directory:File,
    private val flushIntervalMs:Long=1000,
    private val writerFactory:(File)->java.io.BufferedWriter={ it.bufferedWriter() }):AutoCloseable {
    private val queue=ArrayBlockingQueue<VadAnnotation>(128)
    private val lifecycle=Any()
    private val completion=Object()
    @Volatile private var stopping=false
    @Volatile private var completed=false
    @Volatile var drops=0L;private set
    @Volatile var errors=0L;private set
    init {
        require(flushIntervalMs>0)
        thread(name="VadShadowDisk",isDaemon=true) {
            try {
                directory.mkdirs()
                if((directory.listFiles { f -> f.name.startsWith("VAD_SHADOW_") }?.size ?: 0)>=32) {
                    errors++;return@thread // preserve existing files; bounded directory quota
                }
                writerFactory(File(directory,"VAD_SHADOW_${UUID.randomUUID()}.jsonl")).use { writer ->
                    var bytes=0
                    var dirty=false
                    var lastFlush=System.nanoTime()
                    while(!stopping || queue.isNotEmpty()) {
                        val a=queue.poll(100,java.util.concurrent.TimeUnit.MILLISECONDS)
                        if(a==null) {
                            if(dirty && System.nanoTime()-lastFlush>=flushIntervalMs*1_000_000) {
                                writer.flush();dirty=false;lastFlush=System.nanoTime()
                            }
                            continue
                        }
                        val line="{\"mode\":\"SHADOW_NO_GATING\",\"boot\":${a.key?.boot},\"session\":${a.key?.session},\"source_start\":${a.start},\"source_end\":${a.end},\"observed_watermark\":${if(a.score!=null)a.end else "null"},\"kind\":\"${a.kind}\",\"score_uncalibrated\":${a.score},\"eos_decision_padding\":${a.paddedSamples},\"mel_identity_matched\":${a.melIdentityMatched},\"generation\":${a.generation}}\n"
                        if(bytes+line.length<=2*1024*1024) { writer.write(line);bytes+=line.length;dirty=true }else drops++
                        if(dirty && (a.kind=="EOS" || System.nanoTime()-lastFlush>=flushIntervalMs*1_000_000)) {
                            writer.flush();dirty=false;lastFlush=System.nanoTime()
                        }
                    }
                }
            }catch(_:Exception) { errors++ }
            finally { synchronized(completion) { completed=true;completion.notifyAll() } }
        }
    }
    fun offer(a:VadAnnotation)=synchronized(lifecycle) { if(stopping || !queue.offer(a))drops++ }
    override fun close()=synchronized(lifecycle) { stopping=true }
    /** Tests/diagnostic tooling only; NEVER called by receiver or inference owner. */
    fun awaitClosed(timeoutMs:Long):Boolean {
        val deadline=System.nanoTime()+timeoutMs*1_000_000
        synchronized(completion) {
            while(!completed) {
                val remaining=(deadline-System.nanoTime())/1_000_000
                if(remaining<=0)return false
                completion.wait(remaining)
            }
        }
        return true
    }
}
