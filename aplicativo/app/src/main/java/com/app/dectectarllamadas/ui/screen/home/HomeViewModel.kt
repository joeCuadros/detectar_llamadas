package com.app.dectectarllamadas.ui.screen.home

import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import com.app.dectectarllamadas.BluetoothAccess
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.app.dectectarllamadas.AudioForegroundService
import com.app.dectectarllamadas.asr.WhisperAsrWorker
import com.app.dectectarllamadas.context.fraud.FraudPublishedState
import com.app.dectectarllamadas.BuildConfig
import com.app.dectectarllamadas.alert.AlertDispatcher
import com.app.dectectarllamadas.alert.AlertLevel
import com.app.dectectarllamadas.alert.AlertPublishedState
import com.app.dectectarllamadas.alert.AlertStatus
import com.app.dectectarllamadas.call.CallDirection
import com.app.dectectarllamadas.call.CallOrigin
import com.app.dectectarllamadas.call.CallOriginTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    /** DEBUG-only preview overrides (see MainActivity `debug_light`); never set in release builds. */
    @Volatile private var debugLight: HomeFraudLight? = null
    @Volatile private var debugAlert: AlertStatus? = null
    @Volatile private var debugOrigin: CallOrigin? = null

    init {
        // Main, not Main.immediate: UI updates never run inline underneath
        // worker/receiver locks. Latest snapshots survive late subscriptions;
        // viewModelScope cancellation unsubscribes without publisher listeners.
        viewModelScope.launch(Dispatchers.Main) {
            WhisperAsrWorker.statusUpdates.collect { asr ->
                _state.update { it.copy(asrStatus=asr.message,transcript=if (debugLight != null) it.transcript else asr.text,
                    transcriptIncomplete=asr.incomplete) }
            }
        }
        viewModelScope.launch(Dispatchers.Main) {
            FraudPublishedState.updates.collect { publication ->
                val warnings=publication.evaluation.behaviorWarnings.map {
                    HomeBehaviorWarning(it.heading,it.detail,it.revisable)
                }
                _state.update { it.withFraudObservations(warnings,
                    debugLight ?: HomeFraudLight.from(publication.trafficLight)) }
            }
        }
        viewModelScope.launch(Dispatchers.Main) {
            CallOriginTracker.origin.collect { origin ->
                _state.update { it.copy(callOrigin = debugOrigin ?: origin) }
            }
        }
        viewModelScope.launch(Dispatchers.Main) {
            AlertPublishedState.status.collect { status ->
                _state.update { it.copy(alertStatus = debugAlert ?: status) }
            }
        }
        viewModelScope.launch {
            while (isActive) {
                refreshState()
                delay(1500)
            }
        }
    }

    fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.ToggleRecording -> toggleRecording()
            is HomeEvent.SelectDevice -> startCapture(event.address)
            is HomeEvent.CancelDevice -> _state.update { it.copy(devices = emptyList()) }
            is HomeEvent.PermissionDenied -> _state.update { it.copy(errorMessage = "Se requiere permiso de dispositivos cercanos") }
            is HomeEvent.PickDevice -> pickDevice()
            is HomeEvent.SaveDevice -> saveDevice(event.address)
        }
    }

    /**
     * DEBUG builds only: force the traffic light, alert line and caller so every state can be
     * previewed without a real call. No message is ever sent.
     */
    fun applyDebugPreview(light: HomeFraudLight?, alert: String?, caller: String?) {
        if (!BuildConfig.DEBUG) return
        val now = System.currentTimeMillis()
        debugLight = light
        debugOrigin = caller?.let { CallOrigin(it.ifBlank { null }, now - 95_000, CallDirection.INCOMING, active = true) }
        val level = if (light == HomeFraudLight.YELLOW) AlertLevel.YELLOW else AlertLevel.RED
        debugAlert = when (alert) {
            "SENT" -> AlertStatus.Sent(level, now, 1, 1)
            "FAILED" -> AlertStatus.Failed(level, now, AlertDispatcher.NO_TOKEN_MESSAGE)
            else -> null
        }
        val sample = when (light) {
            HomeFraudLight.GREEN -> "Hola, ¿cómo estás?\nBien, aquí tranquila en casa.\nTe llamaba para saber si vienes el domingo."
            HomeFraudLight.YELLOW -> "Buenas tardes, le hablamos del área de seguridad de su banco.\nDetectamos un movimiento extraño en su cuenta.\nNecesitamos confirmar algunos datos con usted."
            HomeFraudLight.RED -> "Le hablamos del área de seguridad de su banco.\nSu cuenta será bloqueada hoy mismo.\nPara evitarlo, dígame el código que le llegó por mensaje.\nNo cuelgue y no le cuente a nadie."
            null -> null
        }
        _state.update { current ->
            current.copy(
                fraudLight = light ?: current.fraudLight,
                transcript = sample ?: current.transcript,
                callOrigin = debugOrigin ?: current.callOrigin,
                alertStatus = debugAlert ?: current.alertStatus,
            )
        }
    }

    private fun pairedEsp32(): List<DeviceChoice> {
        val ctx = getApplication<Application>()
        check(ContextCompat.checkSelfPermission(ctx, BluetoothAccess.requiredPermission(Build.VERSION.SDK_INT)) == PackageManager.PERMISSION_GRANTED) { "Concede permiso de dispositivos cercanos" }
        val adapter = ctx.getSystemService(BluetoothManager::class.java).adapter
        check(adapter != null && adapter.isEnabled) { "Activa Bluetooth" }
        val devices = adapter.bondedDevices.filter { it.name == "ESP32" }
            .map { DeviceChoice(it.address, "ESP32 (${it.address.takeLast(5)})") }
        check(devices.isNotEmpty()) { "Empareja ESP32 en los ajustes Bluetooth" }
        return devices
    }

    private fun pickDevice() {
        try {
            val devices = pairedEsp32()
            _state.update { it.copy(devices = devices, devicePickPurpose = DevicePickPurpose.SAVE, errorMessage = null) }
        } catch (e: Exception) { _state.update { it.copy(errorMessage = e.message) } }
    }

    private fun saveDevice(address: String) {
        val ctx = getApplication<Application>()
        ctx.getSharedPreferences(AudioForegroundService.PREFS, 0).edit().putString(AudioForegroundService.SELECTED, address).apply()
        _state.update { it.copy(devices = emptyList(), selectedDeviceAddress = address, errorMessage = null) }
    }

    private fun toggleRecording() {
        val ctx = getApplication<Application>()
        if (AudioForegroundService.isServiceRunning) {
            ctx.startService(Intent(ctx, AudioForegroundService::class.java).setAction(AudioForegroundService.ACTION_STOP))
            return
        }
        try {
            val devices = pairedEsp32()
            val selected = ctx.getSharedPreferences(AudioForegroundService.PREFS, 0).getString(AudioForegroundService.SELECTED, null)
            val address = BluetoothAccess.selectAddress(devices.map { it.address }, selected)
            if (address == null) _state.update { it.copy(devices = devices, devicePickPurpose = DevicePickPurpose.CAPTURE, errorMessage = null) }
            else startCapture(address)
        } catch (e: Exception) { _state.update { it.copy(errorMessage = e.message) } }
    }

    private fun startCapture(address: String) {
        val ctx = getApplication<Application>()
        ctx.getSharedPreferences(AudioForegroundService.PREFS, 0).edit().putString(AudioForegroundService.SELECTED, address).apply()
        val intent = Intent(ctx, AudioForegroundService::class.java)
            .setAction(AudioForegroundService.ACTION_START).putExtra(AudioForegroundService.EXTRA_DEVICE, address)
        try {
            ContextCompat.startForegroundService(ctx, intent)
            _state.update { it.copy(devices = emptyList(), selectedDeviceAddress = address, errorMessage = null) }
        } catch (e: Exception) { _state.update { it.copy(errorMessage = e.message) } }
    }

    private fun refreshState() {
        _state.update {
            // Service polling remains slow and independent of ASR/context.
            it.copy(isRecording = AudioForegroundService.isServiceRunning,
                captureStatus = AudioForegroundService.statusMessage,
                selectedDeviceAddress = getApplication<Application>()
                    .getSharedPreferences(AudioForegroundService.PREFS, 0).getString(AudioForegroundService.SELECTED, null))
        }
    }
}
