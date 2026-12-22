package com.localautomator

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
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
import java.util.Locale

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

                val ttsOnnxPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        vm.importTtsOnnxModel(uri)
                    }
                }

                val voiceInputLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        val spoken = result.data
                            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                            ?.firstOrNull()
                        if (!spoken.isNullOrBlank()) {
                            vm.onVoiceCommandRecognized(spoken)
                        }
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
                    onGoalChange = vm::updateGoalInput,
                    onRunGoal = { vm.runAutomation() },
                    onVoiceCommand = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                            )
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toString())
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a command for Automaton")
                        }
                        runCatching { voiceInputLauncher.launch(intent) }
                    },
                    onStopAutomation = vm::stopAutomation,
                    onPickMusicFolder = {
                        folderPicker.launch(null)
                    },
                    onStartMusicTagging = vm::startMusicTagging,
                    onStopMusicTagging = vm::stopMusicTagging,
                    onToggleVoiceNotifications = vm::setVoiceNotifications,
                    onSwitchTtsModel = vm::switchTtsModel,
                    onImportTtsOnnx = {
                        ttsOnnxPicker.launch(arrayOf("*/*"))
                    },
                    onTestTtsVoice = vm::testTtsVoice
                )
            }
        }
    }
}
