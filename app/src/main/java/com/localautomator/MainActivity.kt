package com.localautomator

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.core.content.ContextCompat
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

                val audioPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        vm.setHandsFreeEnabled(true)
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
                            vm.onVoiceCommandRecognized(spoken, fromHandsFree = false)
                        }
                    }
                }

                MainScreen(
                    uiState = uiState,
                    isAccessibilityConnected = isAccessibilityConnected,
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onToggleHandsFree = { enable ->
                        if (enable) {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) {
                                vm.setHandsFreeEnabled(true)
                            } else {
                                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        } else {
                            vm.setHandsFreeEnabled(false)
                        }
                    },
                    onSwitchLlmMode = vm::setLlmMode,
                    onUpdateApiConfig = vm::updateApiConfig,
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
                    onDownloadTtsOnnx = vm::downloadActiveTtsModel,
                    onImportTtsOnnx = {
                        ttsOnnxPicker.launch(arrayOf("*/*"))
                    },
                    onTestTtsVoice = vm::testTtsVoice
                )
            }
        }
    }
}
