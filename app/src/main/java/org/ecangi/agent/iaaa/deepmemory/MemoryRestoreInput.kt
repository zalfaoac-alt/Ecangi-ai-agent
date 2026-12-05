package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONArray
import org.json.JSONObject

/** Validate all included stores before any restore writes or recovery of a lost device key. */
internal data class MemoryRestoreInput(
    val facts: JSONArray, val summaries: JSONObject, val sessions: List<ChatSession>, val projects: JSONArray,
    val explicit: SovereignMemory.Snapshot? = null,
    val extras: BackupExtras.Parsed? = null
) {
    val empty: Boolean get() = facts.length() == 0 && summaries.length() == 0 && sessions.isEmpty() && projects.length() == 0 &&
        (explicit == null || explicit.active.isEmpty() && explicit.trash.isEmpty()) && (extras == null || extras.empty)

    companion object {
        fun parse(json: String): MemoryRestoreInput {
            val root = JSONObject(json)
            require(root.opt("format") == "eagle-memory") { "not an Eagle memory file" }
            val version = if (root.has("version")) root.get("version") else 1
            require(version == 1 || version == 2) { "unsupported Eagle backup version" }
            require((version == 2) == root.has(ExplicitMemoryBackup.FIELD)) { "explicit note section does not match the backup version" }
            require(listOf("facts", "summaries", "sessions", "projects", ExplicitMemoryBackup.FIELD, BackupExtras.FIELD).any(root::has)) { "no memory stores in backup" }
            val facts = array(root, "facts")
            ids(facts) { row ->
                if (row.has("history")) require(row.optJSONArray("history") != null) { "invalid fact history" }
                FactStore.decode(row).id
            }
            val summaries = if (!root.has("summaries")) JSONObject() else root.getJSONObject("summaries")
            summaries.keys().forEach { key ->
                val row = summaries.getJSONObject(key)
                require(key.isNotBlank() && (row.opt("covered") as? Number)?.toLong()?.let { it in 0L..Int.MAX_VALUE.toLong() } == true &&
                    row.opt("text") is String) { "invalid session summary" }
            }
            val sessionRows = array(root, "sessions")
            ids(sessionRows) { row ->
                val messages = row.getJSONArray("messages")
                for (i in 0 until messages.length()) {
                    val msg = messages.getJSONObject(i)
                    require(msg.opt("role") in listOf("user", "assistant") && msg.opt("content") is String) { "invalid chat message" }
                }
                row.getString("id")
            }
            val sessions = ChatHistoryManager.deserialize(sessionRows.toString())
            val projects = array(root, "projects")
            ids(projects) { row ->
                listOf("entries", "history").forEach { key ->
                    if (row.has(key)) require(row.optJSONArray(key) != null) { "invalid project data" }
                }
                ProjectStore.decode(row).id
            }
            val explicit = if (version == 2) ExplicitMemoryBackup.decode(root.getJSONObject(ExplicitMemoryBackup.FIELD)) else null
            val extras = if (root.has(BackupExtras.FIELD)) BackupExtras.parse(root.getJSONObject(BackupExtras.FIELD)) else null
            return MemoryRestoreInput(facts, summaries, sessions, projects, explicit, extras)
        }

        private fun array(root: JSONObject, key: String): JSONArray =
            if (root.has(key)) root.getJSONArray(key) else JSONArray()

        private fun ids(rows: JSONArray, decode: (JSONObject) -> String) {
            val seen = HashSet<String>()
            for (i in 0 until rows.length()) {
                val id = decode(rows.getJSONObject(i))
                require(id.isNotBlank() && seen.add(id)) { "duplicate or empty record identifier" }
            }
        }
    }
}
