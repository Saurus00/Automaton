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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    uiState: UiState,
    isAccessibilityConnected: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onPickModel: () -> Unit,
    onRunGoal: (String) -> Unit,
    onStopAutomation: () -> Unit,
    onPickMusicFolder: () -> Unit,
    onStartMusicTagging: () -> Unit,
    onStopMusicTagging: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Device Agent", "Music Tagger")

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Local LLM Automator") })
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

            if (selectedTab == 0) {
                DeviceAgentTab(
                    uiState = uiState,
                    isAccessibilityConnected = isAccessibilityConnected,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onPickModel = onPickModel,
                    onRunGoal = onRunGoal,
                    onStop = onStopAutomation
                )
            } else {
                MusicTaggerTab(
                    uiState = uiState,
                    onPickMusicFolder = onPickMusicFolder,
                    onStartTagging = onStartMusicTagging,
                    onStopTagging = onStopMusicTagging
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
    onPickModel: () -> Unit,
    onRunGoal: (String) -> Unit,
    onStop: () -> Unit
) {
    var goalText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StatusCard(
            title = "Accessibility Control",
            status = if (isAccessibilityConnected) "Connected" else "Disabled (Required for taps/typing)",
            isOk = isAccessibilityConnected,
            actionLabel = if (isAccessibilityConnected) "Settings" else "Enable",
            onAction = onOpenAccessibilitySettings
        )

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

        OutlinedTextField(
            value = goalText,
            onValueChange = { goalText = it },
            label = { Text("Automation goal (e.g. 'open Settings')") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = false,
            maxLines = 3
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onRunGoal(goalText) },
                enabled = !uiState.isRunning && goalText.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text(if (uiState.isRunning) "Running..." else "Run Automation")
            }

            if (uiState.isRunning) {
                OutlinedButton(onClick = onStop) {
                    Text("Stop")
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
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
            text = "Supports .mp3, .m4a, .ogg, and .opus (skips .flac and preserves existing tags).",
            style = MaterialTheme.typography.bodySmall
        )

        Text("Tagging Log", style = MaterialTheme.typography.titleSmall)
        LogBox(logs = uiState.musicLogs, modifier = Modifier.weight(1f))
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
