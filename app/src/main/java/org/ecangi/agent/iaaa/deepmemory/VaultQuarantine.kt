package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * C2 (11): everything kept aside for the owner, in one list: records the vault set aside (damaged, foreign, replaced)
 * and old copies kept as files (".conflict-…", ".unreadable-…"). Nothing here is ever read as memory by itself. The
 * owner can merge one into his memory (through the checkpointed, verified restore path: nothing already here is
 * replaced) or delete it for good (his explicit choice only).
 */
object VaultQuarantine {
    sealed class Item(val name: String, val at: Long, val reason: String) {
        class Kept(val id: Long, name: String, at: Long, reason: String) : Item(name, at, reason)
        class File(val file: java.io.File, name: String, at: Long, reason: String) : Item(name, at, reason)
    }

    private val KEPT_FILE = Regex("""^(.+?)\.(conflict|unreadable)-(\d+)$""")

    fun list(): List<Item> {
        val v = SecureJson.vault ?: return emptyList()
        val rows = v.asideRows().filter { it.name in VaultRouting.ROUTED }.map { Item.Kept(it.id, it.name, it.at, it.reason) }
        val files = VaultRouting.ROUTED.flatMap { name ->
            val f = File(v.root, name)
            f.parentFile?.listFiles().orEmpty().mapNotNull { c ->
                val m = KEPT_FILE.matchEntire(c.name) ?: return@mapNotNull null
                if (m.groupValues[1] !in VaultRouting.companions(f).map { it.name }) return@mapNotNull null
                Item.File(c, name, m.groupValues[3].toLong(), if (m.groupValues[2] == "conflict") "old copy that differed from the vault"
                    else "old copy that could not be read")
            }
        }
        return (rows + files).sortedByDescending { it.at }
    }

    /** The kept text; throws [SecureJson.Damaged] when it cannot be opened (it is then only good for deleting). */
    fun text(item: Item): String {
        val bytes = when (item) {
            is Item.Kept -> SecureJson.vault?.asideBody(item.id) ?: throw SecureJson.Damaged("kept record not found")
            is Item.File -> item.file.readBytes()
        }
        val text = SecureJson.decode(bytes)
        if (!VaultMigration.wellFormed(text)) throw SecureJson.Damaged("the kept copy is damaged; it can only be deleted")
        return text
    }

    /** The owner's explicit choice: removes the kept copy for good. */
    fun delete(item: Item) {
        if (SecureJson.restoring) throw SecureJson.Damaged("a restore is in progress")
        when (item) {
            is Item.Kept -> checkNotNull(SecureJson.vault).dropAside(item.id)
            is Item.File -> check(item.file.delete() || !item.file.exists()) { "could not delete ${item.file.name}" }
        }
    }

    /** The kept record as an Eagle backup holding only its own section, so it goes through restore's validation. */
    internal fun asBackup(item: Item, text: String): String {
        val root = JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", item.at)
        when (item.name) {
            "deepmemory/facts.json" -> root.put("facts", text.trim().let { if (it.startsWith("[")) JSONArray(it) else JSONObject(it).getJSONArray("facts") })
            "deepmemory/summaries.json" -> root.put("summaries", JSONObject(text))
            "chat_sessions.json" -> root.put("sessions", JSONArray(text))
            "projects.json" -> root.put("projects", JSONArray(text))
            "sovereign_memory.json", "sovereign_memory_trash.json" -> {
                val rows = JSONArray(text)
                val notes = JSONObject().put("active", if (item.name == "sovereign_memory.json") rows else JSONArray())
                    .put("trash", if (item.name == "sovereign_memory.json") JSONArray() else rows)
                root.put("version", 2).put(ExplicitMemoryBackup.FIELD, notes)
            }
            "usage.json" -> root.put(BackupExtras.FIELD, JSONObject().put("v", 1).put("usage", JSONObject(text)))
            "source_ledger.json" -> root.put(BackupExtras.FIELD, JSONObject().put("v", 1).put("sources", JSONArray(text)))
            "improvement_log.json" -> root.put(BackupExtras.FIELD, JSONObject().put("v", 1).put("events", JSONObject(text).getJSONArray("events")))
            "improvement_decisions.json" -> root.put(BackupExtras.FIELD, JSONObject().put("v", 1).put("decisions", JSONObject(text).getJSONObject("decisions")))
            else -> throw SecureJson.Damaged("unknown kept record ${item.name}")
        }
        return root.toString()
    }
}
