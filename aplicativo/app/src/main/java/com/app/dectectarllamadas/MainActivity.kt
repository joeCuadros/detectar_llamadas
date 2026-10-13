package com.app.dectectarllamadas

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.app.dectectarllamadas.ui.AppRoot
import com.app.dectectarllamadas.ui.screen.account.AccountViewModel
import com.app.dectectarllamadas.ui.screen.family.CaregiverViewModel
import com.app.dectectarllamadas.ui.screen.history.HistoryViewModel
import com.app.dectectarllamadas.ui.screen.home.HomeFraudLight
import com.app.dectectarllamadas.ui.screen.home.HomeViewModel
import com.app.dectectarllamadas.ui.theme.DectectarLlamadasTheme

class MainActivity : ComponentActivity() {
    private val home: HomeViewModel by viewModels()
    private val account: AccountViewModel by viewModels()
    private val caregiver: CaregiverViewModel by viewModels()
    private val history: HistoryViewModel by viewModels()
    /** DEBUG-only forced scheme (`--es debug_theme light|dark`); null follows the system. */
    private var debugDark by mutableStateOf<Boolean?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyDebugPreview(intent)
        setContent {
            val dark = debugDark ?: isSystemInDarkTheme()
            // System bar icons follow the app scheme (ink icons on paper, paper icons on the negative).
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            DectectarLlamadasTheme(darkTheme = dark) {
                AppRoot(home, account, caregiver, history)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyDebugPreview(intent)
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app relocks Familia and Ajustes (rotation does not count).
        if (!isChangingConfigurations) {
            AppContainer.get(this).caregiverLock.onAppBackgrounded()
            account.refreshLock()
        }
    }

    /**
     * DEBUG builds only: `adb shell am start -n <pkg>/.MainActivity --es debug_light RED
     * [--es debug_alert SENT|FAILED] [--es debug_caller 987654321]` previews a call state.
     */
    private fun applyDebugPreview(intent: Intent?) {
        if (!BuildConfig.DEBUG || intent == null) return
        when (intent.getStringExtra("debug_theme")) { "light" -> debugDark = false; "dark" -> debugDark = true }
        val light = intent.getStringExtra("debug_light")?.let { name -> HomeFraudLight.entries.firstOrNull { it.name == name } }
            ?: return
        home.applyDebugPreview(light, intent.getStringExtra("debug_alert"), intent.getStringExtra("debug_caller"))
    }
}
