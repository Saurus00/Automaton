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
import com.localautomator.llm.ApiLlmClient
import com.localautomator.llm.LlmMode
import com.localautomator.llm.LocalLlmEngine
import com.localautomator.model.AutomationAction
import com.localautomator.music.MusicTagger
import com.localautomator.tts.TtsManager
import com.localautomator.tts.TtsModel
import com.localautomator.voice.HandsFreeVoiceManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val llmMode: LlmMode = LlmMode.LOCAL,
    val modelName: String? = null,
    val isLoadingModel: Boolean = false,
    val apiUrl: String = "https://api.openai.com/v1/chat/completions",
    val apiKey: String = "",
    val apiModel: String = "gpt-4o-mini",
    val isRunning: Boolean = false,
    val goalInput: String = "",
    val logs: List<String> = listOf("Ready. Choose Local LLM or Cloud API, or turn on Hands-Free mode."),
    val musicFolderUri: Uri? = null,
    val musicFolderName: String? = null,
    val musicFileCount: Int = 0,
    val isTaggingMusic: Boolean = false,
    val musicLogs: List<String> = listOf("Pick a music folder to scan .mp3, .m4a, .ogg, and .opus files (.flac files are untouched)."),
    val activeTtsModel: TtsModel = TtsModel.CHOTU_TTS,
    val isChotuImported: Boolean = false,
    val isParadeeImported: Boolean = false,
    val isDownloadingTts: Boolean = false,
    val voiceNotificationsEnabled: Boolean = true,
    val ttsStatus: String = "",
    val isHandsFreeEnabled: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("automaton_prefs", Context.MODE_PRIVATE)
    private val llmEngine = LocalLlmEngine(application)
    private val executor = ActionExecutor(application)
    private val musicTagger = MusicTagger(application, llmEngine)

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val ttsManager = TtsManager(application) { status ->
        _uiState.update { it.copy(ttsStatus = status) }
    }

    private val handsFreeManager = HandsFreeVoiceManager(
        context = application,
        onResult = { spoken -> onVoiceCommandRecognized(spoken, fromHandsFree = true) },
        onStatus = { status -> appendLog(status) }
    )

    val isAccessibilityConnected: StateFlow<Boolean> = AutomationAccessibilityService.isConnected

    private var runJob: Job? = null
    private var musicJob: Job? = null

    init {
        val savedMode = LlmMode.entries.firstOrNull {
            it.id == prefs.getString(KEY_LLM_MODE, LlmMode.LOCAL.id)
        } ?: LlmMode.LOCAL

        _uiState.update {
            it.copy(
                llmMode = savedMode,
                apiUrl = prefs.getString(KEY_API_URL, "https://api.openai.com/v1/chat/completions")
                    ?: "https://api.openai.com/v1/chat/completions",
                apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
                apiModel = prefs.getString(KEY_API_MODEL, "gpt-4o-mini") ?: "gpt-4o-mini",
                activeTtsModel = ttsManager.activeModel,
                isChotuImported = ttsManager.isOnnxModelImported(TtsModel.CHOTU_TTS),
                isParadeeImported = ttsManager.isOnnxModelImported(TtsModel.PARADEE),
                voiceNotificationsEnabled = ttsManager.voiceNotificationsEnabled,
                ttsStatus = buildTtsStatus(ttsManager.activeModel)
            )
        }
        restoreSavedMusicFolder()
    }

    private fun buildTtsStatus(model: TtsModel): String {
        return when {
            model == TtsModel.SYSTEM -> "Active: Android System TTS"
            ttsManager.isOnnxModelImported(model) -> "Active: ${model.displayName} (ONNX ready)"
            else -> "Active: ${model.displayName} (no .onnx yet — tap Download or Pick .onnx)"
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

    fun setLlmMode(mode: LlmMode) {
        prefs.edit().putString(KEY_LLM_MODE, mode.id).apply()
        _uiState.update { it.copy(llmMode = mode) }
        appendLog("Switched active LLM to ${mode.displayName}.")
    }

    fun updateApiConfig(url: String, key: String, model: String) {
        prefs.edit()
            .putString(KEY_API_URL, url)
            .putString(KEY_API_KEY, key)
            .putString(KEY_API_MODEL, model)
            .apply()
        _uiState.update { it.copy(apiUrl = url, apiKey = key, apiModel = model) }
    }

    fun setHandsFreeEnabled(enabled: Boolean) {
        _uiState.update { it.copy(isHandsFreeEnabled = enabled) }
        if (enabled) {
            handsFreeManager.start()
        } else {
            handsFreeManager.stop()
        }
    }

    fun updateGoalInput(text: String) {
        _uiState.update { it.copy(goalInput = text) }
    }

    fun onVoiceCommandRecognized(spokenText: String, fromHandsFree: Boolean = false) {
        val clean = spokenText.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(goalInput = clean) }

        val lower = clean.lowercase()
        if (lower.contains("stop hands free") || lower.contains("turn off hands free")) {
            setHandsFreeEnabled(false)
            ttsManager.speak("Hands-free mode turned off.")
            return
        }

        if (lower.contains("tag music") || lower.contains("tag my music") || lower.contains("music metadata")) {
            if (_uiState.value.musicFolderUri != null) {
                speakAndResumeHandsFree("Starting music tagging.", fromHandsFree)
                startMusicTagging()
            } else {
                speakAndResumeHandsFree("Please pick a music folder first.", fromHandsFree)
                appendLog("Voice command: '$clean' — pick a music folder in the Music tab first.")
            }
            return
        }
        runAutomation(clean, speakReply = true, resumeHandsFree = fromHandsFree)
    }

    private fun speakAndResumeHandsFree(text: String, resumeHandsFree: Boolean) {
        if (resumeHandsFree) {
            handsFreeManager.pauseForTts()
        }
        ttsManager.speak(text) {
            if (resumeHandsFree && _uiState.value.isHandsFreeEnabled) {
                handsFreeManager.resumeAfterTts()
            }
        }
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

    fun downloadActiveTtsModel() {
        val targetModel = _uiState.value.activeTtsModel
        if (targetModel == TtsModel.SYSTEM || _uiState.value.isDownloadingTts) return

        viewModelScope.launch {
            _uiState.update { it.copy(isDownloadingTts = true, ttsStatus = "Starting download...") }
            val result = ttsManager.downloadOnnxModel(targetModel) { progress ->
                _uiState.update { it.copy(ttsStatus = progress) }
            }
            result.onSuccess { msg ->
                _uiState.update {
                    it.copy(
                        isDownloadingTts = false,
                        isChotuImported = ttsManager.isOnnxModelImported(TtsModel.CHOTU_TTS),
                        isParadeeImported = ttsManager.isOnnxModelImported(TtsModel.PARADEE),
                        ttsStatus = msg
                    )
                }
                ttsManager.speak("Voice model downloaded.")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isDownloadingTts = false,
                        ttsStatus = err.message ?: "Download failed."
                    )
                }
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

    fun runAutomation(
        goal: String = _uiState.value.goalInput,
        speakReply: Boolean = false,
        resumeHandsFree: Boolean = false
    ) {
        val trimmed = goal.trim()
        if (trimmed.isEmpty() || _uiState.value.isRunning) {
            if (resumeHandsFree && _uiState.value.isHandsFreeEnabled) {
                handsFreeManager.resumeAfterTts()
            }
            return
        }

        runJob?.cancel()
        runJob = viewModelScope.launch {
            _uiState.update { it.copy(isRunning = true) }
            appendLog("\n> Goal: $trimmed")

            val state = _uiState.value
            val maxSteps = if (state.llmMode == LlmMode.API || llmEngine.isModelLoaded) 6 else 1
            val history = mutableListOf<String>()
            var lastMessage = "Automation finished."

            for (step in 1..maxSteps) {
                val screenSummary = AutomationAccessibilityService.instance?.getScreenSummary()
                    ?: "(Accessibility service disabled)"

                val (raw, action) = if (state.llmMode == LlmMode.API) {
                    val prompt = llmEngine.buildPrompt(trimmed, screenSummary, history)
                    val apiRes = ApiLlmClient.generateCompletion(
                        apiUrl = state.apiUrl,
                        apiKey = state.apiKey,
                        model = state.apiModel,
                        prompt = prompt
                    )
                    apiRes.fold(
                        onSuccess = { text -> text to AutomationAction.parseFromLlmOutput(text) },
                        onFailure = { err ->
                            val msg = "API error: ${err.message}"
                            msg to AutomationAction.Error(msg)
                        }
                    )
                } else {
                    llmEngine.decideNextAction(trimmed, screenSummary, history)
                }

                appendLog("Step $step (${state.llmMode.displayName}): ${raw.take(140)}")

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
                speakAndResumeHandsFree(lastMessage, resumeHandsFree)
            } else {
                if (resumeHandsFree) handsFreeManager.pauseForTts()
                ttsManager.notify(lastMessage) {
                    if (resumeHandsFree && _uiState.value.isHandsFreeEnabled) {
                        handsFreeManager.resumeAfterTts()
                    }
                }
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
        handsFreeManager.stop()
        llmEngine.close()
        ttsManager.close()
    }

    companion object {
        private const val KEY_MUSIC_FOLDER_URI = "music_folder_uri"
        private const val KEY_LLM_MODE = "llm_mode"
        private const val KEY_API_URL = "api_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_API_MODEL = "api_model"
    }
}
