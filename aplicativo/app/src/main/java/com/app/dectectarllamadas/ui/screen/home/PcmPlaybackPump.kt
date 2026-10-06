package com.app.dectectarllamadas.ui.screen.home

/** Play before feeding: a paused finite AudioTrack must never receive a blocking prefill. */
internal class PcmPlaybackPump(
    private val play: () -> Unit,
    private val writeNonBlocking: (ByteArray, Int, Int) -> Int,
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private var started = false
    private var lastProgressAt = 0L
    var submittedBytes = 0L; private set
    fun write(data: ByteArray, offset: Int, count: Int): Int {
        require(offset >= 0 && count > 0 && offset + count <= data.size && count % 2 == 0)
        if (!started) { play(); started = true; lastProgressAt = clockMillis() }
        val n = writeNonBlocking(data, offset, count)
        check(n >= 0 && n <= count && n % 2 == 0) { "AudioTrack write failed: $n" }
        if (n > 0) lastProgressAt = clockMillis()
        else check(clockMillis() - lastProgressAt < 2000) { "AudioTrack stalled for 2 seconds" }
        submittedBytes += n
        return n // zero means backpressure, never advance the input cursor
    }
}
