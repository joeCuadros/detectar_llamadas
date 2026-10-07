package com.app.dectectarllamadas.ui.screen.account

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.app.dectectarllamadas.ui.theme.DirectoryField
import com.app.dectectarllamadas.ui.theme.Hairline
import com.app.dectectarllamadas.ui.theme.InkButton
import com.app.dectectarllamadas.ui.theme.OutlineInkButton

/** Page heading + one plain line, directory style (no kicker above the heading). */
@Composable
internal fun PageHeader(title: String, lead: String?) {
    Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
    if (lead != null) {
        Spacer(Modifier.height(8.dp))
        Text(lead, style = MaterialTheme.typography.bodyLarge)
    }
    Spacer(Modifier.height(16.dp))
    Hairline()
}

@Composable
internal fun FormMessage(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** First run: the family caregiver creates the local account. */
@Composable
fun RegistrationScreen(state: AccountUiState, onRegister: (String, String, String, String, String) -> Unit, modifier: Modifier = Modifier) {
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var protectedName by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmation by rememberSaveable { mutableStateOf("") }
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PageHeader("Cuenta del familiar responsable",
            "Tu cuenta se guarda solo en este teléfono. No se envía a internet.")
        DirectoryField(name, { name = it }, "Tu nombre")
        DirectoryField(phone, { phone = it }, "Tu celular", supporting = "Ejemplo: 987 654 321", keyboardType = KeyboardType.Phone)
        DirectoryField(protectedName, { protectedName = it }, "Nombre de la persona que cuidas",
            supporting = "Aparece en la alerta que recibe la familia.")
        DirectoryField(password, { password = it }, "Contraseña", supporting = "Mínimo 8 caracteres.", password = true)
        DirectoryField(confirmation, { confirmation = it }, "Repite la contraseña", password = true, imeAction = ImeAction.Done)
        state.registrationError?.let { FormMessage(it) }
        Spacer(Modifier.height(6.dp))
        InkButton(if (state.busy) "Creando cuenta…" else "Crear cuenta",
            onClick = { onRegister(name, phone, protectedName, password, confirmation) }, enabled = !state.busy)
    }
}

/** Gate for Familia and Ajustes. Honest about recovery: there is none besides reinstalling. */
@Composable
fun UnlockScreen(state: AccountUiState, onUnlock: (String) -> Unit, modifier: Modifier = Modifier) {
    var password by rememberSaveable { mutableStateOf("") }
    var showForgot by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(36.dp))
        PageHeader("Solo para el familiar responsable", "Ingresa tu contraseña de familiar responsable.")
        DirectoryField(password, { password = it }, "Contraseña", password = true, imeAction = ImeAction.Done)
        state.unlockError?.let { FormMessage(it) }
        InkButton(if (state.busy) "Revisando…" else "Desbloquear", onClick = { onUnlock(password); password = "" }, enabled = !state.busy && password.isNotEmpty())
        TextButton(onClick = { showForgot = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("¿Olvidaste tu contraseña?", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
        }
        Text("Se bloquea al salir de la aplicación o después de 5 minutos.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (showForgot) AlertDialog(
        onDismissRequest = { showForgot = false },
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.background,
        title = { Text("No se puede recuperar", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Text("La contraseña solo existe en este teléfono y no tiene copia. Si la olvidaste, desinstala y " +
                "vuelve a instalar la aplicación. Se borrarán la cuenta, los familiares y el token de WhatsApp, " +
                "y tendrás que configurarlos de nuevo.", style = MaterialTheme.typography.bodyMedium)
        },
        confirmButton = {
            TextButton(onClick = { showForgot = false }) {
                Text("ENTENDIDO", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onBackground)
            }
        },
    )
}

/** Plain-language rationale before asking for phone state + call log (caller number). */
@Composable
fun CallPermissionScreen(onAllow: () -> Unit, onSkip: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PageHeader("Saber quién llama", "Para mostrar el número que llama y ponerlo en la alerta a tu familia, " +
            "la aplicación necesita dos permisos de Android.")
        PermissionLine("Estado del teléfono", "Saber cuándo empieza y termina una llamada.")
        PermissionLine("Registro de llamadas", "Leer el número de quien llama. No se guarda ni se envía tu historial.")
        Text("Si no das el permiso, la aplicación funciona igual y verás «Número no disponible».",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        InkButton("Permitir", onClick = onAllow)
        OutlineInkButton("Ahora no", onClick = onSkip, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PermissionLine(title: String, detail: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(10.dp))
        Hairline()
    }
}
