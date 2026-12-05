package org.ecangi.agent.iaaa.deepmemory

/**
 * Single list of every persisted store named in the app. One entry per file or preference name.
 * Class meanings (docs/EAG014_STORE_INVENTORY.md):
 * BACKED_UP = in the encrypted backup today; CANDIDATE = data only, to add to backup (EAG-014 step 2);
 * EXCLUDED = not in backup by design (replay / external effect / journal); SECRET = never leaves the phone;
 * EXPORT = output file of the backup feature itself.
 */
object StoreCatalog {
    enum class Class { BACKED_UP, CANDIDATE, EXCLUDED, SECRET, EXPORT }

    data class Entry(val name: String, val cls: Class, val note: String)

    val entries: List<Entry> = listOf(
        Entry("deepmemory/facts.json", Class.BACKED_UP, "facts, derived and confirmed"),
        Entry("deepmemory/summaries.json", Class.BACKED_UP, "session summaries"),
        Entry("chat_sessions.json", Class.BACKED_UP, "chat sessions"),
        Entry("sovereign_memory.json", Class.BACKED_UP, "explicit memory notes"),
        Entry("projects.json", Class.BACKED_UP, "projects"),
        Entry("usage.json", Class.CANDIDATE, "usage ledger"),
        Entry("source_ledger.json", Class.CANDIDATE, "source ledger"),
        Entry("incidents.json", Class.CANDIDATE, "incident store"),
        Entry("improvement_log.json", Class.CANDIDATE, "failure log"),
        Entry("improvement_decisions.json", Class.CANDIDATE, "improvement decisions"),
        Entry("agent_modules.json", Class.CANDIDATE, "module registry"),
        Entry("eagle_voice_output", Class.CANDIDATE, "voice output prefs"),
        Entry("eagle_beep", Class.CANDIDATE, "beep prefs"),
        Entry("eagle_approved_avatar_ui", Class.CANDIDATE, "avatar UI prefs"),
        Entry("ignacio_background_notification", Class.CANDIDATE, "notification prefs"),
        Entry("execution/tasks.json", Class.EXCLUDED, "task state; restore could replay steps (EAG-020)"),
        Entry("execution/goals.json", Class.EXCLUDED, "goal state; same replay risk"),
        Entry("background_tasks.json", Class.EXCLUDED, "background task state"),
        Entry("schedules.json", Class.EXCLUDED, "schedules could re-fire actions"),
        Entry("eagle_stop", Class.EXCLUDED, "stop state must never be restored"),
        Entry("eagle_diag", Class.EXCLUDED, "diagnostic counters"),
        Entry("memory-restore-progress", Class.EXCLUDED, "restore journal itself"),
        Entry("groq-key.enc", Class.SECRET, "model API key"),
        Entry("ignacio_basic_prefs", Class.EXCLUDED, "legacy preferences"),
        Entry("ignacio_minimal_chat", Class.EXCLUDED, "legacy chat; cleared on reset"),
        Entry("Eagle-memory.json", Class.EXPORT, "backup output"),
        Entry("Eagle-memory.eagle", Class.EXPORT, "encrypted backup output"),
        Entry("Eagle-memory.md", Class.EXPORT, "readable export")
    )

    val names: Set<String> = entries.map { it.name }.toSet()

    init { require(names.size == entries.size) { "duplicate store name in StoreCatalog" } }

    fun backedUp(): List<String> = entries.filter { it.cls == Class.BACKED_UP }.map { it.name }
}
