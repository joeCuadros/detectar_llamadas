package com.app.dectectarllamadas.ui.screen.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.app.dectectarllamadas.AppContainer
import com.app.dectectarllamadas.history.CallRecord
import com.app.dectectarllamadas.history.TranscriptFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the detail page shows for one call. */
data class HistoryDetail(
    val entry: HistoryEntry,
    val summary: String,
    val timeline: List<String>,
    val alertLines: List<String>,
    val sentences: List<String>,
    val transcriptFound: Boolean,
    val partialAudio: Boolean,
    val inProgress: Boolean,
)

data class HistoryUiState(
    val loaded: Boolean = false,
    val entries: List<HistoryEntry> = emptyList(),
    val detail: HistoryDetail? = null,
    val pendingDelete: HistoryEntry? = null,
)

/** Historial: the call directory and the detail of one call. Caregiver-only. */
class HistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val container = AppContainer.get(application)
    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()
    private var selectedId: String? = null

    init {
        viewModelScope.launch {
            val repository = withContext(Dispatchers.IO) {
                container.history.also { repo ->
                    runCatching { repo.importTranscripts(TranscriptFiles.list(container.transcriptsDir)) }
                    // With capture stopped, any open record was cut short by a process kill or update.
                    if (!com.app.dectectarllamadas.AudioForegroundService.isServiceRunning) runCatching { repo.closeInterrupted() }
                }
            }
            repository.records.collect { records ->
                _state.update { it.copy(loaded = true, entries = records.map { r -> HistoryPresentation.entry(r) }) }
                selectedId?.let { id -> refreshDetail(records.firstOrNull { it.id == id }) }
            }
        }
    }

    fun open(id: String) {
        selectedId = id
        viewModelScope.launch { refreshDetail(container.history.get(id)) }
    }

    fun close() {
        selectedId = null
        _state.update { it.copy(detail = null) }
    }

    fun askDelete(entry: HistoryEntry) = _state.update { it.copy(pendingDelete = entry) }
    fun cancelDelete() = _state.update { it.copy(pendingDelete = null) }

    fun confirmDelete() {
        val target = _state.value.pendingDelete ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val record = container.history.get(target.id)
                container.history.delete(target.id)
                if (record != null) runCatching {
                    TranscriptFiles.deleteSession(container.transcriptsDir, record.boot, record.session, record.transcriptFile)
                }
            }
            if (selectedId == target.id) selectedId = null
            _state.update { s -> s.copy(pendingDelete = null, detail = s.detail?.takeIf { it.entry.id != target.id }) }
        }
    }

    private suspend fun refreshDetail(record: CallRecord?) {
        if (record == null) { _state.update { it.copy(detail = null) }; return }
        val detail = withContext(Dispatchers.IO) {
            val dir = container.transcriptsDir
            val name = record.transcriptFile
                ?: if (record.boot != null && record.session != null) TranscriptFiles.find(dir, record.boot, record.session)?.name else null
            val content = name?.let { TranscriptFiles.read(dir, it) }
            HistoryDetail(
                entry = HistoryPresentation.entry(record),
                summary = HistoryPresentation.summary(record),
                timeline = HistoryPresentation.timeline(record),
                alertLines = HistoryPresentation.alertLines(record),
                sentences = content?.let { TranscriptFiles.sentences(it.body) }.orEmpty(),
                transcriptFound = content != null,
                partialAudio = record.coverageIncomplete || content?.incomplete == true ||
                    content?.let { TranscriptFiles.hasGaps(it.body) } == true,
                // An open record only counts as live while capture is running; otherwise it was cut short.
                inProgress = !record.finalized && com.app.dectectarllamadas.AudioForegroundService.isServiceRunning,
            )
        }
        if (selectedId == record.id) _state.update { it.copy(detail = detail) }
    }
}
