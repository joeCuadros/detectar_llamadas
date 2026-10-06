package com.app.dectectarllamadas

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.json.JSONObject
import java.io.File
import android.os.Bundle

class SileroSmokeTest {
    @Test fun officialModelZeroChunkAndResetGolden() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val bytes=context.assets.open("vad/silero_vad.onnx").use { it.readBytes() }
        SileroOnnxBackend(bytes).use { backend ->
            val golden=floatArrayOf(.017367452f,.017466724f,.022407234f,.014889181f,.011104941f)
            golden.forEach { assertEquals(it,backend.score(FloatArray(256)),.00001f) }
            backend.reset()
            assertEquals(golden[0],backend.score(FloatArray(256)),0.000001f)
        }
    }
    @Test fun privateAdpcmReplayAgainstHostGolden() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val args=InstrumentationRegistry.getArguments()
        val wireName=args.getString("vadWirePath")
        val expectedName=args.getString("vadExpectedPath")
        assumeTrue("Private replay arguments not supplied",wireName!=null && expectedName!=null)
        val context=instrument.targetContext
        fun privateFile(name:String):File {
            require(!File(name).isAbsolute)
            val root=context.filesDir.canonicalFile
            val file=File(root,name).canonicalFile
            require(file.path.startsWith(root.path+File.separator) && file.isFile)
            require(file.length()<=4L*1024*1024)
            return file
        }
        val wire=privateFile(wireName!!).readBytes()
        val golden=JSONObject(privateFile(expectedName!!).readText())
        assertEquals(SileroOnnxBackend.MODEL_SHA256,golden.getString("model_sha256").lowercase())
        val expected=golden.getJSONArray("scores")
        val annotations=mutableListOf<VadAnnotation>()
        var packetSamples=0L;var eos=0;var packets=0
        val before=System.nanoTime()
        SileroOnnxBackend(context.assets.open("vad/silero_vad.onnx").use { it.readBytes() }).use { backend ->
            val accumulator=VadAccumulator(backend,annotations::add)
            val framer=MelStreamFramer()
            var i=0
            while(i<wire.size) {
                val end=minOf(i+113,wire.size)
                for(bytes in framer.feed(wire.copyOfRange(i,end))) {
                    val packet=VadTransport.decode(bytes)
                    assertNotNull("All replay frames must be valid VAD1",packet)
                    packet!!;packets++;packetSamples+=packet.samples.size
                    if(packet.endSession)eos++
                    accumulator.accept(packet)
                }
                i=end
            }
            assertEquals(0L,framer.discardedBytes)
        }
        assertTrue(packets>0);assertEquals(1,eos)
        assertEquals(golden.getLong("samples"),packetSamples)
        assertFalse(annotations.any { it.kind.startsWith("UNKNOWN") })
        val scores=annotations.filter { it.score!=null }
        assertEquals(expected.length(),scores.size)
        var maxError=0.0
        scores.forEachIndexed { i, actual ->
            val reference=expected.getJSONObject(i)
            assertEquals(reference.getLong("start"),actual.start)
            assertEquals(reference.getLong("end"),actual.end)
            assertEquals(reference.getInt("paddedSamples"),actual.paddedSamples)
            assertEquals(reference.getString("kind"),actual.kind)
            val error=kotlin.math.abs(reference.getDouble("score")-actual.score!!.toDouble())
            maxError=maxOf(maxError,error);assertTrue("VAD score differs",error<=1e-4)
        }
        instrument.sendStatus(0,Bundle().apply {
            putString("vad_shadow_replay","scoreCount=${scores.size};maxAbsDiff=$maxError;wallMs=${(System.nanoTime()-before)/1000000};noAudioLogged=true")
        })
    }
}
