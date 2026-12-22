package com.localautomator.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Calls any OpenAI-compatible /v1/chat/completions API endpoint (OpenAI, Groq, OpenRouter, Ollama, etc.).
 */
object ApiLlmClient {

    suspend fun generateCompletion(
        apiUrl: String,
        apiKey: String,
        model: String,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiUrl.isNotBlank()) { "API URL is empty." }
            require(model.isNotBlank()) { "API Model is empty." }

            val payload = JSONObject().apply {
                put("model", model.trim())
                put(
                    "messages",
                    JSONArray().apply {
                        put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", prompt)
                            }
                        )
                    }
                )
                put("temperature", 0.2)
                put("max_tokens", 512)
            }.toString()

            val conn = (URL(apiUrl.trim()).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                }
            }

            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val body = if (code in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    error("HTTP $code: ${err.take(200)}")
                }

                val json = JSONObject(body)
                json.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()
            } finally {
                conn.disconnect()
            }
        }
    }
}
