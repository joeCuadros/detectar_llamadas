package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

class MelDiagnosticWriterTest {
    private fun wire(offset: Int,session: Int = 1,eos: Boolean = false): ByteArray {
        val bytes = ByteArray(if(eos)32 else 112)
        val h = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        h.put(byteArrayOf(77,69,76,49));h.putInt(123);h.putInt(session);h.putInt(offset)
        h.putShort(8000);h.putShort(if(eos)0 else 1);h.putShort(if(eos)0 else 80);h.put(1);h.put(80)
        h.putShort(if(eos)1 else if(offset==0)4 else 0);h.putShort(1);h.putInt(0)
        if(!eos)h.put(ByteArray(80) { 99 })
        val crc=CRC32().apply {update(bytes,0,28);update(bytes,32,bytes.size-32)}
        h.putInt(28,crc.value.toInt());return bytes
    }
    private fun send(writer: MelDiagnosticWriter,wire: ByteArray) = writer.offer(wire,MelTransport.decode(wire)!!)
    @Test fun exactWireImmutableReplayAndFinalMetadata() {
        val root=Files.createTempDirectory("mel-diagnostic").toFile()
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val writer=MelDiagnosticWriter(root,beforeWrite={entered.countDown();release.await(4,TimeUnit.SECONDS)})
        try {
            val first=wire(0);val original=first.copyOf(); assertTrue(send(writer,first))
            assertTrue(entered.await(4,TimeUnit.SECONDS));first.fill(0)
            val second=wire(80);val end=wire(160,eos=true)
            assertTrue(send(writer,second));assertTrue(send(writer,end));release.countDown()
            writer.close();assertTrue(writer.awaitClosed(4000))
            val raw=root.listFiles()!!.single { it.extension=="mel1" }.readBytes()
            assertArrayEquals(original+second+end,raw)
            val packets=MelStreamFramer().feed(raw).map { MelTransport.decode(it)!! }
            assertEquals(listOf(0L,80L,160L),packets.map { it.offset })
            val metadata=root.listFiles()!!.single {it.extension=="json"}.readText()
            assertTrue(metadata.contains("\"incomplete\":false"));assertTrue(metadata.contains("\"eos_written\":true"))
        } finally {release.countDown();writer.close();writer.awaitClosed(4000);root.deleteRecursively()}
    }
    @Test fun queueFullDoesNotBlockAndReservedEosDrainsAfterData() {
        val root=Files.createTempDirectory("mel-diagnostic").toFile()
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val writer=MelDiagnosticWriter(root,beforeWrite={entered.countDown();release.await(4,TimeUnit.SECONDS)})
        try {
            assertTrue(send(writer,wire(0)));assertTrue(entered.await(4,TimeUnit.SECONDS))
            repeat(32) {assertTrue(send(writer,wire((it+1)*80)))}
            assertFalse(send(writer,wire(33*80)));assertTrue(send(writer,wire(34*80,eos=true)))
            release.countDown();writer.close();assertTrue(writer.awaitClosed(4000))
            val metadata=root.listFiles()!!.single {it.extension=="json"}.readText()
            assertTrue(metadata.contains("\"writer_drops\":1"));assertTrue(metadata.contains("\"incomplete\":true"))
            val packets=MelStreamFramer().feed(root.listFiles()!!.single {it.extension=="mel1"}.readBytes())
            assertEquals(34,packets.size);assertTrue(MelTransport.decode(packets.last())!!.endSession)
        } finally {release.countDown();writer.close();writer.awaitClosed(4000);root.deleteRecursively()}
    }
    @Test fun capsAndMissingEosProduceBoundedIncompleteFiles() {
        val root=Files.createTempDirectory("mel-diagnostic").toFile()
        val writer=MelDiagnosticWriter(root,maxBytes=256,maxSourceSamples=160)
        try {
            assertTrue(send(writer,wire(0)));assertTrue(send(writer,wire(80)));assertFalse(send(writer,wire(160)))
            writer.close();assertTrue(writer.awaitClosed(4000))
            val raw=root.listFiles()!!.single {it.extension=="mel1"};assertEquals(224,raw.length())
            val metadata=root.listFiles()!!.single {it.extension=="json"}.readText()
            assertTrue(metadata.contains("\"cap_reached\":true"));assertTrue(metadata.contains("\"eos_written\":false"))
            assertTrue(metadata.contains("\"incomplete\":true"));assertFalse(send(writer,wire(240)))
        } finally {writer.close();writer.awaitClosed(4000);root.deleteRecursively()}
    }
    @Test fun separateSessionsAndOffsetsRemainUnfilled() {
        val root=Files.createTempDirectory("mel-diagnostic").toFile();val writer=MelDiagnosticWriter(root)
        try {
            send(writer,wire(0));send(writer,wire(800));send(writer,wire(880,eos=true))
            send(writer,wire(0,2));send(writer,wire(80,2,eos=true));writer.close();assertTrue(writer.awaitClosed(4000))
            assertEquals(2,root.listFiles()!!.count {it.extension=="mel1"})
            val metadata=root.listFiles()!!.filter {it.extension=="json"}.map {it.readText()}
            assertTrue(metadata.any {it.contains("\"source_gaps\":1")&&it.contains("\"incomplete\":true")})
            assertTrue(metadata.any {it.contains("\"session\":2")&&it.contains("\"incomplete\":false")})
        } finally {writer.close();writer.awaitClosed(4000);root.deleteRecursively()}
    }
    @Test fun reservedEosExhaustionIsExplicitAndShutdownRetainsLastSession() {
        val root=Files.createTempDirectory("mel-diagnostic").toFile()
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val writer=MelDiagnosticWriter(root,beforeWrite={entered.countDown();release.await(4,TimeUnit.SECONDS)})
        try {
            assertTrue(send(writer,wire(0)));assertTrue(entered.await(4,TimeUnit.SECONDS))
            assertTrue(send(writer,wire(80,eos=true)))
            for(session in 2..4) {assertTrue(send(writer,wire(0,session)));assertTrue(send(writer,wire(80,session,eos=true)))}
            assertTrue(send(writer,wire(0,5)));assertFalse(send(writer,wire(80,5,eos=true)))
            release.countDown();writer.close();assertTrue(writer.awaitClosed(4000))
            val metadata=root.listFiles()!!.filter {it.extension=="json"}.map {it.readText()}
            assertEquals(5,metadata.size)
            assertTrue(metadata.any {it.contains("\"session\":5")&&it.contains("\"eos_drops\":1")&&it.contains("\"incomplete\":true")})
        } finally {release.countDown();writer.close();writer.awaitClosed(4000);root.deleteRecursively()}
    }
    @Test fun diskErrorsAreCountedWithoutBlockingOfferOrShutdown() {
        val root=Files.createTempDirectory("mel-diagnostic").toFile();val blocked=root.resolve("not-directory")
        blocked.writeText("fixture");val writer=MelDiagnosticWriter(blocked)
        try {
            assertTrue(send(writer,wire(0)));assertTrue(send(writer,wire(80,eos=true)))
            writer.close();assertTrue(writer.awaitClosed(4000));assertTrue(writer.errors>0)
        } finally {writer.close();writer.awaitClosed(4000);root.deleteRecursively()}
    }
}
