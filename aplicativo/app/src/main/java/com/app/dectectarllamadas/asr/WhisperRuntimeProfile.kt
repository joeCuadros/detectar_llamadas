package com.app.dectectarllamadas.asr

import java.io.File

/** Explicit bounded local CPU profile; no model replacement or decoder/context tuning. */
internal data class WhisperRuntimeProfile(val name: String, val requestedThreads: Int,
    val requireBase: Boolean, val effectiveThreads: Int = requestedThreads) {
    fun forHardware(capacity: Int): WhisperRuntimeProfile {
        require(capacity >= 1)
        return copy(effectiveThreads = minOf(requestedThreads, capacity, 8))
    }
    companion object {
        fun load(filesDir: File): WhisperRuntimeProfile {
            val file = File(filesDir, "asr-runtime.properties")
            if (!file.exists()) return WhisperRuntimeProfile("default-cpu-4", 4, false)
            require(file.isFile && file.length() in 1..512) { "Invalid ASR runtime configuration size" }
            val bytes = file.inputStream().use { input ->
                val buffer = ByteArray(513)
                var count = 0
                while (count < buffer.size) {
                    val read = input.read(buffer,count,buffer.size-count)
                    if (read < 0) break
                    if (read > 0) count += read
                }
                buffer.copyOf(count)
            }
            require(bytes.size in 1..512 && bytes.all { it.toInt() in 0..127 }) {
                "ASR runtime configuration must be bounded ASCII"
            }
            return parse(bytes.toString(Charsets.US_ASCII))
        }
        fun parse(content: String): WhisperRuntimeProfile {
            require(content.length in 1..512 && content.all { it.code in 0..127 })
            val lines = content.lineSequence().map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
            require(lines.size == 1) { "Expected one explicit ASR profile property" }
            return when (lines.single()) {
                "profile=base-cpu-4" -> WhisperRuntimeProfile("base-cpu-4", 4, true)
                "profile=base-cpu-8" -> WhisperRuntimeProfile("base-cpu-8", 8, true)
                else -> throw IllegalArgumentException("Unsupported ASR runtime property/profile")
            }
        }
    }
}
