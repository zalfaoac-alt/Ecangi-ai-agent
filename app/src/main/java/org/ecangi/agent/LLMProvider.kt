package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject

/** Provider-neutral transport contract; tool-call output uses the existing OpenAI-compatible envelope. */
interface LLMProvider {
    fun ask(apiKey: String, turns: JSONArray, toolDefinitions: JSONArray): JSONObject
}

enum class LLMBackend { GROQ, GEMINI }
enum class SpeechBackend { ANDROID, GROQ_WHISPER }
