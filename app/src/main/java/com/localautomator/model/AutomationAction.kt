package com.localautomator.model

import org.json.JSONObject

/**
 * Structured actions that the local LLM can emit to control the device.
 */
sealed class AutomationAction {
    data class OpenApp(val appName: String) : AutomationAction()
    data class TapText(val text: String) : AutomationAction()
    data class TypeText(val text: String) : AutomationAction()
    data class Scroll(val direction: String) : AutomationAction()
    data object PressBack : AutomationAction()
    data object PressHome : AutomationAction()
    data class Done(val message: String) : AutomationAction()
    data class Error(val reason: String) : AutomationAction()

    companion object {
        /**
         * Extracts the first JSON object from raw LLM output and maps it to an AutomationAction.
         */
        fun parseFromLlmOutput(raw: String): AutomationAction {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start == -1 || end <= start) {
                return Done(raw.trim().ifEmpty { "No action returned." })
            }

            return try {
                val json = JSONObject(raw.substring(start, end + 1))
                when (json.optString("action").lowercase().trim()) {
                    "open_app" -> OpenApp(json.optString("app_name", json.optString("target")))
                    "tap_text", "tap" -> TapText(json.optString("text", json.optString("target")))
                    "type_text", "type" -> TypeText(json.optString("text"))
                    "scroll" -> Scroll(json.optString("direction", "down"))
                    "press_back", "back" -> PressBack
                    "press_home", "home" -> PressHome
                    "done" -> Done(json.optString("message", "Completed."))
                    else -> Error("Unknown action in JSON: $json")
                }
            } catch (e: Exception) {
                Error("Invalid JSON from model: ${e.message}")
            }
        }
    }
}
