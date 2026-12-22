package com.localautomator.llm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.localautomator.model.AutomationAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

enum class LlmMode(val id: String, val displayName: String) {
    LOCAL("local", "Local LLM"),
    API("api", "Cloud API")
}

/**
 * Manages on-device LLM loading and inference via MediaPipe GenAI,
 * with a lightweight rule-based fallback when no model file is loaded yet.
 */
class LocalLlmEngine(private val context: Context) {

    private var llmInference: LlmInference? = null
    var loadedModelName: String? = null
        private set

    val isModelLoaded: Boolean
        get() = llmInference != null

    /**
     * Copies a user-selected .task or .bin model file into app storage and initializes MediaPipe.
     */
    suspend fun loadModelFromUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = queryFileName(uri) ?: "local_model.task"
            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val destFile = File(modelsDir, fileName)

            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: error("Unable to open selected model file.")

            llmInference?.close()
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(destFile.absolutePath)
                .setMaxTokens(512)
                .build()

            llmInference = LlmInference.createFromOptions(context, options)
            loadedModelName = fileName
            fileName
        }
    }

    /**
     * Decides the next [AutomationAction] given a user goal and current screen summary.
     */
    suspend fun decideNextAction(
        goal: String,
        screenSummary: String,
        history: List<String>
    ): Pair<String, AutomationAction> = withContext(Dispatchers.IO) {
        val engine = llmInference
        if (engine == null) {
            val fallbackAction = parseFallbackCommand(goal)
            return@withContext "[No LLM loaded — fallback parser]" to fallbackAction
        }

        val prompt = buildPrompt(goal, screenSummary, history)
        val rawOutput = engine.generateResponse(prompt).orEmpty()
        val parsed = AutomationAction.parseFromLlmOutput(rawOutput)
        rawOutput to parsed
    }

    /**
     * Uses the loaded local LLM to extract artist and song title from a messy filename.
     */
    suspend fun extractArtistAndTitle(filename: String): Pair<String?, String>? = withContext(Dispatchers.IO) {
        val engine = llmInference ?: return@withContext null
        val prompt = """
            Extract the artist and song title from this music filename.
            Reply with ONLY JSON: {"artist":"...","title":"..."}
            Filename: $filename
            JSON:
        """.trimIndent()

        val raw = engine.generateResponse(prompt).orEmpty()
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start == -1 || end <= start) return@withContext null

        return@withContext try {
            val json = JSONObject(raw.substring(start, end + 1))
            val artist = json.optString("artist").trim().takeIf { it.isNotEmpty() }
            val title = json.optString("title").trim()
            if (title.isEmpty()) null else artist to title
        } catch (_: Exception) {
            null
        }
    }

    fun buildPrompt(
        goal: String,
        screenSummary: String,
        history: List<String>
    ): String {
        val recentHistory = if (history.isEmpty()) "None" else history.takeLast(5).joinToString(" -> ")
        return """
            You are Automaton, an Android voice & device automation assistant. Reply with ONLY ONE JSON object.
            If the user is asking a question or chatting, answer concisely using {"action":"done","message":"your spoken answer"}.
            If the user wants to control the phone, use one of these actions:
            {"action":"open_app","app_name":"Settings"}
            {"action":"tap_text","text":"Wi-Fi"}
            {"action":"type_text","text":"hello"}
            {"action":"scroll","direction":"down"}
            {"action":"press_back"}
            {"action":"press_home"}
            {"action":"done","message":"Finished"}

            User goal: $goal
            Previous steps: $recentHistory
            Current screen elements:
            $screenSummary

            JSON:
        """.trimIndent()
    }

    private fun parseFallbackCommand(goal: String): AutomationAction {
        val lower = goal.trim().lowercase()
        return when {
            lower.startsWith("open ") -> AutomationAction.OpenApp(goal.trim().substring(5).trim())
            lower.startsWith("tap ") -> AutomationAction.TapText(goal.trim().substring(4).trim())
            lower.startsWith("click ") -> AutomationAction.TapText(goal.trim().substring(6).trim())
            lower.startsWith("type ") -> AutomationAction.TypeText(goal.trim().substring(5).trim())
            lower.contains("scroll up") -> AutomationAction.Scroll("up")
            lower.contains("scroll down") -> AutomationAction.Scroll("down")
            lower == "back" || lower == "go back" -> AutomationAction.PressBack
            lower == "home" || lower == "go home" -> AutomationAction.PressHome
            else -> AutomationAction.Done(
                "Load a MediaPipe .task model for full natural-language reasoning, or try: 'open Settings', 'tap Wi-Fi', 'scroll down', 'go home'."
            )
        }
    }

    private fun queryFileName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx != -1 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    fun close() {
        llmInference?.close()
        llmInference = null
    }
}
