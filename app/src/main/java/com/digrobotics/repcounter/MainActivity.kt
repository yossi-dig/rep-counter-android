package com.digrobotics.repcounter

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.digrobotics.repcounter.ui.PermissionPrompt
import com.digrobotics.repcounter.ui.RepCounterScreen
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: RepCounterViewModel by viewModels()

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> viewModel.onPermissionResult(granted) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Listen for share-recording events from the viewmodel
        lifecycleScope.launch {
            viewModel.shareEvents.collectLatest { file -> shareFile(file) }
        }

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
                            onSaveRecording = { viewModel.saveRecording(andShare = true) },
                            onClearSaveStatus = viewModel::clearSaveStatus,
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

    private fun shareFile(file: File) {
        val uri = FileProvider.getUriForFile(
            this, "${packageName}.fileprovider", file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Rep Counter recording")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share recording"))
    }
}
