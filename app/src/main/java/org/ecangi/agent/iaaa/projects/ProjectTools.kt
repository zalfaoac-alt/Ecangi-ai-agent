package org.ecangi.agent.iaaa.projects

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * project_list / project_brief read; project_update writes only when the owner's own words ask (ActionGate) and
 * never in a temporary chat. An action becomes "executed" or "verified" only when he says so or a tool result proves
 * it.
 */
class ProjectTools(private val context: Context) {
    companion object { fun store(context: Context) = ProjectStore(File(context.filesDir, "projects.json")).also {
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context) } }
    private val store get() = store(context)
    private fun err(code: String, msg: String) = ScreenPolicy.error(code, msg)

    private fun tool(name: String, description: String, schema: String, run: suspend (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String = runCatching { run(arguments) }
            .getOrElse { failure ->
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                err("INVALID_ARGUMENT", failure.message ?: "failed")
            }
    }

    val all: List<NativeTool> = listOf(
        tool("project_list", "List the owner's projects (name, status, stage, objective).", """{"type":"object","properties":{}}""") { _ ->
            JSONObject().put("projects", JSONArray().apply { store.all().forEach { p -> put(JSONObject().put("id", "project:${p.id}").put("name", p.name)
                .put("status", p.status.name).put("stage", p.stage.name).put("objective", p.objective)) } }).toString()
        },
        tool("project_brief", "Everything known about one project: objective, latest confirmed state, pending and done actions, " +
            "decisions, risks, people, documents, deadlines. Read it before continuing work on a project.",
            """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}""") { a ->
            val p = store.find(a.optString("name")) ?: return@tool err("NOT_FOUND", "Project name is absent or ambiguous; use project_list and choose its exact project:id.")
            JSONObject().put("brief", ProjectStore.brief(p)).put("actions", JSONArray().apply {
                p.entries.filter { it.kind == "action" }.forEach { put(JSONObject().put("id", it.id).put("text", it.text).put("state", it.state.name)) } }).toString()
        },
        tool("project_update", "Record what the owner states about a project. op: create (name, objective) · state (new latest " +
            "confirmed state) · record (kind: decision|action|milestone|risk|party|document|deadline|dependency|evidence|note, text, " +
            "optional due as ISO date or date-time) · action (action_id, to: executed|verified|cancelled) · stage (draft|approved|final) · status (active|paused|closed).",
            """{"type":"object","properties":{"op":{"type":"string"},"name":{"type":"string"},"objective":{"type":"string"},"state":{"type":"string"},
               "kind":{"type":"string"},"text":{"type":"string"},"due":{"type":"string"},"action_id":{"type":"string"},"to":{"type":"string"}},
               "required":["op","name"]}""") { a ->
            if (kotlin.coroutines.coroutineContext[org.ecangi.agent.cleanv2.TemporaryChat.Key] != null)
                return@tool err("PERMISSION_DENIED", "temporary chat: nothing is saved")
            val op = a.optString("op").lowercase()
            if (op == "create") return@tool JSONObject().put("created", store.create(a.optString("name"), a.optString("objective")).name).toString()
            val p = store.find(a.optString("name")) ?: return@tool err("NOT_FOUND", "Project name is absent or ambiguous; use project_list and choose its exact project:id.")
            val done: Any? = when (op) {
                "state" -> store.setState(p.id, a.optString("state"))
                "record" -> store.addEntry(p.id, a.optString("kind").lowercase(), a.optString("text"), a.optString("due"))
                "action" -> store.markAction(p.id, a.optString("action_id"), ProjectStore.ActionState.valueOf(a.optString("to").uppercase()))
                "stage" -> store.setStage(p.id, ProjectStore.Stage.valueOf(a.optString("to", a.optString("state")).uppercase()))
                "status" -> store.setStatus(p.id, ProjectStore.Status.valueOf(a.optString("to", a.optString("state")).uppercase()))
                else -> return@tool err("INVALID_ARGUMENT", "unknown op")
            }
            if (done == null) err("INVALID_ARGUMENT", "nothing changed") else JSONObject().put("ok", true).put("project", p.name).toString()
        }
    )
}
