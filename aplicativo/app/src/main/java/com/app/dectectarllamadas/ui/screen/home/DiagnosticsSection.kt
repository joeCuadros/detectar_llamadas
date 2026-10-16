package com.app.dectectarllamadas.ui.screen.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.app.dectectarllamadas.ui.theme.Hairline
import kotlinx.coroutines.launch

/** Ajustes > Diagnóstico: current fraud warnings and the full transcript. */
@Composable
fun DiagnosticsContent(state: HomeState) {
    Column(Modifier.fillMaxWidth()) {
        if (state.hasBehaviorConcern) BehaviorConcernCard(state.behaviorWarnings)
        FullTranscript(state)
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
