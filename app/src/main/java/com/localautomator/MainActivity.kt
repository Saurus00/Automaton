package com.localautomator

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.localautomator.ui.MainScreen
import com.localautomator.ui.MainViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val vm: MainViewModel = viewModel()
                val uiState by vm.uiState.collectAsState()
                val isAccessibilityConnected by vm.isAccessibilityConnected.collectAsState()

                val modelPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        vm.loadModel(uri)
                    }
                }

                val folderPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree()
                ) { uri ->
                    if (uri != null) {
                        vm.selectMusicFolder(uri)
                    }
                }

                MainScreen(
                    uiState = uiState,
                    isAccessibilityConnected = isAccessibilityConnected,
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onPickModel = {
                        modelPicker.launch(arrayOf("*/*"))
                    },
                    onRunGoal = vm::runAutomation,
                    onStopAutomation = vm::stopAutomation,
                    onPickMusicFolder = {
                        folderPicker.launch(null)
                    },
                    onStartMusicTagging = vm::startMusicTagging,
                    onStopMusicTagging = vm::stopMusicTagging
                )
            }
        }
    }
}
