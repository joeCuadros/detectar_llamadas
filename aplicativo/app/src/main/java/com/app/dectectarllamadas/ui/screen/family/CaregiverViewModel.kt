package com.app.dectectarllamadas.ui.screen.family

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.app.dectectarllamadas.AppContainer
import com.app.dectectarllamadas.alert.AlertMessageFormatter
import com.app.dectectarllamadas.alert.AlertSettingsRepository
import com.app.dectectarllamadas.alert.AlertThreshold
import com.app.dectectarllamadas.alert.SendResult
import com.app.dectectarllamadas.family.ContactDraft
import com.app.dectectarllamadas.family.ContactValidation
import com.app.dectectarllamadas.family.FamilyContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Contact being added (id == null) or edited. */
data class ContactEditor(val id: String?, val draft: ContactDraft, val validation: ContactValidation? = null)

data class CaregiverUiState(
    val contacts: List<FamilyContact> = emptyList(),
    val editor: ContactEditor? = null,
    val pendingDelete: FamilyContact? = null,
    val tokenMask: String = "",
    val hasToken: Boolean = false,
    val threshold: AlertThreshold = AlertThreshold.RED_ONLY,
    val testSending: Boolean = false,
    val testResult: String? = null,
)

/** Caregiver data: family registry and WhatsApp alert settings. */
class CaregiverViewModel(application: Application) : AndroidViewModel(application) {
    private val container = AppContainer.get(application)
    private val _state = MutableStateFlow(CaregiverUiState())
    val state: StateFlow<CaregiverUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { container.family.contacts.collect { list -> _state.update { it.copy(contacts = list) } } }
        viewModelScope.launch {
            val token = withContext(Dispatchers.IO) { container.alertSettings.token() }
            val threshold = withContext(Dispatchers.IO) { container.alertSettings.threshold() }
            _state.update { it.copy(tokenMask = AlertSettingsRepository.mask(token), hasToken = token != null, threshold = threshold) }
        }
    }

    fun startAdd() = _state.update { it.copy(editor = ContactEditor(null, ContactDraft("", "", "", true))) }

    fun startEdit(contact: FamilyContact) =
        _state.update { it.copy(editor = ContactEditor(contact.id, ContactDraft.from(contact))) }

    fun updateDraft(draft: ContactDraft) = _state.update { s ->
        s.copy(editor = s.editor?.copy(draft = draft, validation = s.editor.validation?.let { draft.validate() }))
    }

    fun cancelEdit() = _state.update { it.copy(editor = null) }

    fun saveEditor() {
        val editor = _state.value.editor ?: return
        val validation = editor.draft.validate()
        if (!validation.isValid) {
            _state.update { it.copy(editor = editor.copy(validation = validation)) }
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.family.save(editor.id, editor.draft) }
            _state.update { it.copy(editor = null) }
        }
    }

    fun askDelete(contact: FamilyContact) = _state.update { it.copy(pendingDelete = contact) }
    fun cancelDelete() = _state.update { it.copy(pendingDelete = null) }
    fun confirmDelete() {
        val target = _state.value.pendingDelete ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.family.delete(target.id) }
            _state.update { it.copy(pendingDelete = null) }
        }
    }

    fun saveToken(token: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.alertSettings.setToken(token) }
            val saved = withContext(Dispatchers.IO) { container.alertSettings.token() }
            _state.update { it.copy(tokenMask = AlertSettingsRepository.mask(saved), hasToken = saved != null, testResult = null) }
        }
    }

    fun setThreshold(threshold: AlertThreshold) {
        _state.update { it.copy(threshold = threshold) }
        viewModelScope.launch(Dispatchers.IO) { container.alertSettings.setThreshold(threshold) }
    }

    /** Sends a clearly marked test message to every contact that receives alerts. */
    fun sendTest() {
        if (_state.value.testSending) return
        _state.update { it.copy(testSending = true, testResult = null) }
        viewModelScope.launch {
            val message = withContext(Dispatchers.IO) {
                val config = container.alertConfig()
                when {
                    config.token.isBlank() -> "Primero guarda la API key de la sesión de wapi."
                    config.recipients.isEmpty() -> "Ningún familiar recibe alertas. Márcalo en Familia."
                    else -> {
                        val now = System.currentTimeMillis()
                        val results = config.recipients.map { to ->
                            // The test is a single message: no transcript follow-ups.
                            val body = AlertMessageFormatter.testMessages(to, config.protectedName, now).single()
                            container.whatsapp.sendText(config.token, to.phoneDigits, body)
                        }
                        val sent = results.count { it == SendResult.Sent }
                        val failure = results.filterIsInstance<SendResult.Failed>().firstOrNull()
                        when {
                            failure == null -> "Mensaje de prueba enviado a ${plural(sent)}."
                            sent == 0 -> "No se envió. ${failure.message}"
                            else -> "Enviado a $sent de ${results.size}. ${failure.message}"
                        }
                    }
                }
            }
            _state.update { it.copy(testSending = false, testResult = message) }
        }
    }

    private fun plural(n: Int) = if (n == 1) "1 familiar" else "$n familiares"
}
