package com.app.dectectarllamadas.ui.screen.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.app.dectectarllamadas.history.HistoryLight
import com.app.dectectarllamadas.ui.theme.DirectorySection
import com.app.dectectarllamadas.ui.theme.Hairline
import com.app.dectectarllamadas.ui.theme.OutlineInkButton
import com.app.dectectarllamadas.ui.theme.SignalAmber
import com.app.dectectarllamadas.ui.theme.SignalGreen
import com.app.dectectarllamadas.ui.theme.SignalRed

/** Historial: a directory of past calls; tapping an entry opens what happened in that call. */
@Composable
fun HistoryScreen(state: HistoryUiState, vm: HistoryViewModel, modifier: Modifier = Modifier) {
    state.pendingDelete?.let { DeleteDialog(vm) }
    val detail = state.detail
    if (detail != null) {
        BackHandler(onBack = vm::close)
        HistoryDetailPage(detail, onBack = vm::close, onDelete = { vm.askDelete(detail.entry) }, modifier = modifier)
    } else {
        HistoryList(state, onOpen = vm::open, modifier = modifier)
    }
}

@Composable
private fun HistoryList(state: HistoryUiState, onOpen: (String) -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxSize()) {
        DirectorySection("Llamadas registradas · ${state.entries.size}", Modifier.padding(horizontal = 16.dp))
        if (state.loaded && state.entries.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Todavía no hay llamadas.", style = MaterialTheme.typography.headlineSmall)
                Text("Con la protección encendida, cada llamada queda anotada aquí con su semáforo, las alertas enviadas y lo que se dijo.",
                    style = MaterialTheme.typography.bodyLarge)
            }
            return
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(state.entries, key = { it.id }) { entry ->
                HistoryRow(entry) { onOpen(entry.id) }
                Hairline(Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClickLabel = "Ver detalle", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.dateLine, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(entry.callerLine, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(entry.durationLine, style = MaterialTheme.typography.bodyMedium)
            entry.alertLine?.let { AlertSummary(it) }
        }
        Spacer(Modifier.width(12.dp))
        LightMarker(entry.light, entry.lightLabel, Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun AlertSummary(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Icon(Icons.Outlined.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

/** Traffic-light marker: a small signal square plus its word, never color alone. */
@Composable
private fun LightMarker(light: HistoryLight, label: String, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onBackground
    val fill: Color? = when (light) {
        HistoryLight.GREEN -> SignalGreen
        HistoryLight.YELLOW -> SignalAmber
        HistoryLight.RED -> SignalRed
        HistoryLight.UNKNOWN -> null
    }
    Row(modifier.clearAndSetSemantics { contentDescription = "Semáforo: $label" }, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(16.dp)
                .then(if (fill != null) Modifier.background(fill, MaterialTheme.shapes.extraSmall) else Modifier)
                .border(1.dp, ink, MaterialTheme.shapes.extraSmall),
        )
        Spacer(Modifier.width(6.dp))
        Text(label.uppercase(), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun HistoryDetailPage(detail: HistoryDetail, onBack: () -> Unit, onDelete: () -> Unit, modifier: Modifier) {
    val entry = detail.entry
    LazyColumn(modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Volver al historial")
                }
                Text("Todas las llamadas", style = MaterialTheme.typography.labelLarge)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(entry.dateLine, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(entry.callerLine, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(entry.durationLine, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.size(10.dp))
                LightMarker(entry.light, entry.lightLabel)
                Text(detail.summary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp))
                if (detail.inProgress) Text("Llamada en curso: esta página se actualiza sola.",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item { DirectorySection("Cambios del semáforo", Modifier.padding(horizontal = 16.dp)) }
        if (detail.timeline.isEmpty()) item { Note("No se guardaron los cambios del semáforo de esta llamada.") }
        items(detail.timeline) { line -> RuledLine(line) }
        item { DirectorySection("Alertas por WhatsApp", Modifier.padding(horizontal = 16.dp)) }
        if (detail.alertLines.isEmpty()) item { Note("No se envió ninguna alerta en esta llamada.") }
        items(detail.alertLines) { line -> RuledLine(line) }
        item {
            DirectorySection("Lo que se dijo", Modifier.padding(horizontal = 16.dp))
            Note("La transcripción no separa quién habla.")
            if (detail.partialAudio) Note("Parte del audio no se entendió: puede faltar texto.")
        }
        when {
            !detail.transcriptFound -> item { Note("No se encontró la transcripción de esta llamada.") }
            detail.sentences.isEmpty() -> item { Note("La transcripción está vacía.") }
            else -> items(detail.sentences) { sentence ->
                Text(sentence, style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
                Hairline(Modifier.padding(horizontal = 16.dp))
            }
        }
        item {
            OutlineInkButton("Eliminar esta llamada", onClick = onDelete, icon = Icons.Outlined.Delete,
                modifier = Modifier.fillMaxWidth().padding(16.dp))
        }
    }
}

@Composable
private fun RuledLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
    Hairline(Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
private fun DeleteDialog(vm: HistoryViewModel) {
    AlertDialog(
        onDismissRequest = vm::cancelDelete,
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.background,
        title = { Text("¿Eliminar esta llamada?", style = MaterialTheme.typography.headlineSmall) },
        text = { Text("Se borrarán su registro y su transcripción. Esta acción no se puede deshacer.",
            style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = vm::confirmDelete) {
                Text("ELIMINAR", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onBackground)
            }
        },
        dismissButton = {
            TextButton(onClick = vm::cancelDelete) {
                Text("CANCELAR", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onBackground)
            }
        },
    )
}
