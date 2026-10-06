package com.app.dectectarllamadas

import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

/** Local diagnostic wire recorder. Offer never performs disk I/O or waits for queue space. */
internal class MelDiagnosticWriter(
    private val directory: File,
    private val maxBytes: Long = 4L*1024*1024,
    private val maxSourceSamples: Long = 120L*8000,
    private val monotonicMs: () -> Long = { System.nanoTime()/1_000_000 },
    private val beforeWrite: () -> Unit = {},
) {
    private data class Key(val boot: Long,val session: Long)
    private data class Item(val seq: Long,val key: Key,val wire: ByteArray,val eos: Boolean)
    private class Stats(val key: Key,val firstMs: Long,val firstOffset: Long,val stem: String) {
        var lastMs = firstMs
        var offered = 0L; var accepted = 0L; var written = 0L
        var receivedFrames = 0L; var bytesWritten = 0L; var reservedBytes = 0L
        var drops = 0L; var eosDrops = 0L; var errors = 0L; var gaps = 0L
        var nextOffset: Long? = null; var lastOffset = firstOffset
        var capped = false; var eosReceived = false; var eosWritten = false
        var initialPartial = firstOffset != 0L
    }
    private val lock = Object()
    private val data = ArrayBlockingQueue<Item>(32)
    private val ends = ArrayBlockingQueue<Item>(4)
    private val sessions = linkedMapOf<Key,Stats>()
    private val retired = ArrayDeque<Key>()
    private val identity = UUID.randomUUID().toString().take(8)
    private val streams = mutableMapOf<Key,FileOutputStream>() // Disk owner only.
    private val completion = Object()
    @Volatile private var completed = false
    @Volatile var errors = 0L; private set
    private var stopping = false
    private var sequence = 0L
    init {
        require(maxBytes >= 64 && maxSourceSamples > 0)
        thread(name="MelDiagnosticDisk") { run() }
    }
    fun offer(wire: ByteArray, packet: MelPacket): Boolean {
        if (packet.heartbeat) return true
        require(wire.size in 32..952)
        synchronized(lock) {
            if (stopping) return false
            val key = Key(packet.boot,packet.session)
            if (key in retired) return false
            var stats = sessions[key]
            if (stats == null) {
                if (packet.endSession || sessions.size >= 8) return false
                val now = monotonicMs()
                stats = Stats(key,now,packet.offset,"MEL_${key.boot}_${key.session}_$identity")
                stats.initialPartial = stats.initialPartial || !packet.segmentStart
                sessions[key] = stats
            }
            stats.lastMs = monotonicMs(); stats.lastOffset = packet.offset; stats.offered++
            if (packet.endSession) {
                if (stats.eosReceived) return false
                stats.eosReceived = true
                stats.nextOffset?.let { if(packet.offset > it+80 || packet.offset < it-80) stats.gaps++ }
                val item = Item(++sequence,key,wire.copyOf(),true)
                val queued = ends.offer(item)
                if (queued) stats.accepted++ else { stats.eosDrops++; stats.drops++ }
                lock.notifyAll(); return queued
            }
            if (stats.eosReceived) return false
            stats.receivedFrames += packet.frames
            val expected = stats.nextOffset
            if (expected != null && (packet.offset != expected || packet.segmentStart)) stats.gaps++
            stats.nextOffset = packet.offset + packet.frames*80L
            if (stats.reservedBytes + wire.size + 32 > maxBytes ||
                packet.offset + packet.frames*80L - stats.firstOffset > maxSourceSamples) {
                stats.capped = true; stats.drops++; return false
            }
            val item = Item(++sequence,key,wire.copyOf(),false)
            val queued = data.offer(item)
            if (queued) { stats.accepted++; stats.reservedBytes += wire.size }
            else stats.drops++
            lock.notifyAll(); return queued
        }
    }
    /** Nonblocking: the owner drains already accepted packets and publishes incomplete sessions. */
    fun close() = synchronized(lock) { stopping = true; lock.notifyAll() }
    fun awaitClosed(timeoutMs: Long): Boolean {
        val deadline = System.nanoTime()+timeoutMs*1_000_000
        synchronized(completion) {
            while (!completed) {
                val remaining = (deadline-System.nanoTime())/1_000_000
                if (remaining <= 0) return false
                completion.wait(remaining)
            }
        }
        return true
    }
    private fun take(): Item? = synchronized(lock) {
        while (data.isEmpty() && ends.isEmpty() && !stopping) lock.wait()
        val first = data.peek(); val end = ends.peek()
        when {
            first != null && (end == null || first.seq < end.seq) -> data.poll()
            end != null -> ends.poll()
            else -> null
        }
    }
    private fun run() {
        try {
            while (true) {
                val item = take() ?: break
                val stats = synchronized(lock) { sessions[item.key] } ?: continue
                try {
                    beforeWrite()
                    val stream = streams.getOrPut(item.key) {
                        check(directory.isDirectory || directory.mkdirs()) { "Diagnostic directory unavailable" }
                        FileOutputStream(File(directory,"${stats.stem}.mel1.part"))
                    }
                    stream.write(item.wire)
                    synchronized(lock) {
                        stats.written++; stats.bytesWritten += item.wire.size
                        if(item.eos) stats.eosWritten = true
                    }
                } catch (_: Exception) { synchronized(lock) { stats.errors++; errors++ } }
                if (item.eos) publish(stats)
            }
        } finally {
            val remaining = synchronized(lock) { sessions.values.toList() }
            for (stats in remaining) publish(stats)
            synchronized(completion) { completed = true; completion.notifyAll() }
        }
    }
    private fun publish(stats: Stats) {
        try { streams.remove(stats.key)?.close() } catch (_: Exception) { synchronized(lock) { stats.errors++; errors++ } }
        val part = File(directory,"${stats.stem}.mel1.part")
        val target = File(directory,"${stats.stem}.mel1")
        if (part.isFile && !part.renameTo(target)) synchronized(lock) { stats.errors++; errors++ }
        val json = synchronized(lock) {
            val incomplete = stats.initialPartial || stats.gaps > 0 || stats.drops > 0 || stats.errors > 0 || stats.capped || !stats.eosWritten
            """{"format":"MEL1","boot":${stats.key.boot},"session":${stats.key.session},"first_monotonic_ms":${stats.firstMs},"last_monotonic_ms":${stats.lastMs},"first_source_offset":${stats.firstOffset},"last_source_offset":${stats.lastOffset},"received_packets":${stats.offered},"received_frames":${stats.receivedFrames},"accepted_packets":${stats.accepted},"written_packets":${stats.written},"written_bytes":${stats.bytesWritten},"writer_drops":${stats.drops},"eos_drops":${stats.eosDrops},"errors":${stats.errors},"source_gaps":${stats.gaps},"cap_reached":${stats.capped},"max_bytes":$maxBytes,"max_source_samples":$maxSourceSamples,"eos_received":${stats.eosReceived},"eos_written":${stats.eosWritten},"initial_partial":${stats.initialPartial},"incomplete":$incomplete,"final":${stats.eosWritten}}"""
        }
        try {
            check(directory.isDirectory || directory.mkdirs())
            val metadata = File(directory,"${stats.stem}.json.part")
            metadata.writeText(json,Charsets.UTF_8)
            check(metadata.renameTo(File(directory,"${stats.stem}.json")))
        } catch (_: Exception) { synchronized(lock) { errors++ } /* Retain raw files; never stop SPP/ASR. */ }
        synchronized(lock) {
            sessions.remove(stats.key); retired.addLast(stats.key)
            if (retired.size > 16) retired.removeFirst()
        }
    }
}
