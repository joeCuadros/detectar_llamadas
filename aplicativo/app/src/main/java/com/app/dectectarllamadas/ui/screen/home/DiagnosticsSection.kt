package com.app.dectectarllamadas.ui.screen.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.app.dectectarllamadas.ui.theme.Hairline
import kotlinx.coroutines.launch

/** Ajustes > Diagnóstico: experimental detector output, full transcript and saved audio (unchanged behavior). */
@Composable
fun DiagnosticsContent(state: HomeState, onEvent: (HomeEvent) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        DiagnosticBlock("Detector experimental · SHADOW · no confirma fraude", state.contextSummary)
        DiagnosticBlock("Extractor gramatical · SHADOW · no confirma fraude", state.extractorSummary)
        if (state.hasBehaviorConcern) BehaviorConcernCard(state.behaviorWarnings)
        FullTranscript(state)
        Text("Audios guardados", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        if (state.savedAudios.isEmpty()) {
            Text("No hay audios guardados.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            state.savedAudios.forEach { file ->
                val playing = state.isPlaying && state.currentPlayingFile == file
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("${file.length() / 1024} KB", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { onEvent(if (playing) HomeEvent.StopPlayback else HomeEvent.PlayAudio(file)) }) {
                        Icon(if (playing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, contentDescription = if (playing) "Detener" else "Reproducir")
                    }
                    IconButton(onClick = { onEvent(HomeEvent.DeleteAudio(file)) }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Eliminar")
                    }
                }
                Hairline()
            }
        }
    }
}

@Composable
private fun DiagnosticBlock(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        Hairline()
    }
}

@Composable
private fun FullTranscript(state: HomeState) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Whisper local · español", style = MaterialTheme.typography.titleSmall)
        Text(state.asrStatus, style = MaterialTheme.typography.bodySmall)
        if (state.transcriptIncomplete) Text("Resultado incompleto: no usar como evidencia completa",
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        Column(Modifier.heightIn(max = 220.dp).verticalScroll(scroll)) {
            Text(state.transcript.ifBlank { "La transcripción aparecerá al recibir características. La evaluación contextual es experimental." },
                style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = scroll.value.toFloat(),
            onValueChange = { position -> scope.launch { scroll.scrollTo(position.toInt()) } },
            valueRange = 0f..scroll.maxValue.coerceAtLeast(1).toFloat(),
            enabled = scroll.maxValue > 0,
            colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.onBackground,
                activeTrackColor = MaterialTheme.colorScheme.onBackground),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Desplazar transcripción: inicio a fin" },
        )
        Hairline()
    }
}

/** In-app precaution only. All content is replaced from the latest typed publication. */
@Composable
internal fun BehaviorConcernCard(warnings: List<HomeBehaviorWarning>) {
    if (warnings.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Precaución: indicios de conducta riesgosa", style = MaterialTheme.typography.titleSmall)
        Text("Resultado experimental; no confirma fraude", style = MaterialTheme.typography.bodySmall)
        if (warnings.any { it.revisable }) Text("Provisional: puede cambiar al revisarse la transcripción",
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
            warnings.forEach { warning ->
                Spacer(Modifier.height(8.dp))
                Text(warning.heading, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(warning.detail, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        Hairline()
    }
}
