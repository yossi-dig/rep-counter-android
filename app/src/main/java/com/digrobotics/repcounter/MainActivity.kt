package com.digrobotics.repcounter

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.digrobotics.repcounter.ui.RepCounterScreen
import com.digrobotics.repcounter.ui.PermissionPrompt

class MainActivity : ComponentActivity() {

    private val viewModel: RepCounterViewModel by viewModels()

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> viewModel.onPermissionResult(granted) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Color(0xFF0A0A0A),
                surface = Color(0xFF161616),
                primary = Color(0xFF1D9E75),
                onBackground = Color(0xFFEFEFEF),
                onSurface = Color(0xFFEFEFEF),
            )) {
                val state by viewModel.ui.collectAsStateWithLifecycle()
                Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0A))) {
                    if (!state.hasPermission) {
                        PermissionPrompt(onRequest = {
                            requestPermission.launch(Manifest.permission.RECORD_AUDIO)
                        })
                    } else {
                        RepCounterScreen(
                            state = state,
                            onReset = viewModel::resetCount,
                            onProfileChange = viewModel::updateProfile,
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (viewModel.ui.value.hasPermission) viewModel.start()
    }

    override fun onStop() {
        super.onStop()
        viewModel.stop()
    }
}
