package com.app.dectectarllamadas.history

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the whole history document lives. Production encrypts it; tests keep it in memory. */
interface HistoryStorage {
    fun read(): String?
    fun write(text: String)
}

/** A Whisper transcript file seen on disk, for the best-effort import of older calls. */
data class TranscriptFileInfo(val name: String, val lastModified: Long, val firstLine: String)

/**
 * Bounded call directory (newest [maxRecords] calls, newest first), persisted as one JSON document
 * after every change. Shared by the foreground service (writer) and the Historial screen.
 */
class CallHistoryRepository(
    private val storage: HistoryStorage,
    private val maxRecords: Int = DEFAULT_MAX_RECORDS,
) {
    init { require(maxRecords > 0) }

    private val mutable = MutableStateFlow(load())
    val records: StateFlow<List<CallRecord>> = mutable.asStateFlow()

    fun get(id: String): CallRecord? = mutable.value.firstOrNull { it.id == id }

    /** Adds a call; an existing record with the same id is kept as is. */
    @Synchronized fun begin(record: CallRecord) {
        if (mutable.value.any { it.id == record.id }) return
        persist(mutable.value + record)
    }

    /** Applies [transform] to one record. Returns false when the id is unknown. */
    @Synchronized fun update(id: String, transform: (CallRecord) -> CallRecord): Boolean {
        val current = mutable.value
        val old = current.firstOrNull { it.id == id } ?: return false
        val next = transform(old)
        if (next != old) persist(current.map { if (it.id == id) next else it })
        return true
    }

    /**
     * Closes records left open because the process died mid-call (app update, system kill). The end
     * time is the last moment we know about. Returns how many records were closed.
     */
    @Synchronized fun closeInterrupted(exceptId: String? = null): Int {
        val current = mutable.value
        var closed = 0
        val next = current.map { r ->
            if (r.finalized || r.id == exceptId) r else {
                closed++
                r.copy(finalized = true, endedAt = r.endedAt ?: (r.lightChanges.maxOfOrNull { it.atMillis } ?: r.startedAt))
            }
        }
        if (closed > 0) persist(next)
        return closed
    }

    @Synchronized fun delete(id: String) {
        if (mutable.value.any { it.id == id }) persist(mutable.value.filterNot { it.id == id })
    }

    /**
     * Adds a record (light unknown) for every transcript file whose call is not in the history yet.
     * Only the newest files that fit the bound are considered. Returns how many were added.
     */
    @Synchronized fun importTranscripts(files: List<TranscriptFileInfo>): Int {
        val current = mutable.value
        val known = current.mapNotNull { r -> if (r.boot != null && r.session != null) r.boot to r.session else null }.toHashSet()
        val knownFiles = current.mapNotNullTo(HashSet()) { it.transcriptFile }
        val added = files.asSequence()
            .mapNotNull { f -> TranscriptFiles.parseName(f.name)?.let { f to it } }
            .filter { (f, key) -> key !in known && f.name !in knownFiles }
            .sortedByDescending { (f, _) -> f.lastModified }
            .distinctBy { (_, key) -> key }
            .take(maxRecords)
            .map { (f, key) ->
                CallRecord(
                    id = "file-${f.name}", boot = key.first, session = key.second,
                    startedAt = f.lastModified, endedAt = null, callerNumber = null, direction = null,
                    transcriptFile = f.name,
                    coverageIncomplete = TranscriptFiles.parseContent(f.firstLine).incomplete,
                    finalized = true, imported = true)
            }.toList()
        if (added.isNotEmpty()) persist(current + added)
        return added.size
    }

    private fun persist(list: List<CallRecord>) {
        val bounded = list.sortedByDescending { it.startedAt }.take(maxRecords)
        mutable.value = bounded
        storage.write(CallRecordCodec.encode(bounded))
    }

    private fun load(): List<CallRecord> = try {
        storage.read()?.let(CallRecordCodec::decode)?.sortedByDescending { it.startedAt }?.take(maxRecords).orEmpty()
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        const val DEFAULT_MAX_RECORDS = 200
    }
}
