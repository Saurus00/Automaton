package com.localautomator.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale

enum class TtsModel(val id: String, val displayName: String, val fileName: String) {
    CHOTU_TTS("chotu_tts", "Chotu TTS (English)", "chotu_tts_en.onnx"),
    PARADEE("paradee", "Paradee (English)", "paradee_en.onnx"),
    SYSTEM("system", "Android System TTS", "")
}

/**
 * Manages switchable TTS models (Chotu-TTS ONNX, Paradee ONNX, and Android System TTS fallback)
 * along with toggleable voice notifications.
 */
class TtsManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("automaton_prefs", Context.MODE_PRIVATE)
    private val ttsDir = File(context.filesDir, "tts").apply { mkdirs() }

    private var systemTts: TextToSpeech? = null
    private var isSystemTtsReady = false

    private val ortEnv: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var ortSession: OrtSession? = null
    private var loadedOnnxModel: TtsModel? = null

    var activeModel: TtsModel = TtsModel.entries.firstOrNull {
        it.id == prefs.getString(KEY_TTS_MODEL, TtsModel.CHOTU_TTS.id)
    } ?: TtsModel.CHOTU_TTS
        private set

    var voiceNotificationsEnabled: Boolean = prefs.getBoolean(KEY_VOICE_NOTIFICATIONS, true)
        private set

    init {
        systemTts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                systemTts?.language = Locale.US
                isSystemTtsReady = true
            }
        }
        if (activeModel != TtsModel.SYSTEM) {
            scope.launch { loadOnnxIfPresent(activeModel) }
        }
    }

    fun setVoiceNotifications(enabled: Boolean) {
        voiceNotificationsEnabled = enabled
        prefs.edit().putBoolean(KEY_VOICE_NOTIFICATIONS, enabled).apply()
    }

    suspend fun switchModel(model: TtsModel): String = withContext(Dispatchers.IO) {
        activeModel = model
        prefs.edit().putString(KEY_TTS_MODEL, model.id).apply()

        if (model == TtsModel.SYSTEM) {
            closeOnnxSession()
            return@withContext "Switched to Android System TTS"
        }

        val loaded = loadOnnxIfPresent(model)
        if (loaded) {
            "Switched to ${model.displayName} (ONNX loaded)"
        } else {
            "Switched to ${model.displayName} (no .onnx file imported yet — using System TTS fallback)"
        }
    }

    fun isOnnxModelImported(model: TtsModel): Boolean {
        if (model == TtsModel.SYSTEM) return true
        return File(ttsDir, model.fileName).exists()
    }

    suspend fun importOnnxModel(model: TtsModel, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(model != TtsModel.SYSTEM) { "System TTS does not need a model file." }
            val destFile = File(ttsDir, model.fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: error("Cannot read selected .onnx file.")

            activeModel = model
            prefs.edit().putString(KEY_TTS_MODEL, model.id).apply()
            val ok = loadOnnxIfPresent(model)
            if (!ok) error("Failed to initialize ONNX Runtime session for ${queryFileName(uri) ?: model.fileName}")
            "${model.displayName} loaded (${queryFileName(uri) ?: model.fileName})"
        }
    }

    fun notify(text: String) {
        if (!voiceNotificationsEnabled) return
        speak(text)
    }

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        scope.launch {
            if (activeModel != TtsModel.SYSTEM && ortSession != null && loadedOnnxModel == activeModel) {
                val played = runCatching { synthesizeAndPlayOnnx(clean) }.getOrDefault(false)
                if (played) return@launch
            }
            speakWithSystemTts(clean)
        }
    }

    private fun loadOnnxIfPresent(model: TtsModel): Boolean {
        if (model == TtsModel.SYSTEM) return false
        val file = File(ttsDir, model.fileName)
        if (!file.exists()) {
            closeOnnxSession()
            return false
        }
        return try {
            closeOnnxSession()
            ortSession = ortEnv.createSession(file.absolutePath, OrtSession.SessionOptions())
            loadedOnnxModel = model
            true
        } catch (_: Throwable) {
            closeOnnxSession()
            false
        }
    }

    private fun synthesizeAndPlayOnnx(text: String): Boolean {
        val session = ortSession ?: return false
        val tokens = textToTokenIds(text)
        val inputs = mutableMapOf<String, OnnxTensor>()

        return try {
            for ((name, nodeInfo) in session.inputInfo) {
                val tensorInfo = nodeInfo.info as? TensorInfo ?: continue
                val shape = tensorInfo.shape
                val lower = name.lowercase()

                val tensor = when {
                    tensorInfo.type.name.contains("INT64") -> {
                        val seq = if (lower.contains("length")) longArrayOf(tokens.size.toLong()) else tokens
                        val dims = if (shape.size >= 2) longArrayOf(1, seq.size.toLong()) else longArrayOf(seq.size.toLong())
                        OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(seq), dims)
                    }
                    else -> {
                        // Float input such as speaker embedding, speed, or noise scale
                        val size = if (shape.size >= 2 && shape.last() > 0) shape.last().toInt() else 1
                        val floats = FloatArray(size) { if (lower.contains("speed") || lower.contains("scale")) 1.0f else 0.0f }
                        val dims = if (shape.size >= 2) longArrayOf(1, size.toLong()) else longArrayOf(size.toLong())
                        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(floats), dims)
                    }
                }
                inputs[name] = tensor
            }

            session.run(inputs).use { results ->
                val rawOut = results[0].value
                val samples = extractAudioSamples(rawOut) ?: return false
                playPcmFloat(samples, sampleRate = 24000)
                true
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    private fun textToTokenIds(text: String): LongArray {
        val normalized = text.lowercase().replace(Regex("[^a-z0-9 .,!?'-]"), " ").trim()
        return LongArray(normalized.length.coerceAtLeast(1)) { idx ->
            normalized.getOrElse(idx) { ' ' }.code.toLong()
        }
    }

    private fun extractAudioSamples(value: Any?): FloatArray? {
        return when (value) {
            is FloatArray -> value
            is Array<*> -> {
                val first = value.firstOrNull()
                when (first) {
                    is FloatArray -> first
                    is Array<*> -> first.firstOrNull() as? FloatArray
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun playPcmFloat(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty()) return
        val pcm16 = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(pcm16.size * 2)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        track.write(pcm16, 0, pcm16.size)
        track.play()
    }

    private fun speakWithSystemTts(text: String) {
        if (!isSystemTtsReady) return
        systemTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "automaton_${System.currentTimeMillis()}")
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

    private fun closeOnnxSession() {
        runCatching { ortSession?.close() }
        ortSession = null
        loadedOnnxModel = null
    }

    fun close() {
        closeOnnxSession()
        systemTts?.stop()
        systemTts?.shutdown()
        scope.cancel()
    }

    companion object {
        private const val KEY_TTS_MODEL = "tts_model"
        private const val KEY_VOICE_NOTIFICATIONS = "voice_notifications_enabled"
    }
}
