package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedWriter
import java.io.StringWriter
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VadDiagnosticWriterTest {
    private class ObservedWriter:BufferedWriter(StringWriter()) {
        val text=StringBuilder();val eosFlushed=CountDownLatch(1);val anyFlushed=CountDownLatch(1)
        @Volatile var visible=""
        override fun write(s:String,off:Int,len:Int) { synchronized(text) { text.append(s,off,off+len) } }
        override fun flush() {
            visible=synchronized(text) { text.toString() }
            anyFlushed.countDown()
            if(visible.contains("\"kind\":\"EOS\""))eosFlushed.countDown()
        }
    }
    @Test fun eosFlushesCompleteLinesWhileServiceRemainsOpen() {
        val dir=Files.createTempDirectory("vad-eos-test").toFile();val observed=ObservedWriter()
        val writer=VadDiagnosticWriter(dir,60000) { observed }
        writer.offer(VadAnnotation(VadKey(1,2),0,256,"SCORE",.4f))
        writer.offer(VadAnnotation(VadKey(1,2),256,256,"EOS"))
        assertTrue(observed.eosFlushed.await(2,TimeUnit.SECONDS))
        assertTrue(observed.visible.endsWith("\n"));assertEquals(2,observed.visible.lines().count { it.isNotBlank() })
        // EOS is a flush barrier, not a call/service/channel close.
        writer.offer(VadAnnotation(VadKey(1,3),0,256,"SCORE",.5f))
        writer.close();assertTrue(writer.awaitClosed(2000));assertEquals(0L,writer.errors)
    }
    @Test fun periodicFlushesIdleBufferedTailWithoutEosOrClose() {
        val dir=Files.createTempDirectory("vad-period-test").toFile();val observed=ObservedWriter()
        val writer=VadDiagnosticWriter(dir,20) { observed }
        writer.offer(VadAnnotation(VadKey(1,2),0,10,"SCORE_EOS",.4f,246))
        assertTrue(observed.anyFlushed.await(2,TimeUnit.SECONDS))
        assertTrue(observed.visible.contains("\"source_end\":10"));assertTrue(observed.visible.endsWith("\n"))
        writer.close();assertTrue(writer.awaitClosed(2000))
    }
    @Test fun blockedDiskCannotBlockOffersAndCloseDrainsAcceptedQueue() {
        val dir=Files.createTempDirectory("vad-block-test").toFile()
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val writer=VadDiagnosticWriter(dir,20) {
            object:BufferedWriter(StringWriter()) {
                override fun write(s:String,off:Int,len:Int) { entered.countDown();release.await(2,TimeUnit.SECONDS) }
            }
        }
        val a=VadAnnotation(VadKey(1,2),0,256,"SCORE",.4f)
        writer.offer(a);assertTrue(entered.await(2,TimeUnit.SECONDS))
        repeat(150) { writer.offer(a) };assertTrue(writer.drops>0)
        writer.close();writer.offer(a);release.countDown()
        assertTrue(writer.awaitClosed(2000));assertEquals(0L,writer.errors)
    }
}
