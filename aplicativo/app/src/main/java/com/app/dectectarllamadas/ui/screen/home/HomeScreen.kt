package com.app.dectectarllamadas.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.os.Build
import com.app.dectectarllamadas.BluetoothAccess
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(
    state: HomeState,
    onEvent: (HomeEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val transcriptScroll = rememberScrollState()
    val scrollScope = rememberCoroutineScope()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onEvent(if (granted) HomeEvent.ToggleRecording else HomeEvent.PermissionDenied)
    }
    if (state.devices.isNotEmpty()) AlertDialog(
        onDismissRequest = { onEvent(HomeEvent.CancelDevice) },
        title = { Text("Selecciona el ESP32 de esta llamada") },
        text = { Column { state.devices.forEach { device ->
            TextButton(onClick = { onEvent(HomeEvent.SelectDevice(device.address)) }) { Text(device.label) }
        } } },
        confirmButton = {}, dismissButton = { TextButton(onClick = { onEvent(HomeEvent.CancelDevice) }) { Text("Cancelar") } }
    )
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        // --- SECCIÓN DE GRABACIÓN ---
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (state.isRecording) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = state.errorMessage ?: state.captureStatus,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        val required = BluetoothAccess.requiredPermission(Build.VERSION.SDK_INT)
                        if (state.isRecording || ContextCompat.checkSelfPermission(context, required) == PackageManager.PERMISSION_GRANTED)
                            onEvent(HomeEvent.ToggleRecording)
                        else permission.launch(required)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (state.isRecording) "Detener Guardado" else "Iniciar Captura de Llamada")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        FraudTrafficLightCard(state.fraudLight)
        if (state.hasBehaviorConcern) {
            Spacer(modifier = Modifier.height(12.dp))
            BehaviorConcernCard(state.behaviorWarnings)
        }
        Spacer(modifier = Modifier.height(24.dp))
        Card(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Whisper local · español",fontWeight = FontWeight.Bold)
                Text(state.asrStatus,style = MaterialTheme.typography.bodySmall)
                if (state.transcriptIncomplete) Text("Resultado incompleto: no usar como evidencia completa",color = MaterialTheme.colorScheme.error)
                Text(state.transcript.ifBlank { "La transcripción aparecerá al recibir características. La evaluación contextual es experimental." },
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(transcriptScroll))
                Slider(
                    value = transcriptScroll.value.toFloat(),
                    onValueChange = { position ->
                        scrollScope.launch { transcriptScroll.scrollTo(position.toInt()) }
                    },
                    valueRange = 0f..transcriptScroll.maxValue.coerceAtLeast(1).toFloat(),
                    enabled = transcriptScroll.maxValue > 0,
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = "Desplazar transcripción: inicio a fin"
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Card(modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)) {
            Column(modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                Text("Detector experimental · SHADOW · no confirma fraude",fontWeight = FontWeight.Bold)
                Text(state.contextSummary,style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
            Column(modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                Text("Extractor gramatical · SHADOW · no confirma fraude",fontWeight = FontWeight.Bold)
                Text(state.extractorSummary,style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Audios Guardados",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))

        // --- LISTA DE REPRODUCCIÓN ---
        if (state.savedAudios.isEmpty()) {
            Text(
                text = "No hay llamadas interceptadas aún.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp)
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
            ) {
                items(state.savedAudios) { file ->
                    val isThisPlaying = state.isPlaying && state.currentPlayingFile == file

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${file.length() / 1024} KB",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        IconButton(
                            onClick = {
                                if (isThisPlaying) onEvent(HomeEvent.StopPlayback)
                                else onEvent(HomeEvent.PlayAudio(file))
                            },
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = if (isThisPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer
                            )
                        ) {
                            Icon(
                                imageVector = if (isThisPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = if (isThisPlaying) "Detener" else "Reproducir",
                                tint = if (isThisPlaying) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))

                        IconButton(
                            onClick = { onEvent(HomeEvent.DeleteAudio(file)) },
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Eliminar",
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }
    }
}

/** In-app precaution only. All content is replaced from the latest typed publication. */
@Composable
internal fun FraudTrafficLightCard(light: HomeFraudLight) {
    val (title, detail) = when (light) {
        HomeFraudLight.GREEN -> "Sin indicios de fraude" to "No se detectan señales de riesgo en lo transcrito hasta ahora."
        HomeFraudLight.YELLOW -> "Posible fraude" to "La conversación se parece a un intento de fraude. No compartas datos y verifica por un canal oficial."
        HomeFraudLight.RED -> "Alto riesgo de fraude" to "Patrón completo de fraude. Cuelga y llama tú al número oficial; no entregues claves, códigos ni dinero."
    }
    val lampColors = listOf(Color(0xFF2E7D32), Color(0xFFF9A825), Color(0xFFC62828))
    val active = light.ordinal
    Card(modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Semáforo de fraude: $title" }) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lampColors.forEachIndexed { index, color ->
                    Box(modifier = Modifier.size(18.dp).clip(RoundedCornerShape(50))
                        .background(if (index == active) color else color.copy(alpha = 0.18f)))
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold, color = lampColors[active])
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun BehaviorConcernCard(warnings: List<HomeBehaviorWarning>) {
    if(warnings.isEmpty()) return
    Card(modifier=Modifier.fillMaxWidth(), colors=CardDefaults.cardColors(
        containerColor=Color(0xFFFFE0A3), contentColor=Color(0xFF382700))) {
        Column(modifier=Modifier.padding(12.dp)) {
            Text("Precaución: indicios de conducta riesgosa",fontWeight=FontWeight.Bold)
            Text("Resultado experimental; no confirma fraude",style=MaterialTheme.typography.bodySmall)
            if(warnings.any { it.revisable }) Text(
                "Provisional: puede cambiar al revisarse la transcripción",
                style=MaterialTheme.typography.bodySmall,fontWeight=FontWeight.Bold)
            Column(modifier=Modifier.heightIn(max=160.dp).verticalScroll(rememberScrollState())) {
                warnings.forEach { warning ->
                    Spacer(modifier=Modifier.height(8.dp))
                    Text(warning.heading,fontWeight=FontWeight.SemiBold)
                    Text(warning.detail,style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
