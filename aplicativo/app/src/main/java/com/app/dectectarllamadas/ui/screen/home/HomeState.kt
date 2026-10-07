package com.app.dectectarllamadas.ui.screen.home

import java.io.File

data class DeviceChoice(val address: String, val label: String)

/** Why the ESP32 picker is open: to start capture now, or only to remember the device (Ajustes). */
enum class DevicePickPurpose { CAPTURE, SAVE }

/** Typed, revisable observations. Never a fraud probability or a sticky alert. */
data class HomeBehaviorWarning(val heading: String, val detail: String, val revisable: Boolean)

/** Call traffic light: no indicators, resembles fraud, complete fraud pattern (never a verified verdict). */
enum class HomeFraudLight {
    GREEN, YELLOW, RED;
    internal companion object {
        fun from(light: com.app.dectectarllamadas.context.fraud.FraudTrafficLight) = when (light) {
            com.app.dectectarllamadas.context.fraud.FraudTrafficLight.GREEN -> GREEN
            com.app.dectectarllamadas.context.fraud.FraudTrafficLight.YELLOW -> YELLOW
            com.app.dectectarllamadas.context.fraud.FraudTrafficLight.RED -> RED
        }
    }
}

data class HomeState(
    val isRecording: Boolean = false,
    val isPlaying: Boolean = false,
    val currentPlayingFile: File? = null,
    val savedAudios: List<File> = emptyList(),
    val errorMessage: String? = null,
    val captureStatus: String = "Listo para Bluetooth SPP",
    val asrStatus: String = "Whisper no iniciado",
    val transcript: String = "",
    val transcriptIncomplete: Boolean = false,
    val contextSummary: String = "Evaluación experimental · Información insuficiente",
    val extractorSummary: String = "Información insuficiente · pendiente de transcripción",
    val behaviorWarnings: List<HomeBehaviorWarning> = emptyList(),
    val fraudLight: HomeFraudLight = HomeFraudLight.GREEN,
    val devices: List<DeviceChoice> = emptyList(),
    val devicePickPurpose: DevicePickPurpose = DevicePickPurpose.CAPTURE,
    val selectedDeviceAddress: String? = null,
    val callOrigin: com.app.dectectarllamadas.call.CallOrigin? = null,
    val alertStatus: com.app.dectectarllamadas.alert.AlertStatus = com.app.dectectarllamadas.alert.AlertStatus.Idle,
) {
    val hasBehaviorConcern: Boolean get() = behaviorWarnings.isNotEmpty()

    /** Replace, never accumulate: corrected/reset publications remove the banner. */
    fun withExtractorObservations(summary: String, warnings: List<HomeBehaviorWarning>,
        light: HomeFraudLight = HomeFraudLight.GREEN): HomeState =
        copy(extractorSummary=summary, behaviorWarnings=warnings.toList(), fraudLight=light)
}
