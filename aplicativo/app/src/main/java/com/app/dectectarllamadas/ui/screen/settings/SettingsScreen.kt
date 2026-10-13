package com.app.dectectarllamadas.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.app.dectectarllamadas.alert.AlertThreshold
import com.app.dectectarllamadas.family.PeruPhone
import com.app.dectectarllamadas.ui.screen.account.AccountUiState
import com.app.dectectarllamadas.ui.screen.account.FormMessage
import com.app.dectectarllamadas.ui.screen.family.CaregiverUiState
import com.app.dectectarllamadas.ui.screen.family.CaregiverViewModel
import com.app.dectectarllamadas.ui.screen.home.DevicePickerDialog
import com.app.dectectarllamadas.ui.screen.home.DiagnosticsContent
import com.app.dectectarllamadas.ui.screen.home.HomeEvent
import com.app.dectectarllamadas.ui.screen.home.HomeState
import com.app.dectectarllamadas.ui.theme.DirectoryChoiceRow
import com.app.dectectarllamadas.ui.theme.DirectoryField
import com.app.dectectarllamadas.ui.theme.DirectorySection
import com.app.dectectarllamadas.ui.theme.Hairline
import com.app.dectectarllamadas.ui.theme.InkButton
import com.app.dectectarllamadas.ui.theme.OutlineInkButton

/** Ajustes: ruled directory blocks for alerts, device, diagnostics and account. */
@Composable
fun SettingsScreen(
    caregiver: CaregiverUiState,
    caregiverVm: CaregiverViewModel,
    account: AccountUiState,
    onChangePassword: (String, String, String) -> Unit,
    onLogout: () -> Unit,
    home: HomeState,
    onHomeEvent: (HomeEvent) -> Unit,
    callPermissionGranted: Boolean,
    onRequestCallPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DevicePickerDialog(home, onHomeEvent)
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        WhatsAppBlock(caregiver, caregiverVm)
        DeviceBlock(home, onHomeEvent, callPermissionGranted, onRequestCallPermission)
        DiagnosticsBlock(home, onHomeEvent)
        AccountBlock(account, onChangePassword, onLogout)
    }
}

@Composable
private fun Detail(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Entry(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun WhatsAppBlock(state: CaregiverUiState, vm: CaregiverViewModel) {
    var editingToken by rememberSaveable { mutableStateOf(false) }
    var token by rememberSaveable { mutableStateOf("") }
    DirectorySection("Alertas por WhatsApp")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        if (state.hasToken && !editingToken) {
            Entry("API key de wapi", "Guardado ${state.tokenMask}")
            OutlineInkButton("Cambiar API key", onClick = { editingToken = true }, modifier = Modifier.fillMaxWidth())
        } else {
            DirectoryField(token, { token = it }, "API key de la sesión de wapi", password = true, imeAction = ImeAction.Done,
                supporting = "En wapi: tu sesión → API key. No uses el token personal wapi_pat_. Se guarda cifrado en este teléfono.")
            InkButton("Guardar API key", onClick = { vm.saveToken(token); token = ""; editingToken = false }, enabled = token.isNotBlank())
            if (state.hasToken) OutlineInkButton("Cancelar", onClick = { token = ""; editingToken = false }, modifier = Modifier.fillMaxWidth())
        }
        Hairline()
        Text("Cuándo avisar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
        DirectoryChoiceRow("Solo rojo", "Avisa cuando hay alto riesgo de fraude. Recomendado.",
            state.threshold == AlertThreshold.RED_ONLY) { vm.setThreshold(AlertThreshold.RED_ONLY) }
        DirectoryChoiceRow("Amarillo y rojo", "Avisa también cuando hay posible fraude. Llegarán más mensajes.",
            state.threshold == AlertThreshold.YELLOW_AND_RED) { vm.setThreshold(AlertThreshold.YELLOW_AND_RED) }
        Hairline()
        val recipients = state.contacts.filter { it.receivesAlerts }
        Entry("Reciben la alerta",
            if (recipients.isEmpty()) "Nadie todavía. Márcalo en Familia."
            else recipients.joinToString("\n") { "${it.name} · ${PeruPhone.format(it.phoneDigits)}" })
        OutlineInkButton(if (state.testSending) "Enviando…" else "Enviar mensaje de prueba", onClick = vm::sendTest,
            enabled = !state.testSending, modifier = Modifier.fillMaxWidth())
        state.testResult?.let { FormMessage(it) }
        Detail("Al activar las alertas aceptas que el número que llama, la hora, los indicios y el texto " +
            "transcrito de la llamada se envíen por WhatsApp a los familiares registrados. El audio no se graba ni se envía.")
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun DeviceBlock(home: HomeState, onEvent: (HomeEvent) -> Unit, callPermissionGranted: Boolean, onRequestCallPermission: () -> Unit) {
    DirectorySection("Dispositivo")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Entry("ESP32 elegido", home.selectedDeviceAddress?.let { "ESP32 (${it.takeLast(5)})" } ?: "Ninguno")
        Entry("Captura", home.captureStatus)
        home.errorMessage?.let { FormMessage(it) }
        OutlineInkButton("Elegir ESP32", onClick = { onEvent(HomeEvent.PickDevice) }, modifier = Modifier.fillMaxWidth())
        Hairline()
        Entry("Número de quien llama", if (callPermissionGranted) "Permitido" else "No permitido. Se verá «Número no disponible».")
        if (!callPermissionGranted) OutlineInkButton("Permitir", onClick = onRequestCallPermission, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun DiagnosticsBlock(home: HomeState, onEvent: (HomeEvent) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(top = 12.dp)
                .toggleable(value = open, role = Role.Button, onValueChange = { open = it }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("DIAGNÓSTICO", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            Text(if (open) "Ocultar" else "Mostrar", style = MaterialTheme.typography.labelMedium)
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
        androidx.compose.material3.HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.onBackground)
        if (open) {
            Detail("Datos técnicos para pruebas. No confirman fraude.")
            DiagnosticsContent(home, onEvent)
        }
    }
}

@Composable
private fun AccountBlock(state: AccountUiState, onChangePassword: (String, String, String) -> Unit, onLogout: () -> Unit) {
    var changing by rememberSaveable { mutableStateOf(false) }
    var current by rememberSaveable { mutableStateOf("") }
    var next by rememberSaveable { mutableStateOf("") }
    var confirmation by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.passwordChanged) {
        if (state.passwordChanged) { changing = false; current = ""; next = ""; confirmation = "" }
    }
    DirectorySection("Cuenta")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        state.profile?.let { profile ->
            Entry("Familiar responsable", "${profile.name} · ${PeruPhone.format(profile.phoneDigits)}")
            Entry("Persona protegida", profile.protectedName)
        }
        if (changing) {
            DirectoryField(current, { current = it }, "Contraseña actual", password = true)
            DirectoryField(next, { next = it }, "Nueva contraseña", supporting = "Mínimo 8 caracteres.", password = true)
            DirectoryField(confirmation, { confirmation = it }, "Repite la nueva contraseña", password = true, imeAction = ImeAction.Done)
            InkButton(if (state.busy) "Guardando…" else "Guardar contraseña", onClick = { onChangePassword(current, next, confirmation) }, enabled = !state.busy)
            OutlineInkButton("Cancelar", onClick = { changing = false }, modifier = Modifier.fillMaxWidth())
        } else {
            OutlineInkButton("Cambiar contraseña", onClick = { changing = true }, modifier = Modifier.fillMaxWidth())
        }
        state.passwordMessage?.let { FormMessage(it) }
        Hairline()
        Spacer(Modifier.height(4.dp))
        Detail("Al cerrar sesión, Familia y Ajustes vuelven a pedir la contraseña.")
        InkButton("Cerrar sesión", onClick = onLogout, icon = Icons.AutoMirrored.Outlined.Logout)
    }
}
