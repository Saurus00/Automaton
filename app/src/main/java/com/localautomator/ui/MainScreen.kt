package com.localautomator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.localautomator.llm.LlmMode
import com.localautomator.tts.TtsModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    uiState: UiState,
    isAccessibilityConnected: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onToggleHandsFree: (Boolean) -> Unit,
    onSwitchLlmMode: (LlmMode) -> Unit,
    onUpdateApiConfig: (String, String, String) -> Unit,
    onPickModel: () -> Unit,
    onGoalChange: (String) -> Unit,
    onRunGoal: () -> Unit,
    onVoiceCommand: () -> Unit,
    onStopAutomation: () -> Unit,
    onPickMusicFolder: () -> Unit,
    onStartMusicTagging: () -> Unit,
    onStopMusicTagging: () -> Unit,
    onToggleVoiceNotifications: (Boolean) -> Unit,
    onSwitchTtsModel: (TtsModel) -> Unit,
    onDownloadTtsOnnx: () -> Unit,
    onImportTtsOnnx: () -> Unit,
    onTestTtsVoice: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Agent", "Music", "Voice")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Automaton") },
                actions = {
                    FilterChip(
                        selected = uiState.isHandsFreeEnabled,
                        onClick = { onToggleHandsFree(!uiState.isHandsFreeEnabled) },
                        label = {
                            Text(if (uiState.isHandsFreeEnabled) "Hands-Free ON" else "Hands-Free")
                        },
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(title) }
                    )
                }
            }

            when (selectedTab) {
                0 -> DeviceAgentTab(
                    uiState = uiState,
                    isAccessibilityConnected = isAccessibilityConnected,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onSwitchLlmMode = onSwitchLlmMode,
                    onUpdateApiConfig = onUpdateApiConfig,
                    onPickModel = onPickModel,
                    onGoalChange = onGoalChange,
                    onRunGoal = onRunGoal,
                    onVoiceCommand = onVoiceCommand,
                    onStop = onStopAutomation
                )
                1 -> MusicTaggerTab(
                    uiState = uiState,
                    onPickMusicFolder = onPickMusicFolder,
                    onStartTagging = onStartMusicTagging,
                    onStopTagging = onStopMusicTagging
                )
                else -> VoiceTtsTab(
                    uiState = uiState,
                    onToggleVoiceNotifications = onToggleVoiceNotifications,
                    onSwitchTtsModel = onSwitchTtsModel,
                    onDownloadTtsOnnx = onDownloadTtsOnnx,
                    onImportTtsOnnx = onImportTtsOnnx,
                    onTestTtsVoice = onTestTtsVoice
                )
            }
        }
    }
}

@Composable
private fun DeviceAgentTab(
    uiState: UiState,
    isAccessibilityConnected: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onSwitchLlmMode: (LlmMode) -> Unit,
    onUpdateApiConfig: (String, String, String) -> Unit,
    onPickModel: () -> Unit,
    onGoalChange: (String) -> Unit,
    onRunGoal: () -> Unit,
    onVoiceCommand: () -> Unit,
    onStop: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        StatusCard(
            title = "Accessibility Control",
            status = if (isAccessibilityConnected) "Connected" else "Disabled (Required for taps/typing)",
            isOk = isAccessibilityConnected,
            actionLabel = if (isAccessibilityConnected) "Settings" else "Enable",
            onAction = onOpenAccessibilitySettings
        )

        // Choose active LLM engine: Local vs Cloud API
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LlmMode.entries.forEach { mode ->
                FilterChip(
                    selected = uiState.llmMode == mode,
                    onClick = { onSwitchLlmMode(mode) },
                    label = { Text(mode.displayName) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (uiState.llmMode == LlmMode.LOCAL) {
            StatusCard(
                title = "Local LLM (.task / .bin)",
                status = when {
                    uiState.isLoadingModel -> "Loading model..."
                    uiState.modelName != null -> "Loaded: ${uiState.modelName}"
                    else -> "None loaded (using basic fallback commands)"
                },
                isOk = uiState.modelName != null,
                actionLabel = if (uiState.isLoadingModel) "Loading..." else "Pick Model",
                enabled = !uiState.isLoadingModel,
                onAction = onPickModel
            )
        } else {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = uiState.apiUrl,
                        onValueChange = { onUpdateApiConfig(it, uiState.apiKey, uiState.apiModel) },
                        label = { Text("API URL (OpenAI-compatible)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = uiState.apiModel,
                            onValueChange = { onUpdateApiConfig(uiState.apiUrl, uiState.apiKey, it) },
                            label = { Text("Model") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = uiState.apiKey,
                            onValueChange = { onUpdateApiConfig(uiState.apiUrl, it, uiState.apiModel) },
                            label = { Text("API Key") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = uiState.goalInput,
            onValueChange = onGoalChange,
            label = { Text("Automation goal or question (or tap Mic)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = false,
            maxLines = 2
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onRunGoal,
                enabled = !uiState.isRunning && uiState.goalInput.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text(if (uiState.isRunning) "Running..." else "Run")
            }

            OutlinedButton(
                onClick = onVoiceCommand,
                enabled = !uiState.isRunning
            ) {
                Text("Mic")
            }

            if (uiState.isRunning) {
                OutlinedButton(onClick = onStop) {
                    Text("Stop")
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))
        Text("Execution Log", style = MaterialTheme.typography.titleSmall)
        LogBox(logs = uiState.logs, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun MusicTaggerTab(
    uiState: UiState,
    onPickMusicFolder: () -> Unit,
    onStartTagging: () -> Unit,
    onStopTagging: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StatusCard(
            title = "Music Folder (Scoped Access)",
            status = if (uiState.musicFolderName != null) {
                "${uiState.musicFolderName} — ${uiState.musicFileCount} audio files"
            } else {
                "No folder selected (app only accesses the folder you pick)"
            },
            isOk = uiState.musicFolderUri != null,
            actionLabel = "Pick Folder",
            enabled = !uiState.isTaggingMusic,
            onAction = onPickMusicFolder
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onStartTagging,
                enabled = !uiState.isTaggingMusic && uiState.musicFolderUri != null && uiState.musicFileCount > 0,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (uiState.isTaggingMusic) "Tagging..." else "Fetch & Apply Metadata")
            }

            if (uiState.isTaggingMusic) {
                OutlinedButton(onClick = onStopTagging) {
                    Text("Stop")
                }
            }
        }

        Text(
            text = "Supports .mp3, .m4a, .ogg, and .opus via iTunes, Deezer, MusicBrainz & Audius (skips .flac and songs with covers).",
            style = MaterialTheme.typography.bodySmall
        )

        Text("Tagging Log", style = MaterialTheme.typography.titleSmall)
        LogBox(logs = uiState.musicLogs, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun VoiceTtsTab(
    uiState: UiState,
    onToggleVoiceNotifications: (Boolean) -> Unit,
    onSwitchTtsModel: (TtsModel) -> Unit,
    onDownloadTtsOnnx: () -> Unit,
    onImportTtsOnnx: () -> Unit,
    onTestTtsVoice: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Voice Notifications", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = if (uiState.voiceNotificationsEnabled) {
                            "Speak status updates when tasks finish"
                        } else {
                            "Muted (only speaks when you use Mic or Test)"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(
                    checked = uiState.voiceNotificationsEnabled,
                    onCheckedChange = onToggleVoiceNotifications
                )
            }
        }

        Text("TTS Model", style = MaterialTheme.typography.titleSmall)

        TtsModel.entries.forEach { model ->
            val imported = when (model) {
                TtsModel.CHOTU_TTS -> uiState.isChotuImported
                TtsModel.PARADEE -> uiState.isParadeeImported
                TtsModel.SYSTEM -> true
            }
            val subtitle = when {
                model == TtsModel.SYSTEM -> "Built-in Android speech engine"
                imported -> "ONNX file ready"
                else -> "Not downloaded yet (tap Download or Pick .onnx)"
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { onSwitchTtsModel(model) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = uiState.activeTtsModel == model,
                        onClick = { onSwitchTtsModel(model) }
                    )
                    Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(model.displayName, style = MaterialTheme.typography.titleSmall)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (uiState.activeTtsModel != TtsModel.SYSTEM) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onDownloadTtsOnnx,
                    enabled = !uiState.isDownloadingTts,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (uiState.isDownloadingTts) "Downloading..." else "Download Model")
                }

                OutlinedButton(
                    onClick = onImportTtsOnnx,
                    enabled = !uiState.isDownloadingTts,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Pick .onnx")
                }
            }
        }

        OutlinedButton(
            onClick = onTestTtsVoice,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Test Voice")
        }

        if (uiState.ttsStatus.isNotBlank()) {
            Text(
                text = uiState.ttsStatus,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun LogBox(logs: List<String>, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(logs) { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun StatusCard(
    title: String,
    status: String,
    isOk: Boolean,
    actionLabel: String,
    enabled: Boolean = true,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isOk) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = onAction, enabled = enabled) {
                Text(actionLabel)
            }
        }
    }
}
