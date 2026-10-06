package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test
import java.util.zip.CRC32
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VadShadowTest {
    private fun wire(count:Int=4,flags:Int=0):ByteArray {
        val a=ByteArray(32+if(count>0)4+count/2 else 0)
        "VAD1".toByteArray().copyInto(a)
        fun put(i:Int,v:Long,n:Int) { repeat(n) { a[i+it]=(v ushr (8*it)).toByte() } }
        put(4,1,4);put(8,2,4);put(16,8000,2);put(18,count.toLong(),2);put(20,(a.size-32).toLong(),2)
        a[22]=1;a[23]=1;put(24,flags.toLong(),2);put(26,1,2)
        if(count>0) { a[36]=0x21;if(count>2)a[37]=0x03 }
        val crc=CRC32().apply { update(a,0,28);update(a,32,a.size-32) };put(28,crc.value,4)
        return a
    }
    private class Fake:VadBackend {
        var resets=0;val chunks=mutableListOf<FloatArray>()
        override fun reset() { resets++ }
        override fun score(samples:FloatArray):Float { chunks.add(samples.copyOf());return .6f }
        override fun close() {}
    }
    @Test fun imaVectorCrcAndFragmentedMixedFramer() {
        val data=wire();assertArrayEquals(shortArrayOf(0,1,4,8),VadTransport.decode(data)!!.samples)
        val f=MelStreamFramer();val received=mutableListOf<ByteArray>()
        val stream=byteArrayOf(0,1,2)+data+wire(0,2)+data
        stream.forEach { received.addAll(f.feed(byteArrayOf(it))) }
        assertEquals(3,received.size)
        data[36]=(data[36].toInt() xor 1).toByte();assertNull(VadTransport.decode(data))
        assertEquals(0,MelStreamFramer().feed(data).size)
    }
    @Test fun mixedMelPcmVadAndCrcResyncWithoutMelMutation() {
        val mel=wire(0,2);"MEL1".toByteArray().copyInto(mel);mel[23]=80
        fun crc(a:ByteArray) { val c=CRC32().apply { update(a,0,28);update(a,32,a.size-32) }.value;repeat(4) { a[28+it]=(c ushr (8*it)).toByte() } }
        crc(mel)
        val pcm=ByteArray(24);"PCM1".toByteArray().copyInto(pcm);pcm[16]=0x40;pcm[17]=0x1f;pcm[20]=2
        val bad=wire();bad[36]=0x22
        val original=mel.copyOf()
        val frames=MelStreamFramer().feed(mel+bad+pcm+wire())
        assertEquals(3,frames.size)
        assertArrayEquals(original,frames[0]);assertTrue(MelTransport.decode(frames[0])!!.heartbeat)
        assertArrayEquals(pcm,frames[1]);assertNotNull(VadTransport.decode(frames[2]))
    }
    @Test fun gapIsUnknownResetPartialNoZerosAndEosPaddingOnly() {
        val backend=Fake();val annotations=mutableListOf<VadAnnotation>();val a=VadAccumulator(backend,annotations::add)
        val key=VadKey(1,1)
        a.accept(VadPacket(key,0,ShortArray(100){1000},0))
        a.accept(VadPacket(key,200,ShortArray(100){2000},0))
        a.accept(VadPacket(key,300,shortArrayOf(),1))
        assertEquals(1,backend.chunks.size)
        assertTrue(backend.resets>=2)
        val score=annotations.first { it.score!=null }
        assertEquals(200L,score.start);assertEquals(300L,score.end);assertEquals(156,score.paddedSamples)
        assertTrue(backend.chunks[0].take(100).all { it==2000/32768f })
        assertTrue(backend.chunks[0].drop(100).all { it==0f })
        assertEquals("UNKNOWN_GAP",annotations.first { it.kind.startsWith("UNKNOWN") }.kind)
        a.accept(VadPacket(key,300,ShortArray(256),0));assertEquals(1,backend.chunks.size)
    }
    @Test fun heartbeatDoesNotStartAndSilenceDoesNotEndCall() {
        val b=Fake();val out=mutableListOf<VadAnnotation>();val a=VadAccumulator(b,out::add)
        a.accept(VadPacket(VadKey(9,9),100,shortArrayOf(),2));assertTrue(out.isEmpty())
        a.accept(VadPacket(VadKey(1,1),0,ShortArray(256),0))
        assertEquals("SCORE",out.single().kind)
    }
    @Test fun sessionChangesResetAndRejectRetiredDuplicates() {
        val b=Fake();val out=mutableListOf<VadAnnotation>();val a=VadAccumulator(b,out::add)
        val first=VadKey(1,1);val second=VadKey(1,2)
        a.accept(VadPacket(first,0,ShortArray(120){100},0))
        a.accept(VadPacket(second,40,ShortArray(240){200},0))
        a.accept(VadPacket(first,120,ShortArray(240){300},0))
        a.accept(VadPacket(second,280,ShortArray(16){200},0))
        assertEquals(1,b.chunks.size);assertTrue(b.chunks[0].all { it==200/32768f })
        assertTrue(out.any { it.kind=="UNKNOWN_LATE_JOIN" && it.start==0L && it.end==40L })
    }
    @Test fun failedBackendIsUnknownNotSilentScoreAndDoesNotEscapeWorker() {
        val event=CountDownLatch(1);val out=mutableListOf<VadAnnotation>()
        val worker=VadShadowWorker({ object:VadBackend {
            override fun reset() {}
            override fun score(samples:FloatArray):Float = throw IllegalStateException("mock")
            override fun close() {}
        } },{ synchronized(out) { out.add(it) };if(it.kind=="UNKNOWN_BACKEND_FAILURE")event.countDown() })
        val key=VadKey(1,2)
        worker.offer(VadPacket(key,0,ShortArray(240),0))
        worker.offer(VadPacket(key,240,ShortArray(16),0))
        assertTrue(event.await(2,TimeUnit.SECONDS));assertEquals(1L,worker.failures)
        assertFalse(out.any { it.score!=null })
        assertTrue(out.any { it.kind=="UNKNOWN_BACKEND_FAILURE" && it.start==0L && it.end==256L })
        worker.close()
    }
    @Test fun overflowAndCloseCancelLateInference() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1);val result=mutableListOf<VadAnnotation>()
        val w=VadShadowWorker({ object:VadBackend {
            override fun reset() {}
            override fun score(samples:FloatArray):Float { entered.countDown();release.await(2,TimeUnit.SECONDS);return .9f }
            override fun close() {}
        } },{ synchronized(result) { result.add(it) } },1)
        val key=VadKey(1,1)
        w.offer(VadPacket(key,0,ShortArray(240),0));w.offer(VadPacket(key,240,ShortArray(240),0))
        // Ensure an inference starts; initial queue scheduling may drop the first packet.
        for(i in 2..10) { if(entered.count==0L)break;w.offer(VadPacket(key,i*240L,ShortArray(240),0));Thread.sleep(10) }
        assertTrue(entered.await(2,TimeUnit.SECONDS))
        w.offer(VadPacket(key,3000,ShortArray(240),0));w.offer(VadPacket(key,3240,ShortArray(240),0))
        assertTrue(w.drops>0);w.close();release.countDown()
        val until=System.nanoTime()+2_000_000_000
        while(!w.completed && System.nanoTime()<until)Thread.sleep(5)
        assertTrue(w.completed);assertFalse(result.any { it.score!=null })
    }
}
