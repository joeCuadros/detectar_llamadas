package com.app.dectectarllamadas.ui.screen.home

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.app.dectectarllamadas.BluetoothAccess
import com.app.dectectarllamadas.alert.AlertStatus
import com.app.dectectarllamadas.ui.theme.DirectorySection
import com.app.dectectarllamadas.ui.theme.Hairline
import com.app.dectectarllamadas.ui.theme.InkButton
import com.app.dectectarllamadas.ui.theme.SignalAmber
import com.app.dectectarllamadas.ui.theme.SignalGreen
import com.app.dectectarllamadas.ui.theme.SignalOnAmber
import com.app.dectectarllamadas.ui.theme.SignalOnGreen
import com.app.dectectarllamadas.ui.theme.SignalOnRed
import com.app.dectectarllamadas.ui.theme.SignalRed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Llamada: the protected person's view. Caller entry, traffic-light block with one safe action,
 * what is being said, and one primary action.
 */
@Composable
fun HomeScreen(
    state: HomeState,
    onEvent: (HomeEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onEvent(if (granted) HomeEvent.ToggleRecording else HomeEvent.PermissionDenied)
    }
    DevicePickerDialog(state, onEvent)
    Column(modifier.fillMaxSize()) {
        Text(
            CallPresentation.callerLine(state.callOrigin),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        StatusBlock(light = state.fraudLight, protecting = state.isRecording || state.fraudLight != HomeFraudLight.GREEN)
        CallPresentation.alertLine(state.alertStatus)?.let { line ->
            AlertLine(line, failed = state.alertStatus is AlertStatus.Failed)
        }
        DirectorySection("Lo que se está diciendo", Modifier.padding(horizontal = 16.dp))
        TranscriptColumn(state.transcript, Modifier.weight(1f).fillMaxWidth())
        Hairline()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            state.errorMessage?.let { error ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(error, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                "${state.captureStatus} · ${state.asrStatus}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            InkButton(
                text = if (state.isRecording) "Detener protección" else "Iniciar protección",
                onClick = {
                    val required = BluetoothAccess.requiredPermission(Build.VERSION.SDK_INT)
                    if (state.isRecording || ContextCompat.checkSelfPermission(context, required) == PackageManager.PERMISSION_GRANTED)
                        onEvent(HomeEvent.ToggleRecording)
                    else permission.launch(required)
                },
            )
        }
    }
}

private data class StatusCopy(val word: String, val headline: String, val action: String,
    val background: Color, val content: Color)

@Composable
private fun statusCopy(light: HomeFraudLight, protecting: Boolean): StatusCopy = when {
    !protecting -> StatusCopy("APAGADO", "Protección apagada",
        "Toca «Iniciar protección» antes de contestar una llamada.",
        MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface)
    light == HomeFraudLight.GREEN -> StatusCopy("VERDE", "Sin indicios de fraude",
        "Puedes seguir hablando. Nunca des claves ni códigos por teléfono.", SignalGreen, SignalOnGreen)
    light == HomeFraudLight.YELLOW -> StatusCopy("AMARILLO", "Posible fraude",
        "No des datos ni claves. Si te piden dinero, cuelga y llama a tu familia.", SignalAmber, SignalOnAmber)
    else -> StatusCopy("ROJO", "Alto riesgo de fraude",
        "Cuelga ahora. Llama tú al número oficial de tu banco. No entregues claves, códigos ni dinero.",
        SignalRed, SignalOnRed)
}

/** Full-width traffic-light block: color + drawn glyph + color word + headline + one safe action. */
@Composable
internal fun StatusBlock(light: HomeFraudLight, protecting: Boolean) {
    val copy = statusCopy(light, protecting)
    Row(
        Modifier.fillMaxWidth().background(copy.background)
            .then(if (!protecting) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant) else Modifier)
            .padding(horizontal = 16.dp, vertical = 18.dp)
            .clearAndSetSemantics {
                contentDescription = "Estado de la llamada: ${copy.headline}. ${copy.action}"
                liveRegion = LiveRegionMode.Assertive
            },
        verticalAlignment = Alignment.Top,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
            StatusGlyph(if (protecting) light else null, copy.content, Modifier.size(60.dp))
            Spacer(Modifier.height(6.dp))
            Text(copy.word, style = MaterialTheme.typography.labelMedium, color = copy.content, maxLines = 1)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(copy.headline, style = MaterialTheme.typography.displayMedium, color = copy.content)
            Spacer(Modifier.height(8.dp))
            Text(copy.action, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = copy.content)
        }
    }
}

/** Distinct drawn shapes so the state never depends on color: circle+check, triangle+!, octagon+X. */
@Composable
internal fun StatusGlyph(light: HomeFraudLight?, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = size.minDimension * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width; val h = size.height
        when (light) {
            HomeFraudLight.GREEN -> {
                drawCircle(color, radius = w * 0.44f, style = stroke)
                drawPath(Path().apply { moveTo(w * 0.28f, h * 0.52f); lineTo(w * 0.44f, h * 0.67f); lineTo(w * 0.73f, h * 0.36f) }, color, style = stroke)
            }
            HomeFraudLight.YELLOW -> {
                drawPath(Path().apply { moveTo(w * 0.5f, h * 0.07f); lineTo(w * 0.95f, h * 0.9f); lineTo(w * 0.05f, h * 0.9f); close() }, color, style = stroke)
                drawLine(color, Offset(w * 0.5f, h * 0.37f), Offset(w * 0.5f, h * 0.62f), stroke.width, StrokeCap.Round)
                drawCircle(color, radius = stroke.width * 0.7f, center = Offset(w * 0.5f, h * 0.76f))
            }
            HomeFraudLight.RED -> {
                drawPath(octagon(), color, style = stroke)
                drawLine(color, Offset(w * 0.34f, h * 0.34f), Offset(w * 0.66f, h * 0.66f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * 0.66f, h * 0.34f), Offset(w * 0.34f, h * 0.66f), stroke.width, StrokeCap.Round)
            }
            null -> {
                drawCircle(color, radius = w * 0.44f, style = stroke)
                drawLine(color, Offset(w * 0.3f, h * 0.5f), Offset(w * 0.7f, h * 0.5f), stroke.width, StrokeCap.Round)
            }
        }
    }
}

private fun DrawScope.octagon(): Path = Path().apply {
    val r = size.minDimension * 0.46f
    val c = center
    for (i in 0 until 8) {
        val a = PI / 8 + i * PI / 4
        val p = Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat())
        if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
    }
    close()
}

@Composable
private fun AlertLine(text: String, failed: Boolean) {
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
            Icon(if (failed) Icons.Outlined.Info else Icons.Outlined.Sms, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        Hairline()
    }
}

@Composable
private fun TranscriptColumn(transcript: String, modifier: Modifier) {
    val lines = remember(transcript) { CallPresentation.transcriptLines(transcript) }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size, lines.lastOrNull()) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.lastIndex) }
    if (lines.isEmpty()) {
        Box(modifier.padding(16.dp)) {
            Text("Aquí aparecerá lo que se dice en la llamada.", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(modifier, state = list) {
        itemsIndexed(lines) { index, line ->
            Text(line, style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (index == lines.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
            if (index != lines.lastIndex) Hairline(Modifier.padding(horizontal = 16.dp))
        }
    }
}

/** ESP32 picker shared by Llamada (start capture) and Ajustes (remember device). */
@Composable
fun DevicePickerDialog(state: HomeState, onEvent: (HomeEvent) -> Unit) {
    if (state.devices.isEmpty()) return
    AlertDialog(
        onDismissRequest = { onEvent(HomeEvent.CancelDevice) },
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.background,
        title = { Text("Elige el ESP32", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                state.devices.forEach { device ->
                    TextButton(
                        onClick = {
                            onEvent(if (state.devicePickPurpose == DevicePickPurpose.SAVE) HomeEvent.SaveDevice(device.address)
                            else HomeEvent.SelectDevice(device.address))
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(device.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground) }
                    Hairline()
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { onEvent(HomeEvent.CancelDevice) }) {
                Text("CANCELAR", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onBackground)
            }
        },
    )
}
