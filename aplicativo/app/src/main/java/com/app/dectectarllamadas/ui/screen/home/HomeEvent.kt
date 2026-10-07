package com.app.dectectarllamadas.ui.screen.home

import java.io.File

sealed interface HomeEvent {
    object ToggleRecording : HomeEvent
    data class SelectDevice(val address: String) : HomeEvent
    object CancelDevice : HomeEvent
    object PermissionDenied : HomeEvent
    data class PlayAudio(val file: File) : HomeEvent
    object StopPlayback : HomeEvent
    object LoadFiles : HomeEvent
    data class DeleteAudio(val file: File) : HomeEvent
    /** Ajustes: list paired ESP32 devices to remember one without starting capture. */
    object PickDevice : HomeEvent
    data class SaveDevice(val address: String) : HomeEvent
}