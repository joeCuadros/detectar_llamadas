package com.app.dectectarllamadas.ui.screen.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonAdd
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.app.dectectarllamadas.family.FamilyContact
import com.app.dectectarllamadas.family.PeruPhone
import com.app.dectectarllamadas.ui.screen.account.PageHeader
import com.app.dectectarllamadas.ui.theme.DirectoryField
import com.app.dectectarllamadas.ui.theme.DirectorySection
import com.app.dectectarllamadas.ui.theme.DirectorySwitchRow
import com.app.dectectarllamadas.ui.theme.Hairline
import com.app.dectectarllamadas.ui.theme.InkButton
import com.app.dectectarllamadas.ui.theme.OutlineInkButton

/**
 * Familia: directory listing of emergency contacts. In onboarding mode it adds a heading and a
 * "Continuar" action that needs at least one contact.
 */
@Composable
fun FamilyScreen(
    state: CaregiverUiState,
    vm: CaregiverViewModel,
    modifier: Modifier = Modifier,
    onboarding: Boolean = false,
    onContinue: () -> Unit = {},
) {
    state.editor?.let { editor ->
        ContactEditorForm(editor, vm, modifier)
        return
    }
    state.pendingDelete?.let { contact ->
        AlertDialog(
            onDismissRequest = vm::cancelDelete,
            shape = MaterialTheme.shapes.medium,
            containerColor = MaterialTheme.colorScheme.background,
            title = { Text("¿Eliminar a ${contact.name}?", style = MaterialTheme.typography.headlineSmall) },
            text = { Text("Dejará de recibir alertas. Esta acción no se puede deshacer.", style = MaterialTheme.typography.bodyMedium) },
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
    Column(modifier.fillMaxSize()) {
        if (onboarding) Column(Modifier.padding(horizontal = 16.dp, vertical = 20.dp)) {
            PageHeader("Agrega a tu familia", "Registra al menos un familiar. Recibirá un WhatsApp si la llamada parece fraude.")
        }
        DirectorySection("Contactos de emergencia · ${state.contacts.size}", Modifier.padding(horizontal = 16.dp))
        if (state.contacts.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Todavía no hay familiares.", style = MaterialTheme.typography.headlineSmall)
                Text("Agrega a la persona que debe enterarse si llaman para estafar.", style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(state.contacts, key = { it.id }) { contact ->
                    ContactEntry(contact, onEdit = { vm.startEdit(contact) }, onDelete = { vm.askDelete(contact) })
                    Hairline(Modifier.padding(horizontal = 16.dp))
                }
            }
        }
        Hairline()
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onboarding && state.contacts.isNotEmpty()) {
                InkButton("Continuar", onClick = onContinue)
                OutlineInkButton("Agregar otro familiar", onClick = vm::startAdd, icon = Icons.Outlined.PersonAdd, modifier = Modifier.fillMaxWidth())
            } else {
                InkButton("Agregar familiar", onClick = vm::startAdd, icon = Icons.Outlined.PersonAdd)
                if (onboarding) OutlineInkButton("Hacerlo después", onClick = onContinue, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ContactEntry(contact: FamilyContact, onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(contact.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(listOf(contact.relationship, PeruPhone.format(contact.phoneDigits)).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge)
            if (contact.receivesAlerts) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.Outlined.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Recibe alertas por WhatsApp", style = MaterialTheme.typography.labelMedium)
            }
        }
        IconButton(onClick = onEdit, modifier = Modifier.size(48.dp).semantics { contentDescription = "Editar a ${contact.name}" }) {
            Icon(Icons.Outlined.Edit, contentDescription = null)
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(48.dp).semantics { contentDescription = "Eliminar a ${contact.name}" }) {
            Icon(Icons.Outlined.Delete, contentDescription = null)
        }
    }
}

@Composable
private fun ContactEditorForm(editor: ContactEditor, vm: CaregiverViewModel, modifier: Modifier) {
    val draft = editor.draft
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PageHeader(if (editor.id == null) "Nuevo familiar" else "Editar familiar", null)
        DirectoryField(draft.name, { vm.updateDraft(draft.copy(name = it)) }, "Nombre", error = editor.validation?.nameError)
        DirectoryField(draft.relationship, { vm.updateDraft(draft.copy(relationship = it)) }, "Parentesco",
            supporting = "Por ejemplo: hija, sobrino, vecina.")
        DirectoryField(draft.phone, { vm.updateDraft(draft.copy(phone = it)) }, "Celular",
            supporting = "9 dígitos. Si es de otro país, empieza con +.", error = editor.validation?.phoneError,
            keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done)
        DirectorySwitchRow("Recibe alertas por WhatsApp", "Le llega un mensaje si la llamada parece fraude.",
            draft.receivesAlerts) { vm.updateDraft(draft.copy(receivesAlerts = it)) }
        Hairline()
        Spacer(Modifier.height(6.dp))
        InkButton("Guardar", onClick = vm::saveEditor)
        OutlineInkButton("Cancelar", onClick = vm::cancelEdit, modifier = Modifier.fillMaxWidth())
    }
}
