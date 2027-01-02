package org.ecangi.agent.iaaa.research

import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject

/** Adapts the real engine's external model/tool seams to the device-local operation history. */
internal class BackgroundResearchReplay(private val cursor: BackgroundResearchJournal.Cursor) {
    companion object { const val UNAVAILABLE = "UNAVAILABLE" }

    fun provider(delegate: LLMProvider): LLMProvider = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val route = coroutineContext[DeepThinking]
            val input = JSONObject().put("messages", messages).put("tools", tools)
                .put("toolChoice", toolChoice).toString()
            val saved = cursor.perform("MODEL", input) {
                val value = try {
                    // Adapters may decorate their own copy; replay must not depend on mutations to caller input.
                    modelJson(delegate.complete(JSONArray(messages.toString()), JSONArray(tools.toString()),
                        toolChoice))
                } catch (_: ProviderFailure.LastTry) {
                    JSONObject().put("kind", "LAST_TRY")
                } catch (e: ProviderFailure.TooLarge) {
                    // Only this is an answer. Every other failure is asked again or told, never kept as the end.
                    JSONObject().put("kind", UNAVAILABLE).put("message", e.text)
                }
                value.put("route", route?.replayState()?.let(::routeJson) ?: JSONObject.NULL).toString()
            }
            val value = parse(saved)
            val restored = value.optJSONObject("route")
            if ((restored == null) != (route == null)) throw blocked()
            if (restored != null) route?.replayState(routeState(restored))
            return when (value.opt("kind")) {
                "MODEL_TURN" -> modelTurn(value)
                "LAST_TRY" -> throw ProviderFailure.LastTry()
                UNAVAILABLE -> throw ProviderFailure.Unavailable(required(value, "message"))
                else -> throw blocked()
            }
        }
    }

    /** His orders as they stood at this point: a run repeated after a cut takes the same turns. */
    suspend fun orders(read: () -> String): String = cursor.perform("ORDERS", "owner orders") { read() }

    /** What the library held when the work began: a repeated run begins from the same. */
    suspend fun earlier(read: () -> String): String = cursor.perform("LIBRARY", "earlier research") { read() }

    suspend fun dispatch(call: NativeToolCall, live: suspend (NativeToolCall) ->
        ToolExecutionRecord): ToolExecutionRecord {
        checkReplay(call.name in setOf("web_search", "read_web_page", "arithmetic"))
        val input = JSONObject().put("id", call.id).put("name", call.name).put("arguments", call.arguments).toString()
        val saved = cursor.perform("TOOL", input) {
            val record = live(call)
            checkReplay(record.actionVerdict == null && record.localConnectorSummary == null)
            JSONObject().put("id", record.id).put("name", record.name).put("success", record.success)
                .put("output", record.output).put("transportSuccess", record.transportSuccess)
                .put("purpose", record.purpose ?: JSONObject.NULL).toString()
        }
        val receipt = parse(saved)
        checkReplay(receipt.opt("id") == call.id && receipt.opt("name") == call.name)
        return ToolExecutionRecord(call.id, call.name, boolean(receipt, "success"),
            required(receipt, "output"), transportSuccess = boolean(receipt, "transportSuccess"),
            purpose = optional(receipt, "purpose"))
    }

}

private fun modelJson(turn: ModelTurn) = JSONObject().put("kind", "MODEL_TURN")
        .put("content", turn.content ?: JSONObject.NULL).put("reasoning", turn.reasoningContent ?: JSONObject.NULL)
        .put("finish", turn.finishReason ?: JSONObject.NULL).put("calls", JSONArray(turn.toolCalls.map { call ->
            JSONObject().put("id", call.id).put("name", call.name).put("arguments", call.arguments)
        }))

private fun modelTurn(json: JSONObject): ModelTurn {
        val calls = json.optJSONArray("calls") ?: throw blocked()
        return ModelTurn(optional(json, "content"), List(calls.length()) { i ->
            val row = calls.optJSONObject(i) ?: throw blocked()
            NativeToolCall(required(row, "id"), required(row, "name"), required(row, "arguments"))
        }, optional(json, "reasoning"), optional(json, "finish"))
    }

private fun routeJson(state: DeepThinking.ReplayState) = JSONObject().put("deep", state.deep)
        .put("reason", state.reason).put("achieved", state.achieved ?: JSONObject.NULL)
        .put("cutReplies", state.cutReplies).put("lastTry", state.lastTry).put("lastCallUsed", state.lastCallUsed)
        .put("routeFailed", state.routeFailed)

private fun routeState(row: JSONObject) = DeepThinking.ReplayState(
        boolean(row, "deep"), required(row, "reason"), optional(row, "achieved"),
        row.opt("cutReplies") as? Int ?: throw blocked(), boolean(row, "lastTry"),
        boolean(row, "lastCallUsed"), boolean(row, "routeFailed"))

private fun parse(raw: String) = StrictJson.objectOrNull(raw) ?: throw blocked()
private fun required(json: JSONObject, key: String) = json.opt(key) as? String ?: throw blocked()
private fun optional(json: JSONObject, key: String) = if (json.has(key) && json.isNull(key)) null else
    required(json, key)
private fun boolean(json: JSONObject, key: String) = json.opt(key) as? Boolean ?: throw blocked()
private fun blocked() = BackgroundResearchJournal.Blocked("RESEARCH_REPLAY_MISMATCH")

private fun checkReplay(valid: Boolean) { if (!valid) throw blocked() }
