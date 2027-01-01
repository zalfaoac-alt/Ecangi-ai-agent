package org.ecangi.agent.iaaa.stream

import org.json.JSONArray
import org.json.JSONObject

/** Chat-stream pieces as DeepSeek sends them. */
internal object StreamFixtures {
    fun chunk(delta: JSONObject, finish: String? = null): String =
        "data: " + JSONObject().put("model", "deepseek-flash").put("choices", JSONArray().put(
            JSONObject().put("delta", delta).put("finish_reason", finish ?: JSONObject.NULL))) + "\n\n"

    fun text(piece: String): String = chunk(JSONObject().put("content", piece))

    fun usage(): String = "data: " + JSONObject().put("model", "deepseek-flash").put("choices", JSONArray())
        .put("usage", JSONObject().put("prompt_tokens", 1_000_000).put("prompt_cache_hit_tokens", 800_000)
            .put("completion_tokens", 100_000)) + "\n\n"

    fun answerStream(vararg pieces: String): String =
        pieces.joinToString("") { text(it) } + chunk(JSONObject(), "stop") + usage() + "data: [DONE]\n\n"

    fun toolCallStream(): String = chunk(JSONObject().put("tool_calls", JSONArray().put(JSONObject().put("index", 0)
        .put("id", "call_1").put("function", JSONObject().put("name", "open_app").put("arguments", "{\"a\":"))))) +
        chunk(JSONObject().put("tool_calls", JSONArray().put(JSONObject().put("index", 0)
            .put("function", JSONObject().put("arguments", "1}"))))) +
        chunk(JSONObject(), "tool_calls") + "data: [DONE]\n\n"
}
