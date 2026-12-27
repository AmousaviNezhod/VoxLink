package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.example.ui.screens.CreateRoomScreen
import com.example.ui.screens.JoinRoomScreen
import com.example.ui.screens.MainScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VoiceRoomScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.VoxBackground
import com.example.viewmodel.AppScreen
import com.example.viewmodel.VoxViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: VoxViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.example.core.VoxDiscoveryAppContext.appContext = applicationContext
        setContent {
            MyApplicationTheme {
                VoxApp(viewModel = viewModel)
            }
        }
    }

}

@Composable
fun VoxApp(viewModel: VoxViewModel) {
    if (!AccessGate(viewModel)) return
    val currentScreen by viewModel.currentScreen.collectAsState()
    val snackbarMessage by viewModel.snackbarMessage.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.clearSnackbar()
        }
    }

    // Back handling based on current screen
    BackHandler(enabled = currentScreen != AppScreen.MAIN) {
        when (currentScreen) {
            AppScreen.CREATE_ROOM -> viewModel.navigateTo(AppScreen.MAIN)
            AppScreen.JOIN_ROOM -> viewModel.navigateTo(AppScreen.MAIN)
            AppScreen.SETTINGS -> {
                if (viewModel.currentRoom.value != null) {
                    viewModel.navigateTo(AppScreen.VOICE_ROOM)
                } else {
                    viewModel.navigateTo(AppScreen.MAIN)
                }
            }
            AppScreen.VOICE_ROOM -> {
                // Never disconnect a live conversation without confirmation.
                viewModel.requestExitRoomConfirmation()
            }
            AppScreen.MAIN -> Unit
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Ink,
        contentWindowInsets = WindowInsets.systemBars,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        AnimatedContent(
            targetState = currentScreen,
            transitionSpec = {
                (androidx.compose.animation.scaleIn(initialScale = .94f) + fadeIn()) togetherWith
                        (androidx.compose.animation.scaleOut(targetScale = 1.04f) + fadeOut())
            },
            modifier = Modifier.padding(innerPadding),
            label = "screen_transition"
        ) { screen ->
            RadioScreen(viewModel, screen)
        }
    }
}
