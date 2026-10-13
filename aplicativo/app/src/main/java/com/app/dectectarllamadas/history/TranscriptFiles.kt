package com.app.dectectarllamadas.history

import java.io.File

/** Whisper transcript body with its metadata line removed. */
data class TranscriptContent(val incomplete: Boolean, val body: String)

/**
 * Read-only helpers over the Whisper transcript files `files/transcripts/Llamada_<boot>_<session>_<id>.txt`
 * (first line: metadata such as `incompleta=true`, then the text).
 */
object TranscriptFiles {
    private val NAME = Regex("^Llamada_(-?\\d+)_(-?\\d+)_[^.]+\\.txt$")
    private val MARKER_LINE = Regex("^\\s*\\[[^\\]]*]\\s*$")
    private val SENTENCE_END = Regex("(?<=[.!?…])\\s+")
    private const val METADATA_PREFIX = "Whisper "

    fun parseName(name: String): Pair<Long, Long>? =
        NAME.matchEntire(name)?.let { m -> m.groupValues[1].toLongOrNull()?.let { b -> m.groupValues[2].toLongOrNull()?.let { b to it } } }

    fun parseContent(text: String): TranscriptContent {
        val first = text.substringBefore('\n')
        return if (first.startsWith(METADATA_PREFIX))
            TranscriptContent(first.contains("incompleta=true"), text.substringAfter('\n', ""))
        else TranscriptContent(false, text)
    }

    /** Readable sentences, worker markers removed. The transcript does not separate speakers. */
    fun sentences(body: String): List<String> =
        body.lines().filterNot { MARKER_LINE.matches(it) }
            .flatMap { it.split(SENTENCE_END) }
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter(String::isNotEmpty)

    /** True when Whisper marked parts of the call as not understood or missing. */
    fun hasGaps(body: String): Boolean = body.lines().any { it.trim().startsWith("[Incompleta") }

    fun list(directory: File): List<TranscriptFileInfo> =
        directory.listFiles().orEmpty().filter { it.isFile && parseName(it.name) != null }.map { f ->
            TranscriptFileInfo(f.name, f.lastModified(), runCatching { f.bufferedReader().use { it.readLine().orEmpty() } }.getOrDefault(""))
        }

    /** Newest transcript file of one call session, or null. */
    fun find(directory: File, boot: Long, session: Long): File? =
        directory.listFiles().orEmpty().filter { it.isFile && parseName(it.name) == (boot to session) }
            .maxByOrNull { it.lastModified() }

    fun read(directory: File, name: String): TranscriptContent? {
        if (parseName(name) == null) return null
        val file = File(directory, name)
        return if (file.isFile) runCatching { parseContent(file.readText(Charsets.UTF_8)) }.getOrNull() else null
    }

    /** Deletes the transcript files of a call: every file of the session, plus [fileName] if given. */
    fun deleteSession(directory: File, boot: Long?, session: Long?, fileName: String?) {
        directory.listFiles().orEmpty().filter { f ->
            val key = parseName(f.name.removeSuffix(".part"))
            (boot != null && session != null && key == (boot to session)) || (fileName != null && f.name == fileName)
        }.forEach { it.delete() }
    }
}
