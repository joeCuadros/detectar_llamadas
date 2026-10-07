package com.app.dectectarllamadas.ui.screen.account

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.app.dectectarllamadas.AppContainer
import com.app.dectectarllamadas.account.AccountResult
import com.app.dectectarllamadas.account.CaregiverProfile
import com.app.dectectarllamadas.account.Registration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountUiState(
    val loaded: Boolean = false,
    val hasAccount: Boolean = false,
    val profile: CaregiverProfile? = null,
    val onboardingPending: Boolean = false,
    val callPermissionAsked: Boolean = false,
    val unlocked: Boolean = false,
    val busy: Boolean = false,
    val registrationError: String? = null,
    val unlockError: String? = null,
    val passwordMessage: String? = null,
    val passwordChanged: Boolean = false,
)

/** Local caregiver account: registration, unlock gate for Familia/Ajustes, password change. */
class AccountViewModel(application: Application) : AndroidViewModel(application) {
    private val container = AppContainer.get(application)
    private val flags = application.getSharedPreferences(FLAGS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(AccountUiState())
    val state: StateFlow<AccountUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val (has, profile) = withContext(Dispatchers.IO) { container.account.hasAccount() to container.account.profile() }
            _state.update {
                it.copy(loaded = true, hasAccount = has, profile = profile,
                    onboardingPending = flags.getBoolean(ONBOARDING_PENDING, false),
                    callPermissionAsked = flags.getBoolean(CALL_PERMISSION_ASKED, false),
                    unlocked = container.caregiverLock.isUnlocked())
            }
        }
        // The unlock expires after 5 minutes even while a caregiver screen stays open.
        viewModelScope.launch {
            while (isActive) {
                delay(10_000)
                refreshLock()
            }
        }
    }

    fun register(name: String, phone: String, protectedName: String, password: String, confirmation: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, registrationError = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                container.account.register(Registration(name, phone, protectedName, password.toCharArray(), confirmation.toCharArray()))
            }
            if (result is AccountResult.Success) {
                flags.edit().putBoolean(ONBOARDING_PENDING, true).apply()
                container.caregiverLock.unlock()
                _state.update {
                    it.copy(busy = false, hasAccount = true, profile = container.account.profile(),
                        onboardingPending = true, unlocked = true)
                }
            } else {
                _state.update { it.copy(busy = false, registrationError = (result as AccountResult.Invalid).message) }
            }
        }
    }

    fun finishOnboarding() {
        flags.edit().putBoolean(ONBOARDING_PENDING, false).apply()
        _state.update { it.copy(onboardingPending = false) }
    }

    fun markCallPermissionAsked() {
        flags.edit().putBoolean(CALL_PERMISSION_ASKED, true).apply()
        _state.update { it.copy(callPermissionAsked = true) }
    }

    fun unlock(password: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, unlockError = null) }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.Default) { container.account.verify(password.toCharArray()) }
            if (ok) container.caregiverLock.unlock()
            else delay(WRONG_PASSWORD_DELAY_MS) // slows down guessing on a shared phone
            _state.update {
                it.copy(busy = false, unlocked = ok,
                    unlockError = if (ok) null else "La contraseña no es correcta. Inténtalo de nuevo.")
            }
        }
    }

    fun lock() {
        container.caregiverLock.lock()
        _state.update { it.copy(unlocked = false, passwordMessage = null) }
    }

    fun refreshLock() {
        val unlocked = container.caregiverLock.isUnlocked()
        if (unlocked != _state.value.unlocked) _state.update { it.copy(unlocked = unlocked) }
    }

    fun changePassword(current: String, next: String, confirmation: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, passwordMessage = null, passwordChanged = false) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                container.account.changePassword(current.toCharArray(), next.toCharArray(), confirmation.toCharArray())
            }
            _state.update {
                when (result) {
                    AccountResult.Success -> it.copy(busy = false, passwordChanged = true,
                        passwordMessage = "Listo. La contraseña se cambió.")
                    is AccountResult.Invalid -> it.copy(busy = false, passwordMessage = result.message)
                }
            }
        }
    }

    companion object {
        private const val FLAGS = "app_flow"
        private const val ONBOARDING_PENDING = "onboarding_pending"
        private const val CALL_PERMISSION_ASKED = "call_permission_asked"
        private const val WRONG_PASSWORD_DELAY_MS = 1_500L
    }
}
