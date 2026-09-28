package com.app.dectectarllamadas.ui.screen.home

import java.io.File

data class HomeState(
    val isRecording: Boolean = false,
    val isPlaying: Boolean = false,
    val currentPlayingFile: File? = null,
    val savedAudios: List<File> = emptyList(),
    val errorMessage: String? = null
)