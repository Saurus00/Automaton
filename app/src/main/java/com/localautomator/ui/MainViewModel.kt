package com.localautomator.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.localautomator.automation.ActionExecutor
import com.localautomator.automation.AutomationAccessibilityService
import com.localautomator.llm.LocalLlmEngine
import com.localautomator.model.AutomationAction
import com.localautomator.music.MusicTagger
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val modelName: String? = null,
    val isLoadingModel: Boolean = false,
    val isRunning: Boolean = false,
    val logs: List<String> = listOf("Ready. Enable Accessibility Service, optionally load a .task model, and enter a command."),
    val musicFolderUri: Uri? = null,
    val musicFolderName: String? = null,
    val musicFileCount: Int = 0,
    val isTaggingMusic: Boolean = false,
    val musicLogs: List<String> = listOf("Pick a music folder to scan .mp3, .m4a, .ogg, and .opus files (.flac files are untouched).")
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val llmEngine = LocalLlmEngine(application)
    private val executor = ActionExecutor(application)
    private val musicTagger = MusicTagger(application, llmEngine)
    private val prefs = application.getSharedPreferences("automaton_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    val isAccessibilityConnected: StateFlow<Boolean> = AutomationAccessibilityService.isConnected

    private var runJob: Job? = null
    private var musicJob: Job? = null

    init {
        restoreSavedMusicFolder()
    }

    private fun restoreSavedMusicFolder() {
        val savedUriStr = prefs.getString(KEY_MUSIC_FOLDER_URI, null) ?: return
        val uri = runCatching { Uri.parse(savedUriStr) }.getOrNull() ?: return
        val hasPermission = getApplication<Application>().contentResolver.persistedUriPermissions
            .any { it.uri == uri && it.isReadPermission && it.isWritePermission }
        if (!hasPermission) return

        val folder = DocumentFile.fromTreeUri(getApplication(), uri)
        if (folder == null || !folder.exists()) return

        val folderName = folder.name ?: "Selected Folder"
        val files = musicTagger.listAudioFiles(uri)
        _uiState.update {
            it.copy(
                musicFolderUri = uri,
                musicFolderName = folderName,
                musicFileCount = files.size
            )
        }
        appendMusicLog("Restored folder '$folderName' (${files.size} audio files found).")
    }

    fun loadModel(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingModel = true) }
            appendLog("Importing model file...")
            val result = llmEngine.loadModelFromUri(uri)
            result.onSuccess { name ->
                _uiState.update { it.copy(modelName = name, isLoadingModel = false) }
                appendLog("Loaded local LLM: $name")
            }.onFailure { err ->
                _uiState.update { it.copy(isLoadingModel = false) }
                appendLog("Failed to load model: ${err.message}")
            }
        }
    }

    fun selectMusicFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags)
        }
        prefs.edit().putString(KEY_MUSIC_FOLDER_URI, uri.toString()).apply()
        val folderName = DocumentFile.fromTreeUri(getApplication(), uri)?.name ?: "Selected Folder"
        val files = musicTagger.listAudioFiles(uri)
        _uiState.update {
            it.copy(
                musicFolderUri = uri,
                musicFolderName = folderName,
                musicFileCount = files.size
            )
        }
        appendMusicLog("Selected folder '$folderName' (${files.size} audio files found).")
    }

    fun startMusicTagging() {
        val folderUri = _uiState.value.musicFolderUri ?: return
        if (_uiState.value.isTaggingMusic) return

        musicJob?.cancel()
        musicJob = viewModelScope.launch {
            _uiState.update { it.copy(isTaggingMusic = true) }
            appendMusicLog("\nStarting metadata lookup (iTunes / Deezer / MusicBrainz)...")
            val (updated, failed) = musicTagger.tagFolder(folderUri) { msg ->
                appendMusicLog(msg)
            }
            appendMusicLog("Done! Updated: $updated, Skipped/Failed: $failed")
            _uiState.update { it.copy(isTaggingMusic = false) }
        }
    }

    fun stopMusicTagging() {
        musicJob?.cancel()
        musicJob = null
        _uiState.update { it.copy(isTaggingMusic = false) }
        appendMusicLog("Music tagging stopped.")
    }

    fun runAutomation(goal: String) {
        val trimmed = goal.trim()
        if (trimmed.isEmpty() || _uiState.value.isRunning) return

        runJob?.cancel()
        runJob = viewModelScope.launch {
            _uiState.update { it.copy(isRunning = true) }
            appendLog("\n> Goal: $trimmed")

            val maxSteps = if (llmEngine.isModelLoaded) 6 else 1
            val history = mutableListOf<String>()

            for (step in 1..maxSteps) {
                val screenSummary = AutomationAccessibilityService.instance?.getScreenSummary()
                    ?: "(Accessibility service disabled)"

                val (raw, action) = llmEngine.decideNextAction(trimmed, screenSummary, history)
                appendLog("Step $step model: ${raw.take(140)}")

                val (ok, resultMsg) = executor.execute(action)
                appendLog("Step $step exec: $resultMsg")
                history.add("${action::class.simpleName}($ok): $resultMsg")

                if (action is AutomationAction.Done || action is AutomationAction.Error) {
                    break
                }
                delay(900)
            }

            _uiState.update { it.copy(isRunning = false) }
        }
    }

    fun stopAutomation() {
        runJob?.cancel()
        runJob = null
        _uiState.update { it.copy(isRunning = false) }
        appendLog("Stopped by user.")
    }

    private fun appendLog(line: String) {
        _uiState.update { state ->
            state.copy(logs = (state.logs + line).takeLast(80))
        }
    }

    private fun appendMusicLog(line: String) {
        _uiState.update { state ->
            state.copy(musicLogs = (state.musicLogs + line).takeLast(120))
        }
    }

    override fun onCleared() {
        super.onCleared()
        llmEngine.close()
    }

    companion object {
        private const val KEY_MUSIC_FOLDER_URI = "music_folder_uri"
    }
}
