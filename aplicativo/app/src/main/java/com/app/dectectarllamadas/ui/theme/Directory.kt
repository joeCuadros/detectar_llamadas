/**
 * Visual direction contract — "Páginas Blancas".
 *
 * THESIS: the call reads like an entry in the printed telephone directory and the
 * emergency-numbers list taped next to the home phone: who is calling, what is being said, what
 * to do. Refuses the category default (navy security dashboard with shield icons and neon).
 *
 * OWN-WORLD: directory paper ground (light: #F4F1E8 paper, #141414 ink, hairline rules #141414
 * at 12–20% alpha; dark scheme = "negative": #121210 ground, #EDE8DA paper-colored text). Columns
 * separated by 1dp hairline rules, never cards-with-shadows; dense directory listings with bold
 * condensed surnames/labels and regular body. The ONLY saturated color on any screen is the
 * traffic-light state: green #1E7A3A, amber #E2A100 (pair with ink text, not white), red #C8231C.
 * Status is never color alone: label + drawn icon + color. Type: a condensed grotesque display
 * voice for headings/entries (Barlow Condensed via Compose downloadable Google Fonts, fallback
 * `sans-serif-condensed`), body Barlow (same provider, fallback default sans). Mapped to the
 * Material type scale in Type.kt using sp; status headline uses displayMedium/large weights.
 * Shapes: square-ish (2–4dp corners) like printed paper; buttons are solid ink rectangles with
 * paper text (primary) or 1dp ink outline (secondary). Thumb-index motif: the bottom
 * NavigationBar items styled like directory thumb tabs (ink block on the selected tab,
 * letters/labels in condensed caps). No gradient text, no glass, no emoji, no colored
 * side-borders >1dp, no nested cards, no eyebrow/kicker labels above headings.
 *
 * STORY: protected person sees the state in one glance and the safe action; caregiver sets up
 * family, WhatsApp and the device.
 *
 * FIRST VIEWPORT (Llamada screen): top: directory-style call entry — caller line ("Llamada de
 * 987 654 321 · 10:42" or "Sin llamada en curso"), then a full-width status block in the
 * traffic-light color carrying a large label (VERDE "Sin indicios de fraude" / AMARILLO "Posible
 * fraude" / ROJO "Alto riesgo de fraude"), a drawn status icon and one concrete safe-action
 * sentence; below, "Lo que se está diciendo" as a ruled directory column with the latest
 * transcript lines in large readable type (bodyLarge+, most recent last, auto-scroll); one
 * primary action at the bottom: "Iniciar protección" / "Detener protección" (ink button, ≥56dp
 * tall). Capture/ASR status as one small line. When RED and an alert was sent, a line: "Avisamos
 * a tu familia por WhatsApp · 10:43" (or the failure text).
 *
 * FORM: Material 3 structure (Scaffold, top app bar, NavigationBar with 4 destinations: Llamada,
 * Historial, Familia, Ajustes), themed into the directory world. Seed key 40b645be.
 *
 * FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the
 * verdict, and DESIGN.md
 */
package com.app.dectectarllamadas.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Hairline rule between directory columns and rows. */
@Composable
fun Hairline(modifier: Modifier = Modifier) =
    HorizontalDivider(modifier, thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

/** Section head of a directory page: condensed caps over a 1dp ink rule. */
@Composable
fun DirectorySection(title: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(title.uppercase(), style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 20.dp, bottom = 6.dp).semantics { heading() })
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.onBackground)
    }
}

/** Primary action: solid ink rectangle, paper text. */
@Composable
fun InkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.extraSmall,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f),
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp)); Spacer(Modifier.width(10.dp)) }
        Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

/** Secondary action: 1dp ink outline. */
@Composable
fun OutlineInkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    OutlinedButton(
        onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.extraSmall,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) 1f else 0.3f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

/** Square-cornered text field with ink outline; errors are worded, not colored. */
@Composable
fun DirectoryField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    error: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    singleLine: Boolean = true,
) {
    var reveal by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        isError = error != null,
        textStyle = MaterialTheme.typography.bodyLarge,
        shape = MaterialTheme.shapes.extraSmall,
        visualTransformation = if (password && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType, imeAction = imeAction),
        trailingIcon = if (password) {
            {
                IconButton(onClick = { reveal = !reveal }) {
                    Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (reveal) "Ocultar contraseña" else "Mostrar contraseña")
                }
            }
        } else null,
        supportingText = (error ?: supporting)?.let { text ->
            { Text(if (error != null) "Revisa: $text" else text, style = MaterialTheme.typography.bodySmall) }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.onBackground,
            unfocusedBorderColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f),
            errorBorderColor = MaterialTheme.colorScheme.onBackground,
            focusedLabelColor = MaterialTheme.colorScheme.onBackground,
            cursorColor = MaterialTheme.colorScheme.onBackground,
        ),
    )
}

/** One row of a ruled directory column with a switch. Whole row is the touch target. */
@Composable
fun DirectorySwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
            checkedTrackColor = MaterialTheme.colorScheme.primary,
            checkedBorderColor = MaterialTheme.colorScheme.primary,
            uncheckedThumbColor = MaterialTheme.colorScheme.onBackground,
            uncheckedTrackColor = MaterialTheme.colorScheme.background,
            uncheckedBorderColor = MaterialTheme.colorScheme.onBackground))
    }
}

/** Single-choice row (radio). */
@Composable
fun DirectoryChoiceRow(title: String, detail: String?, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(
            selectedColor = MaterialTheme.colorScheme.onBackground,
            unselectedColor = MaterialTheme.colorScheme.onBackground))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Directory thumb tab for the NavigationBar: the selected tab is a solid ink block with paper
 * caps; others are paper with ink caps, separated by hairlines.
 */
@Composable
fun RowScope.ThumbTab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    locked: Boolean,
    onClick: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onBackground
    val paper = MaterialTheme.colorScheme.background
    Box(
        Modifier.weight(1f).fillMaxHeight()
            .background(if (selected) ink else paper)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val content = if (selected) paper else ink
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(24.dp))
                if (locked) Icon(Icons.Outlined.Lock, contentDescription = "Bloqueado", tint = content,
                    modifier = Modifier.padding(start = 2.dp).size(14.dp))
            }
            Spacer(Modifier.height(4.dp))
            Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = content)
        }
    }
}

/**
 * Bottom navigation (Material NavigationBar role) drawn as a directory thumb index: a ruled strip
 * of tabs that touch each other, above the system navigation inset.
 */
@Composable
fun ThumbIndexBar(content: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.onBackground)
        Row(Modifier.fillMaxWidth().height(68.dp).selectableGroup(), content = content)
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

/** Hairline between thumb tabs. */
@Composable
fun ThumbTabDivider() = VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

/** Ruled column container: content between hairlines, no card, no shadow. */
@Composable
fun RuledColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        content()
        Hairline()
    }
}

val SignalOnGreen = Paper
val SignalOnAmber = Ink
val SignalOnRed = Paper
