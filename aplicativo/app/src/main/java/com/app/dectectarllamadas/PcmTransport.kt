package com.app.dectectarllamadas

/** PCM1: LE boot/session/sampleOffset/rate/length/flags followed by PCM16 mono. */
internal data class PcmChunk(val pcm: ByteArray, val newSession: Boolean, val missingSamples: Int, val framed: Boolean = true, val endSession: Boolean = false, val heartbeat: Boolean = false)
internal class PcmTransport {
    private var session: Pair<Long, Long>? = null
    private var nextSample = 0L
    private val retired = mutableSetOf<Pair<Long, Long>>()
    var lostSamples = 0L; private set
    var rejectedPackets = 0L; private set
    fun accept(data: ByteArray): PcmChunk? {
        fun reject(): PcmChunk? { rejectedPackets++; return null }
        fun u16(i: Int) = (data[i].toInt() and 255) or ((data[i+1].toInt() and 255) shl 8)
        fun u32(i: Int) = (0..3).fold(0L) { v, n -> v or ((data[i+n].toLong() and 255) shl (8*n)) }
        val framed = data.size >= 4 && data.copyOfRange(0,4).contentEquals(byteArrayOf(80,67,77,49))
        // Legacy raw PCM remains supported, but cannot carry loss/session diagnostics.
        if (!framed) {
            if (session != null || data.isEmpty() || data.size % 2 != 0) return reject()
            return PcmChunk(data, false, 0, false)
        }
        if (data.size < 24 || u16(16) != 8000 || u16(18) != data.size-24 || u16(18) > 480 || u16(18) % 2 != 0) return reject()
        val flags = u32(20)
        if (flags == 2L && u16(18) == 0) return PcmChunk(ByteArray(0), false, 0, heartbeat = true)
        if (flags == 1L && u16(18) == 0) {
            val key = u32(4) to u32(8)
            if (key != session || u32(12) < nextSample) return reject()
            val gap = u32(12) - nextSample
            lostSamples += gap
            retired.add(key)
            if (retired.size > 64) retired.remove(retired.first())
            session = null
            return PcmChunk(ByteArray(0), false, if (gap <= 8000) gap.toInt() else 0, endSession = true)
        }
        if (flags != 0L || u16(18) == 0) return reject()
        val key = u32(4) to u32(8)
        if (key in retired) return reject()
        val changed = key != session
        if (changed) {
            session?.let { retired.add(it) }
            if (retired.size > 64) retired.remove(retired.first())
            session = key
            nextSample = u32(12) // no synthetic leading silence for late join
        }
        val offset = u32(12)
        if (offset < nextSample) return reject() // duplicates/reordered old PCM must not repeat speech
        val gap = offset-nextSample
        nextSample = offset + u16(18)/2
        lostSamples += gap
        // Large outages split the recording rather than allocate unbounded filler.
        return PcmChunk(data.copyOfRange(24,data.size), changed || gap > 8000,
            if (gap <= 8000) gap.toInt() else 0)
    }
}

/** Old workers may clean up only their own generation. */
internal class ReceiverOwnership {
    private var generation = 0L
    @Synchronized fun start(): Long { generation++; return generation }
    @Synchronized fun owns(token: Long) = token == generation
    @Synchronized fun invalidate() { generation++ }
}

internal object RecordingFiles {
    fun create(directory: java.io.File): java.io.File = java.io.File.createTempFile("Llamada_", ".part", directory)
    fun publish(partial: java.io.File): java.io.File {
        require(partial.name.endsWith(".part"))
        val final = java.io.File(partial.parentFile, partial.name.removeSuffix(".part") + ".pcm")
        check(!final.exists() && partial.renameTo(final)) { "Cannot finalize recording" }
        return final
    }
}

/** Real framed recording path: never gates received call PCM on amplitude. */
internal class PcmSessionRecorder(
    private val directory: java.io.File,
    private val onPublished: (java.io.File, String) -> Unit = { _, _ -> }
) {
    private var partial: java.io.File? = null
    private var stream: java.io.BufferedOutputStream? = null
    fun accept(chunk: PcmChunk) {
        require(chunk.framed && !chunk.heartbeat && (chunk.endSession || chunk.pcm.isNotEmpty()) && chunk.pcm.size % 2 == 0)
        if (chunk.endSession) {
            if (chunk.missingSamples > 0) stream?.write(ByteArray(chunk.missingSamples * 2))
            close("call-end")
            return
        }
        if (chunk.newSession) close("session-or-large-gap")
        if (stream == null) {
            val created = RecordingFiles.create(directory)
            stream = java.io.BufferedOutputStream(java.io.FileOutputStream(created), 16384)
            partial = created
        }
        if (chunk.missingSamples > 0) stream!!.write(ByteArray(chunk.missingSamples * 2))
        stream!!.write(chunk.pcm)
    }
    fun close(reason: String) {
        val file = partial ?: return
        // Clear ownership even on failure; preserve .part for diagnosis, never delete data.
        partial = null
        val owned = stream
        stream = null
        owned!!.close()
        check(file.length() > 0 && file.length() % 2 == 0L) { "Invalid PCM partial preserved" }
        val published = RecordingFiles.publish(file)
        onPublished(published, reason)
    }
}
