package com.localautomator.tts

import ai.onnxruntime.OnnxJavaType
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
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.Locale

enum class TtsModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val downloadUrls: List<String>
) {
    CHOTU_TTS(
        id = "chotu_tts",
        displayName = "Chotu TTS (English)",
        fileName = "chotu_tts_en.onnx",
        downloadUrls = listOf(
            "https://huggingface.co/KingNish/Chotu-TTS-v0.5/resolve/main/chotu_tts_v0_5_int8_all.onnx",
            "https://huggingface.co/KingNish/Chotu-TTS-v0.5/resolve/main/chotu_tts_v0_5_int8_mm.onnx",
            "https://huggingface.co/KingNish/Chotu-TTS-v0.4/resolve/main/chotu_tts_int8.onnx"
        )
    ),
    PARADEE(
        id = "paradee",
        displayName = "Paradee (English)",
        fileName = "paradee_en.onnx",
        downloadUrls = listOf(
            "https://huggingface.co/sahilmahendrakar/Paradee-8M-v1.3/resolve/main/onnx/paradee_int8.onnx",
            "https://huggingface.co/sahilmahendrakar/Paradee-8M-v1.0/resolve/main/onnx/paradee_int8.onnx",
            "https://huggingface.co/sahilmahendrakar/Paradee-8M-v1.2/resolve/main/onnx/paradee_int8.onnx"
        )
    ),
    SYSTEM(
        id = "system",
        displayName = "Android System TTS",
        fileName = "",
        downloadUrls = emptyList()
    )
}

/**
 * Manages switchable TTS models (Chotu-TTS ONNX, Paradee ONNX, and Android System TTS fallback)
 * with 1-click download, local file import, and toggleable voice notifications.
 */
class TtsManager(
    private val context: Context,
    private val onEngineStatus: (String) -> Unit = {}
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("automaton_prefs", Context.MODE_PRIVATE)
    private val ttsDir = File(context.filesDir, "tts").apply { mkdirs() }

    private var systemTts: TextToSpeech? = null
    private var isSystemTtsReady = false
    private var pendingUtteranceDone: (() -> Unit)? = null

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
                systemTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        val cb = pendingUtteranceDone
                        pendingUtteranceDone = null
                        cb?.invoke()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        val cb = pendingUtteranceDone
                        pendingUtteranceDone = null
                        cb?.invoke()
                    }
                })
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
            return@withContext "Active: Android System TTS"
        }

        val loaded = loadOnnxIfPresent(model)
        if (loaded) {
            "Active: ${model.displayName} (ONNX ready)"
        } else {
            "Active: ${model.displayName} (no .onnx file yet — tap Download or Pick .onnx)"
        }
    }

    fun isOnnxModelImported(model: TtsModel): Boolean {
        if (model == TtsModel.SYSTEM) return true
        val f = File(ttsDir, model.fileName)
        return f.exists() && f.length() > 1024
    }

    suspend fun downloadOnnxModel(
        model: TtsModel,
        onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(model != TtsModel.SYSTEM && model.downloadUrls.isNotEmpty()) {
                "No download URL configured for ${model.displayName}"
            }
            val destFile = File(ttsDir, model.fileName)
            val tempFile = File(ttsDir, "${model.fileName}.part")
            var downloaded = false
            var lastError: String? = null

            for (urlStr in model.downloadUrls) {
                onProgress("Downloading ${model.displayName}...")
                try {
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 15_000
                        readTimeout = 60_000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Automaton/1.0")
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.use { input ->
                                tempFile.outputStream().use { output ->
                                    input.copyTo(output)
                                }
                            }
                            if (tempFile.length() > 10_000) {
                                tempFile.renameTo(destFile)
                                downloaded = true
                                break
                            } else {
                                lastError = "Downloaded file too small (${tempFile.length()} bytes)"
                            }
                        } else {
                            lastError = "HTTP ${conn.responseCode}"
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (e: Exception) {
                    lastError = e.message
                }
            }

            tempFile.delete()
            if (!downloaded) {
                error("Download failed (${lastError ?: "network error"}). You can still use Pick .onnx to import manually.")
            }

            activeModel = model
            prefs.edit().putString(KEY_TTS_MODEL, model.id).apply()
            val ok = loadOnnxIfPresent(model)
            if (!ok) error("Downloaded ${model.fileName}, but ONNX Runtime failed to open it.")
            "${model.displayName} downloaded & ready (${destFile.length() / 1024} KB)"
        }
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

    fun notify(text: String, onDone: (() -> Unit)? = null) {
        if (!voiceNotificationsEnabled) {
            onDone?.invoke()
            return
        }
        speak(text, onDone)
    }

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onDone?.invoke()
            return
        }

        scope.launch {
            if (activeModel != TtsModel.SYSTEM && ortSession != null && loadedOnnxModel == activeModel) {
                val result = runCatching { synthesizeAndPlayOnnx(clean) }
                if (result.isSuccess && result.getOrNull() == true) {
                    onEngineStatus("Spoke via ${activeModel.displayName} (ONNX)")
                    onDone?.invoke()
                    return@launch
                } else {
                    val reason = result.exceptionOrNull()?.message ?: "empty audio output"
                    onEngineStatus("ONNX fallback to System TTS ($reason)")
                }
            }
            speakWithSystemTts(clean, onDone)
        }
    }

    private fun loadOnnxIfPresent(model: TtsModel): Boolean {
        if (model == TtsModel.SYSTEM) return false
        val file = File(ttsDir, model.fileName)
        if (!file.exists() || file.length() <= 1024) {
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

                val tensor = when (tensorInfo.type) {
                    OnnxJavaType.INT64 -> {
                        val seq = if (lower.contains("length")) longArrayOf(tokens.size.toLong()) else tokens
                        val dims = if (shape.size >= 2) longArrayOf(1, seq.size.toLong()) else longArrayOf(seq.size.toLong())
                        OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(seq), dims)
                    }
                    OnnxJavaType.INT32 -> {
                        val seq = if (lower.contains("length")) {
                            intArrayOf(tokens.size)
                        } else {
                            IntArray(tokens.size) { tokens[it].toInt() }
                        }
                        val dims = if (shape.size >= 2) longArrayOf(1, seq.size.toLong()) else longArrayOf(seq.size.toLong())
                        OnnxTensor.createTensor(ortEnv, IntBuffer.wrap(seq), dims)
                    }
                    else -> {
                        val size = if (shape.isNotEmpty() && shape.last() > 0) shape.last().toInt() else 1
                        val floats = FloatArray(size) {
                            if (lower.contains("speed") || lower.contains("scale")) 1.0f else 0.0f
                        }
                        val dims = if (shape.size >= 2) longArrayOf(1, size.toLong()) else longArrayOf(size.toLong())
                        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(floats), dims)
                    }
                }
                inputs[name] = tensor
            }

            session.run(inputs).use { results ->
                val rawOut = results[0].value
                val samples = extractAudioSamples(rawOut) ?: return false
                if (samples.isEmpty()) return false
                playPcmStream(samples, sampleRate = 24000)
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

    private fun playPcmStream(samples: FloatArray, sampleRate: Int) {
        val pcm16 = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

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
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        try {
            track.play()
            var offset = 0
            while (offset < pcm16.size) {
                val chunk = minOf(2048, pcm16.size - offset)
                val written = track.write(pcm16, offset, chunk)
                if (written <= 0) break
                offset += written
            }
            val durationMs = (pcm16.size * 1000L) / sampleRate
            Thread.sleep(durationMs.coerceIn(100L, 15_000L))
        } finally {
            runCatching {
                track.stop()
                track.release()
            }
        }
    }

    private fun speakWithSystemTts(text: String, onDone: (() -> Unit)?) {
        if (!isSystemTtsReady) {
            onDone?.invoke()
            return
        }
        pendingUtteranceDone = onDone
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
