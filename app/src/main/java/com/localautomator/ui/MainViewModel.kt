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
import com.localautomator.tts.TtsManager
import com.localautomator.tts.TtsModel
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
    val goalInput: String = "",
    val logs: List<String> = listOf("Ready. Enable Accessibility Service, optionally load a .task model, and enter or speak a command."),
    val musicFolderUri: Uri? = null,
    val musicFolderName: String? = null,
    val musicFileCount: Int = 0,
    val isTaggingMusic: Boolean = false,
    val musicLogs: List<String> = listOf("Pick a music folder to scan .mp3, .m4a, .ogg, and .opus files (.flac files are untouched)."),
    val activeTtsModel: TtsModel = TtsModel.CHOTU_TTS,
    val isChotuImported: Boolean = false,
    val isParadeeImported: Boolean = false,
    val voiceNotificationsEnabled: Boolean = true,
    val ttsStatus: String = ""
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val llmEngine = LocalLlmEngine(application)
    private val executor = ActionExecutor(application)
    private val musicTagger = MusicTagger(application, llmEngine)
    private val ttsManager = TtsManager(application)
    private val prefs = application.getSharedPreferences("automaton_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(
        UiState(
            activeTtsModel = ttsManager.activeModel,
            isChotuImported = ttsManager.isOnnxModelImported(TtsModel.CHOTU_TTS),
            isParadeeImported = ttsManager.isOnnxModelImported(TtsModel.PARADEE),
            voiceNotificationsEnabled = ttsManager.voiceNotificationsEnabled,
            ttsStatus = buildTtsStatus(ttsManager.activeModel)
        )
    )
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    val isAccessibilityConnected: StateFlow<Boolean> = AutomationAccessibilityService.isConnected

    private var runJob: Job? = null
    private var musicJob: Job? = null

    init {
        restoreSavedMusicFolder()
    }

    private fun buildTtsStatus(model: TtsModel): String {
        return when {
            model == TtsModel.SYSTEM -> "Active: Android System TTS"
            ttsManager.isOnnxModelImported(model) -> "Active: ${model.displayName} (ONNX ready)"
            else -> "Active: ${model.displayName} (no .onnx imported — using System TTS fallback)"
        }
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

    fun updateGoalInput(text: String) {
        _uiState.update { it.copy(goalInput = text) }
    }

    fun onVoiceCommandRecognized(spokenText: String) {
        val clean = spokenText.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(goalInput = clean) }

        val lower = clean.lowercase()
        if (lower.contains("tag music") || lower.contains("tag my music") || lower.contains("music metadata")) {
            if (_uiState.value.musicFolderUri != null) {
                ttsManager.speak("Starting music tagging.")
                startMusicTagging()
            } else {
                ttsManager.speak("Please pick a music folder first.")
                appendLog("Voice command: '$clean' — pick a music folder in the Music Tagger tab first.")
            }
            return
        }
        runAutomation(clean, speakReply = true)
    }

    fun setVoiceNotifications(enabled: Boolean) {
        ttsManager.setVoiceNotifications(enabled)
        _uiState.update { it.copy(voiceNotificationsEnabled = enabled) }
        if (enabled) {
            ttsManager.speak("Voice notifications enabled.")
        }
    }

    fun switchTtsModel(model: TtsModel) {
        viewModelScope.launch {
            val status = ttsManager.switchModel(model)
            _uiState.update {
                it.copy(
                    activeTtsModel = model,
                    ttsStatus = status
                )
            }
        }
    }

    fun importTtsOnnxModel(uri: Uri) {
        val targetModel = _uiState.value.activeTtsModel
        if (targetModel == TtsModel.SYSTEM) return

        viewModelScope.launch {
            _uiState.update { it.copy(ttsStatus = "Importing ${targetModel.displayName}...") }
            val result = ttsManager.importOnnxModel(targetModel, uri)
            result.onSuccess { msg ->
                _uiState.update {
                    it.copy(
                        isChotuImported = ttsManager.isOnnxModelImported(TtsModel.CHOTU_TTS),
                        isParadeeImported = ttsManager.isOnnxModelImported(TtsModel.PARADEE),
                        ttsStatus = msg
                    )
                }
                ttsManager.speak("Voice model loaded.")
            }.onFailure { err ->
                _uiState.update { it.copy(ttsStatus = "Import failed: ${err.message}") }
            }
        }
    }

    fun testTtsVoice() {
        ttsManager.speak("Hello! Automaton voice engine is ready.")
    }

    fun loadModel(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingModel = true) }
            appendLog("Importing model file...")
            val result = llmEngine.loadModelFromUri(uri)
            result.onSuccess { name ->
                _uiState.update { it.copy(modelName = name, isLoadingModel = false) }
                appendLog("Loaded local LLM: $name")
                ttsManager.notify("Loaded local language model.")
            }.onFailure { err ->
                _uiState.update { it.copy(isLoadingModel = false) }
                appendLog("Failed to load model: ${err.message}")
                ttsManager.notify("Failed to load language model.")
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
            appendMusicLog("\nStarting metadata lookup (iTunes / Deezer / MusicBrainz / Audius)...")
            val (updated, failed) = musicTagger.tagFolder(folderUri) { msg ->
                appendMusicLog(msg)
            }
            appendMusicLog("Done! Updated/Skipped: $updated, Unmatched: $failed")
            _uiState.update { it.copy(isTaggingMusic = false) }
            ttsManager.notify("Music tagging complete. $updated processed, $failed unmatched.")
        }
    }

    fun stopMusicTagging() {
        musicJob?.cancel()
        musicJob = null
        _uiState.update { it.copy(isTaggingMusic = false) }
        appendMusicLog("Music tagging stopped.")
    }

    fun runAutomation(goal: String = _uiState.value.goalInput, speakReply: Boolean = false) {
        val trimmed = goal.trim()
        if (trimmed.isEmpty() || _uiState.value.isRunning) return

        runJob?.cancel()
        runJob = viewModelScope.launch {
            _uiState.update { it.copy(isRunning = true) }
            appendLog("\n> Goal: $trimmed")

            val maxSteps = if (llmEngine.isModelLoaded) 6 else 1
            val history = mutableListOf<String>()
            var lastMessage = "Automation finished."

            for (step in 1..maxSteps) {
                val screenSummary = AutomationAccessibilityService.instance?.getScreenSummary()
                    ?: "(Accessibility service disabled)"

                val (raw, action) = llmEngine.decideNextAction(trimmed, screenSummary, history)
                appendLog("Step $step model: ${raw.take(140)}")

                val (ok, resultMsg) = executor.execute(action)
                appendLog("Step $step exec: $resultMsg")
                lastMessage = resultMsg
                history.add("${action::class.simpleName}($ok): $resultMsg")

                if (action is AutomationAction.Done || action is AutomationAction.Error) {
                    break
                }
                delay(900)
            }

            _uiState.update { it.copy(isRunning = false) }
            if (speakReply) {
                ttsManager.speak(lastMessage)
            } else {
                ttsManager.notify(lastMessage)
            }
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
        ttsManager.close()
    }

    companion object {
        private const val KEY_MUSIC_FOLDER_URI = "music_folder_uri"
    }
}
