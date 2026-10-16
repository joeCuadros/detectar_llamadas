package com.app.dectectarllamadas.ui.screen.home

sealed interface HomeEvent {
    object ToggleRecording : HomeEvent
    data class SelectDevice(val address: String) : HomeEvent
    object CancelDevice : HomeEvent
    object PermissionDenied : HomeEvent
    /** Ajustes: list paired ESP32 devices to remember one without starting capture. */
    object PickDevice : HomeEvent
    data class SaveDevice(val address: String) : HomeEvent
}