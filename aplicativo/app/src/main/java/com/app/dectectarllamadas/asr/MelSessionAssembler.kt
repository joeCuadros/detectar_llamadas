package com.app.dectectarllamadas.asr

import com.app.dectectarllamadas.MelPacket

internal data class MelSession(val boot: Long, val session: Long)
internal sealed class MelEvent {
    data class Started(val session: MelSession) : MelEvent()
    data class Discontinuity(val session: MelSession, val reason: String) : MelEvent()
    data class Incomplete(val session: MelSession, val reason: String,
        val offset: Long? = null, val endOffset: Long? = null) : MelEvent()
    data class Window(val session: MelSession, val offset: Long, val realFrames: Int,
        val mel: FloatArray, val quiet: Boolean, val provisional: Boolean = false,
        val sourceEnd: Long = offset + realFrames*80L) : MelEvent() {
        // Source samples at 8 kHz; revisions share offset, never append overlapping text.
        // A window bridging a feature gap ends at its real last frame, so the span
        // may exceed realFrames*80; it never contains synthetic frames.
        val endOffset: Long get() = sourceEnd
    }
    data class Ended(val session: MelSession, val incomplete: Boolean) : MelEvent()
}

/** Same-session gaps/segment restarts are marked [MelEvent.Incomplete] but bridged inside the
 * current 30 s window: real frames keep accumulating and are never padded, interpolated or
 * replaced by synthetic missing frames. Each buffered frame keeps its true source offset, so
 * windows report the real span. Only pause, EOS/close and a new session flush the buffer. */
internal class MelSessionAssembler(private val emit: (MelEvent) -> Unit) {
    private var session: MelSession? = null
    private val retired = ArrayDeque<MelSession>()
    private val retiredBoots = ArrayDeque<Long>()
    private var closed = false
    private var paused = false
    private var expected: Long? = null
    private var incomplete = false
    private val logs = FloatArray(WINDOW_FRAMES*80)
    private val frameOffsets = LongArray(WINDOW_FRAMES) // source offset of each buffered frame
    private var frames = 0
    var rejected = 0L; private set
    var receivedFrames = 0L; private set
    fun accept(packet: MelPacket): Boolean {
        if (packet.heartbeat) return true // Liveness only: does not activate/reset a call.
        val key = MelSession(packet.boot,packet.session)
        val old = session
        if (key != old) {
            if (packet.endSession || key in retired || key.boot in retiredBoots ||
                (old != null && old.boot == key.boot && !newer(key.session,old.session))) {
                rejected++; return false
            }
            if (old != null) {
                if (!closed) close(true)
                retired.addLast(old); if (retired.size > 16) retired.removeFirst()
                if (old.boot != key.boot) { retiredBoots.addLast(old.boot); if (retiredBoots.size > 8) retiredBoots.removeFirst() }
            }
            session = key; closed = false; paused = false; frames = 0; expected = null
            incomplete = packet.offset != 0L || !packet.segmentStart
            emit(MelEvent.Started(key))
            if (incomplete) emit(MelEvent.Discontinuity(key,"inicio parcial"))
        }
        if (closed) { rejected++; return false }
        if (packet.endSession) {
            if (expected != null && packet.offset < expected!! - 80) { rejected++; return false }
            // EOS is source duration, so the last centered frame may end before/after it by <=80.
            if (expected != null && packet.offset > expected!! + 80) {
                flush();incomplete=true
                emit(MelEvent.Incomplete(key,"hueco antes de EOS",expected,packet.offset))
            }
            close(incomplete); return true
        }
        if (packet.frames == 0 || packet.quantized.size != packet.frames*80) { rejected++; return false }
        val next = expected
        if (next != null && packet.offset < next) { rejected++; return false }
        if (next != null && (packet.offset != next || packet.segmentStart)) {
            // Bridge a same-source gap: no forced final, so SPP stall bursts do not
            // flood the ASR final queue. Incomplete does not invalidate queued jobs.
            incomplete = true
            emit(MelEvent.Incomplete(key,"hueco/reinicio de características",next,packet.offset))
        }
        paused = false
        for (f in 0 until packet.frames) {
            if (frames == WINDOW_FRAMES) {
                // Do not append overlapping recognition. Finalize a disjoint prefix
                // and retain real, uncommitted context for even a one-frame EOS tail.
                emitWindow(false, COMMIT_FRAMES)
                logs.copyInto(logs,0,COMMIT_FRAMES*80,WINDOW_FRAMES*80)
                frameOffsets.copyInto(frameOffsets,0,COMMIT_FRAMES,WINDOW_FRAMES)
                frames = WINDOW_FRAMES-COMMIT_FRAMES
            }
            frameOffsets[frames] = packet.offset + f*80L
            for (b in 0 until 80) logs[frames*80+b] = (packet.quantized[f*80+b].toInt() and 255)/16f-10f
            frames++; receivedFrames++
            // A 3000-frame snapshot would be superseded at EOS/overflow,
            // spending native time ahead of the actual final. Retain it only.
            // The 5 s snapshot gives the first text early in the call.
            if (frames == 500 || frames == 1000 || frames == 2000) emitWindow(true)
        }
        expected = packet.offset + packet.frames*80L
        return true
    }
    private fun newer(a: Long,b: Long): Boolean = ((a-b) and 0xffffffffL) in 1..0x7fffffffL
    private fun discontinuity(reason: String) {
        frames = 0; incomplete = true
        session?.let { emit(MelEvent.Discontinuity(it,reason)) }
    }
    private fun flush() {
        if (frames > 0) emitWindow(false)
        frames = 0
    }
    /** A receiver timeout/socket pause is NOT source EOS. Finalize only the real
     * buffered prefix once, retain identity/offset guards, and permit resumption.
     * A zero-length boundary marks uncertain continuity without inventing samples.
     */
    fun pause(reason: String) {
        val key=session ?: return
        if(closed || paused) return
        incomplete=true
        flush();paused=true
        emit(MelEvent.Incomplete(key,reason,expected,expected))
    }
    private fun emitWindow(provisional: Boolean, count: Int = frames) {
        val key = session ?: return
        var max = -10f
        for (i in 0 until count*80) max = maxOf(max,logs[i])
        val mel = normalize(logs,count)
        emit(MelEvent.Window(key,frameOffsets[0],count,mel,max <= -9.9f,provisional,frameOffsets[count-1]+80L))
    }
    fun close(forceIncomplete: Boolean) {
        val key = session ?: return
        if (closed) return
        if (forceIncomplete) incomplete = true
        flush(); closed = true
        emit(MelEvent.Ended(key,incomplete))
    }
    companion object {
        // Native context remains bounded at 30s. A 20s prefix is committed only
        // on overflow, leaving 10s real context for the eventual EOS tail.
        // This is a coverage contract, not a claim about ASR word accuracy.
        internal const val WINDOW_FRAMES = 3000
        internal const val COMMIT_FRAMES = 2000
        /** frame-major input → mel-major [80][3000], with raw log=-10 padding. */
        fun normalize(frameMajor: FloatArray, count: Int): FloatArray {
            require(count in 1..3000 && frameMajor.size >= count*80)
            var max = -10f
            for (i in 0 until count*80) { require(frameMajor[i].isFinite()); max = maxOf(max,frameMajor[i]) }
            val floor = max-8f
            val result = FloatArray(80*3000) { (maxOf(-10f,floor)+4f)/4f }
            for (f in 0 until count) for (b in 0 until 80)
                result[b*3000+f] = (maxOf(frameMajor[f*80+b],floor)+4f)/4f
            return result
        }
    }
}
