package com.app.dectectarllamadas.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.app.dectectarllamadas.ui.screen.account.AccountViewModel
import com.app.dectectarllamadas.ui.screen.account.CallPermissionScreen
import com.app.dectectarllamadas.ui.screen.account.RegistrationScreen
import com.app.dectectarllamadas.ui.screen.account.UnlockScreen
import com.app.dectectarllamadas.ui.screen.family.CaregiverViewModel
import com.app.dectectarllamadas.ui.screen.family.FamilyScreen
import com.app.dectectarllamadas.ui.screen.home.HomeScreen
import com.app.dectectarllamadas.ui.screen.history.HistoryScreen
import com.app.dectectarllamadas.ui.screen.history.HistoryViewModel
import com.app.dectectarllamadas.ui.screen.home.HomeViewModel
import com.app.dectectarllamadas.ui.screen.settings.SettingsScreen
import com.app.dectectarllamadas.ui.theme.Hairline
import com.app.dectectarllamadas.ui.theme.ThumbIndexBar
import com.app.dectectarllamadas.ui.theme.ThumbTab
import com.app.dectectarllamadas.ui.theme.ThumbTabDivider

enum class Destination(val label: String, val icon: ImageVector, val caregiverOnly: Boolean) {
    LLAMADA("Llamada", Icons.Outlined.Call, false),
    HISTORIAL("Historial", Icons.Outlined.History, true),
    FAMILIA("Familia", Icons.Outlined.Groups, true),
    AJUSTES("Ajustes", Icons.Outlined.Settings, true),
}

private val CALL_PERMISSIONS = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)

private fun callPermissionGranted(context: Context) =
    CALL_PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

/** App shell: first-run flow, then Llamada / Historial / Familia / Ajustes with directory thumb tabs. */
@Composable
fun AppRoot(home: HomeViewModel, account: AccountViewModel, caregiver: CaregiverViewModel, history: HistoryViewModel) {
    val context = LocalContext.current
    val accountState by account.state.collectAsState()
    val homeState by home.state.collectAsState()
    val caregiverState by caregiver.state.collectAsState()
    val historyState by history.state.collectAsState()
    var callGranted by remember { mutableStateOf(callPermissionGranted(context)) }
    val callPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        callGranted = callPermissionGranted(context)
        account.markCallPermissionAsked()
    }
    LifecycleResumeEffect(Unit) {
        callGranted = callPermissionGranted(context)
        account.refreshLock()
        onPauseOrDispose { }
    }
    if (!accountState.loaded) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    when {
        !accountState.hasAccount -> Shell("Detector de llamadas") { m ->
            RegistrationScreen(accountState, account::register, m)
        }
        accountState.onboardingPending -> Shell("Familia") { m ->
            FamilyScreen(caregiverState, caregiver, m, onboarding = true, onContinue = account::finishOnboarding)
        }
        !accountState.callPermissionAsked && !callGranted -> Shell("Permisos") { m ->
            CallPermissionScreen(onAllow = { callPermission.launch(CALL_PERMISSIONS) }, onSkip = account::markCallPermissionAsked, modifier = m)
        }
        else -> {
            var destination by rememberSaveable { mutableStateOf(Destination.LLAMADA) }
            val locked = !accountState.unlocked
            LaunchedEffect(destination) { account.refreshLock() }
            Shell(
                title = destination.label,
                onLock = if (destination.caregiverOnly && !locked) account::lock else null,
                bottomBar = {
                    ThumbIndexBar {
                        Destination.entries.forEachIndexed { index, d ->
                            if (index > 0) ThumbTabDivider()
                            ThumbTab(d.label, d.icon, selected = d == destination, locked = d.caregiverOnly && locked) { destination = d }
                        }
                    }
                },
            ) { m ->
                when {
                    destination == Destination.LLAMADA -> HomeScreen(homeState, home::onEvent, m)
                    locked -> UnlockScreen(accountState, account::unlock, m)
                    destination == Destination.HISTORIAL -> HistoryScreen(historyState, history, m)
                    destination == Destination.FAMILIA -> FamilyScreen(caregiverState, caregiver, m)
                    else -> SettingsScreen(
                        caregiver = caregiverState, caregiverVm = caregiver,
                        account = accountState, onChangePassword = account::changePassword, onLogout = account::lock,
                        home = homeState, onHomeEvent = home::onEvent,
                        callPermissionGranted = callGranted,
                        onRequestCallPermission = { callPermission.launch(CALL_PERMISSIONS) },
                        modifier = m,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Shell(
    title: String,
    onLock: (() -> Unit)? = null,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(title.uppercase(), style = MaterialTheme.typography.headlineMedium) },
                    actions = {
                        if (onLock != null) IconButton(onClick = onLock) {
                            Icon(Icons.Outlined.Lock, contentDescription = "Bloquear área del familiar")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        actionIconContentColor = MaterialTheme.colorScheme.onBackground),
                    expandedHeight = 56.dp,
                )
                Hairline(Modifier.height(1.dp))
            }
        },
        bottomBar = bottomBar,
    ) { padding -> content(Modifier.padding(padding)) }
}
