package com.app.dectectarllamadas

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.app.dectectarllamadas.ui.screen.home.HomeScreen
import com.app.dectectarllamadas.ui.screen.home.HomeViewModel
import com.app.dectectarllamadas.ui.theme.DectectarLlamadasTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DectectarLlamadasTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    val viewModel: HomeViewModel = viewModel()
                    val state by viewModel.state.collectAsState()

                    HomeScreen(
                        state = state,
                        onEvent = viewModel::onEvent,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}