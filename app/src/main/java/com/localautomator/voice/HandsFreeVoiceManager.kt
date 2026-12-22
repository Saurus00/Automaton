package com.localautomator.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Keeps the microphone continuously listening in Hands-Free mode,
 * pausing while Automaton speaks and resuming automatically afterward.
 */
class HandsFreeVoiceManager(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onStatus: (String) -> Unit
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var isActive = false
    private var isPausedForTts = false

    fun start() {
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onStatus("Speech recognition is not available on this device.")
                return@post
            }
            isActive = true
            isPausedForTts = false
            ensureRecognizer()
            beginListening()
            onStatus("Hands-Free active — listening...")
        }
    }

    fun pauseForTts() {
        mainHandler.post {
            isPausedForTts = true
            runCatching { recognizer?.cancel() }
        }
    }

    fun resumeAfterTts() {
        mainHandler.postDelayed({
            if (isActive) {
                isPausedForTts = false
                beginListening()
            }
        }, 350)
    }

    fun stop() {
        mainHandler.post {
            isActive = false
            isPausedForTts = false
            mainHandler.removeCallbacksAndMessages(null)
            runCatching {
                recognizer?.cancel()
                recognizer?.destroy()
            }
            recognizer = null
            onStatus("Hands-Free off.")
        }
    }

    private fun ensureRecognizer() {
        if (recognizer != null) return
        recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onResults(results: Bundle?) {
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()

                    if (!spoken.isNullOrEmpty() && isActive) {
                        isPausedForTts = true
                        onResult(spoken)
                    } else if (isActive && !isPausedForTts) {
                        scheduleRestart(400)
                    }
                }

                override fun onError(error: Int) {
                    if (isActive && !isPausedForTts) {
                        val delayMs = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 900L else 500L
                        scheduleRestart(delayMs)
                    }
                }
            })
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.postDelayed({
            if (isActive && !isPausedForTts) {
                beginListening()
            }
        }, delayMs)
    }

    private fun beginListening() {
        if (!isActive || isPausedForTts) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toString())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching {
            recognizer?.startListening(intent)
        }.onFailure {
            scheduleRestart(800)
        }
    }
}
