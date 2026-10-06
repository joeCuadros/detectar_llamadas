package com.app.dectectarllamadas

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest

/** Own session/tensors only; never close the process-shared OrtEnvironment. */
internal class SileroOnnxBackend(model:ByteArray):VadBackend {
    companion object { const val MODEL_SHA256="1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3" }
    private val env=OrtEnvironment.getEnvironment()
    private val session:OrtSession
    private var state=FloatArray(256)
    private var context=FloatArray(32)
    init {
        val hash=MessageDigest.getInstance("SHA-256").digest(model).joinToString("") { "%02x".format(it.toInt() and 255) }
        require(hash==MODEL_SHA256) { "Silero model hash mismatch" }
        session=OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(1);options.setInterOpNumThreads(1)
            env.createSession(model,options)
        }
        require(session.inputNames==setOf("input","state","sr"))
        require(session.outputNames.containsAll(setOf("output","stateN")))
    }
    override fun reset() { state.fill(0f);context.fill(0f) }
    override fun score(samples:FloatArray):Float {
        require(samples.size==256 && samples.all { it.isFinite() })
        val input=FloatArray(288);context.copyInto(input);samples.copyInto(input,32)
        OnnxTensor.createTensor(env,FloatBuffer.wrap(input),longArrayOf(1,288)).use { x ->
            OnnxTensor.createTensor(env,FloatBuffer.wrap(state),longArrayOf(2,1,128)).use { s ->
                OnnxTensor.createTensor(env,LongBuffer.wrap(longArrayOf(8000)),longArrayOf()).use { rate ->
                    session.run(mapOf("input" to x,"state" to s,"sr" to rate)).use { result ->
                        val score=(result[0].value as Array<*>)[0] as FloatArray
                        @Suppress("UNCHECKED_CAST")
                        val next=result[1].value as Array<Array<FloatArray>>
                        require(score.size==1 && score[0].isFinite() && score[0] in 0f..1f)
                        require(next.size==2 && next.all { it.size==1 && it[0].size==128 })
                        next[0][0].copyInto(state,0);next[1][0].copyInto(state,128)
                        require(state.all { it.isFinite() })
                        samples.copyInto(context,0,224,256)
                        return score[0]
                    }
                }
            }
        }
    }
    override fun close()=session.close()
}
