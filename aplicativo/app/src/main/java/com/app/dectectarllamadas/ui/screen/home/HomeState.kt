package com.app.dectectarllamadas.ui.screen.home

import java.io.File

data class DeviceChoice(val address: String, val label: String)

/** Typed, revisable observations. Never a fraud probability or a sticky alert. */
data class HomeBehaviorWarning(val heading: String, val detail: String, val revisable: Boolean)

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
    val devices: List<DeviceChoice> = emptyList()
) {
    val hasBehaviorConcern: Boolean get() = behaviorWarnings.isNotEmpty()

    /** Replace, never accumulate: corrected/reset publications remove the banner. */
    fun withExtractorObservations(summary: String, warnings: List<HomeBehaviorWarning>): HomeState =
        copy(extractorSummary=summary, behaviorWarnings=warnings.toList())
}
