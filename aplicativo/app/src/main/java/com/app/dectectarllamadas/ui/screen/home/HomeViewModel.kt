package com.app.dectectarllamadas.ui.screen.home

import android.app.Application
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.app.dectectarllamadas.AudioForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private var playbackJob: Job? = null

    // A 8000 Hz, coordinado con el servicio
    private val sampleRate = 8000
    private val storageDir = getApplication<Application>().filesDir

    init {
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
            is HomeEvent.PlayAudio -> startPlayback(event.file)
            is HomeEvent.StopPlayback -> stopPlayback()
            is HomeEvent.LoadFiles -> { viewModelScope.launch { refreshState() } }
            is HomeEvent.DeleteAudio -> deleteAudio(event.file)
        }
    }

    private fun toggleRecording() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, AudioForegroundService::class.java)
        val wasRunning = AudioForegroundService.isServiceRunning

        if (wasRunning) {
            intent.action = AudioForegroundService.ACTION_STOP
            ctx.startService(intent)
        } else {
            intent.action = AudioForegroundService.ACTION_START
            ContextCompat.startForegroundService(ctx, intent)
        }
        _state.update { it.copy(isRecording = !wasRunning) }
    }

    private suspend fun refreshState() {
        val files = withContext(Dispatchers.IO) {
            storageDir.listFiles { _, name -> name.endsWith(".pcm") }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()
        }
        _state.update {
            it.copy(isRecording = AudioForegroundService.isServiceRunning, savedAudios = files)
        }
    }

    private fun startPlayback(file: File) {
        stopPlayback()
        _state.update { it.copy(isPlaying = true, currentPlayingFile = file) }

        playbackJob = viewModelScope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null
            var fis: FileInputStream? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                val bufSize = maxOf(minBuf, 4000)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                fis = FileInputStream(file)
                val chunkSize = 640
                val buffer = ByteArray(chunkSize)
                var buffered = 0
                var started = false
                val prebufferBytes = 4000

                while (isActive) {
                    val n = fis.read(buffer)
                    if (n < 0) break
                    track.write(buffer, 0, n)

                    if (!started) {
                        buffered += n
                        if (buffered >= prebufferBytes) {
                            track.play()
                            started = true
                        }
                    }
                }
                if (!started) track.play()
                if (isActive) delay(350)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("UDP_PLAY", "Error reproduciendo: ${e.message}")
            } finally {
                try { fis?.close() } catch (ignored: Exception) {}
                try {
                    track?.stop()
                    track?.release()
                } catch (ignored: Exception) {}
                if (_state.value.currentPlayingFile == file) {
                    _state.update { it.copy(isPlaying = false, currentPlayingFile = null) }
                }
            }
        }
    }

    private fun stopPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        _state.update { it.copy(isPlaying = false, currentPlayingFile = null) }
    }

    private fun deleteAudio(file: File) {
        if (_state.value.currentPlayingFile == file) stopPlayback()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { if (file.exists()) file.delete() }
            refreshState()
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopPlayback()
    }
}