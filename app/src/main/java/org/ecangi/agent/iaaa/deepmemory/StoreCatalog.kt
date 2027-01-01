package org.ecangi.agent.iaaa.deepmemory

/**
 * Single list of every persisted store named in the app. One entry per file or preference name.
 * Class meanings (docs/EAG014_STORE_INVENTORY.md):
 * BACKED_UP = in the encrypted backup (core stores plus BackupExtras);
 * EXCLUDED = not in backup by design (replay / external effect / journal); SECRET = never leaves the phone;
 * EXPORT = output file of the backup feature itself.
 */
object StoreCatalog {
    enum class Class { BACKED_UP, EXCLUDED, SECRET, EXPORT, VAULT }

    data class Entry(val name: String, val cls: Class, val note: String)

    /** The five stores the backup carried before EAG-014 step 2 (facts, summaries, chats, notes, projects). */
    val CORE: Set<String> = setOf("deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "sovereign_memory.json",
        "sovereign_memory_trash.json", "projects.json")

    val entries: List<Entry> = listOf(
        Entry("deepmemory/facts.json", Class.BACKED_UP, "facts, derived and confirmed"),
        Entry("deepmemory/summaries.json", Class.BACKED_UP, "session summaries"),
        Entry("chat_sessions.json", Class.BACKED_UP, "chat sessions"),
        Entry("sovereign_memory.json", Class.BACKED_UP, "explicit memory notes"),
        Entry("sovereign_memory_trash.json", Class.BACKED_UP, "explicit notes in trash (part of the notes snapshot)"),
        Entry("projects.json", Class.BACKED_UP, "projects"),
        Entry("topics.json", Class.BACKED_UP, "the card of each topic: goal, decisions, corrections, open points (BackupExtras)"),
        Entry("skills.json", Class.BACKED_UP, "ways of working learned from finished work (BackupExtras)"),
        Entry("eagle_vault.db", Class.VAULT, "unified memory database: holds the sealed records of every routed store"),
        Entry("eagle_vault_state.json", Class.EXCLUDED, "vault authority state (migrated / damaged / owner decision); no memory content"),
        Entry("promises.json", Class.BACKED_UP, "evidenced commitments and owner dispositions (BackupExtras)"),
        Entry("usage.json", Class.BACKED_UP, "usage ledger (BackupExtras)"),
        Entry("source_ledger.json", Class.BACKED_UP, "sources looked up (BackupExtras; secret-bearing URLs left out)"),
        Entry("improvement_log.json", Class.BACKED_UP, "failure log (BackupExtras, masked)"),
        Entry("improvement_decisions.json", Class.BACKED_UP, "improvement decisions (BackupExtras)"),
        Entry("learning_experience.json", Class.BACKED_UP, "tool outcome counts and learning rulings (BackupExtras)"),
        Entry("learning_inbox.json", Class.EXCLUDED, "observations waiting for learning_experience.json"),
        Entry("eagle_approved_avatar_ui", Class.BACKED_UP, "chosen portrait (BackupExtras setting)"),
        Entry("incidents.json", Class.EXCLUDED, "diagnostics tied to this phone's builds; misleading elsewhere"),
        Entry("tool-failures.json", Class.EXCLUDED, "sanitized tool-failure history tied to this phone and its builds"),
        Entry("services.json", Class.EXCLUDED, "when each service last answered this phone; stale on another"),
        Entry("waiting_actions.json", Class.EXCLUDED, "acts prepared in his absence; never carried out from another phone"),
        Entry("actions.json", Class.EXCLUDED, "record of what was done from this phone; stays with it"),
        Entry("pace.json", Class.EXCLUDED, "speed, battery and network counts of this phone; meaningless on another"),
        Entry("agent_modules.json", Class.EXCLUDED, "enabling a module grants tools; the owner re-confirms on a new phone"),
        Entry("agent_modules_audit.jsonl", Class.EXCLUDED, "audit trail of this phone"),
        Entry("composio-allow-always.json", Class.EXCLUDED, "device-bound connector grants; never transfer authorization to another phone"),
        Entry("ignacio_background_notification", Class.EXCLUDED, "notification permission prompt state of this phone"),
        Entry("eagle_lock", Class.EXCLUDED, "app lock depends on this phone's screen lock; owner re-enables"),
        Entry("execution/tasks.json", Class.EXCLUDED, "task state; restore could replay steps (EAG-020)"),
        Entry("execution/goals.json", Class.EXCLUDED, "goal state; same replay risk"),
        Entry("radar_state.json", Class.EXCLUDED,
            "device-bound source consent and notification ledger; never replay on another phone"),
        Entry("predictive_authority", Class.EXCLUDED,
            "device-bound source consent, periodic token and notification fingerprints; never replay"),
        Entry("predictive-revoked.created", Class.EXCLUDED,
            "device-local durable consent revocation guard; never restored"),
        Entry("background-research", Class.EXCLUDED, "device-local sealed research dispatch history; never replay after restore"),
        Entry("watches.json", Class.BACKED_UP, "what he asked to watch; comes back at rest until he sets it going (BackupExtras)"),
        Entry("forecasts.json", Class.BACKED_UP, "every forecast with its day, outcome and proof (BackupExtras)"),
        Entry("people.json", Class.BACKED_UP, "a page for each person or office he deals with (BackupExtras)"),
        Entry("eagle_meaning", Class.EXCLUDED, "whether the model that searches by meaning is switched on here"),
        Entry("meaning", Class.EXCLUDED, "that model and what it learnt, sealed; both are made again on a new phone"),
        Entry("eagle_library", Class.EXCLUDED, "when the library was last copied and tried"),
        Entry("research-library", Class.EXCLUDED, "every research and its pages; too large for the one backup file, so it has its own in parts"),
        Entry("work-log", Class.EXCLUDED, "course of running work, his orders to it and the last message; gone with its task"),
        Entry("background_tasks.json", Class.EXCLUDED, "background task state (also overnight/ for night tasks)"),
        Entry("overnight_plan.json", Class.EXCLUDED, "night plan and last outcome; restore could replay night work"),
        Entry("commitment_engine.json", Class.EXCLUDED,
            "commitment follow-up choices and search progress; sources and folders are allowed again on a new phone"),
        Entry("schedules.json", Class.BACKED_UP, "reminder records, held until owner activation on destination"),
        Entry("chat_drafts.json", Class.EXCLUDED, "unsent words of this phone; the chats themselves are backed up"),
        Entry("eagle_chat_leftovers", Class.EXCLUDED, "ids of deleted chats whose summary is still to be dropped on this phone"),
        Entry("eagle_retention", Class.EXCLUDED, "how long this phone keeps the chat trash, and since when each chat is in it"),
        Entry("eagle_stop", Class.EXCLUDED, "stop state must never be restored"),
        Entry("eagle_voice", Class.EXCLUDED, "voice, speed, dictation language and draft choice of this phone; no spoken words"),
        Entry("eagle_stop_guard.created", Class.EXCLUDED, "device-local Stop guard; never restored"),
        Entry("mcp_servers.json", Class.EXCLUDED, "external tool servers and test results; tied to this phone, the owner re-adds them"),
        Entry("tool_experience.json", Class.EXCLUDED, "counts of outside tool results on this phone; rebuilt by use"),
        Entry("eagle_quiet_hours", Class.EXCLUDED, "per-device notification choice"),
        Entry("eagle_notices", Class.EXCLUDED, "per-device choices for each kind of notice and the lock screen"),
        Entry("notices.json", Class.EXCLUDED,
            "what this phone was told and what became of it; never replayed on another phone"),
        Entry("eagle_text_size", Class.EXCLUDED, "per-device display choice"),
        Entry("eagle_theme", Class.EXCLUDED, "per-device display choice"),
        Entry("eagle_formats", Class.EXCLUDED, "per-device display choice of times, dates and numbers"),
        Entry("eagle_accounts", Class.EXCLUDED, "per-device names and choices for linked accounts"),
        Entry("eagle_accounts_copy", Class.EXCLUDED, "second copy of eagle_accounts"),
        Entry("eagle_strict_local", Class.EXCLUDED, "per-device local-only choice"),
        Entry("eagle_floating_buttons", Class.EXCLUDED, "per-device display choice"),
        Entry("eagle_proactive", Class.EXCLUDED, "date of the last morning note, and that the brief was put in his list"),
        Entry("eagle_spend", Class.EXCLUDED, "spend meter and the owner's budgets (counting restarts on a new phone)"),
        Entry("dynamic_provider_registry", Class.BACKED_UP,
            "dynamic and legacy provider configuration only; keys and permissions never transfer"),
        Entry("ignacio_dynamic_provider_registry_v1", Class.SECRET,
            "dedicated encrypted provider credentials and live permissions; never copied"),
        Entry("eagle_backup_model", Class.EXCLUDED, "backup model settings; its key never moves, so he sets it again"),
        Entry("self-audit/spend.json", Class.EXCLUDED, "device audit test reservations and spend; never restore a stale authorization"),
        Entry("eagle_update", Class.EXCLUDED, "signature and version of the Eagle installed on this phone"),
        Entry("eagle_diag", Class.EXCLUDED, "diagnostic counters"),
        Entry("memory-restore-progress", Class.EXCLUDED, "restore journal itself"),
        Entry("memory-restore-baseline.enc", Class.EXCLUDED, "digests of what was here before a restore (sealed); removed when it is committed"),
        Entry("ignacio_basic_prefs", Class.EXCLUDED, "legacy preferences"),
        Entry("ignacio_minimal_chat", Class.EXCLUDED, "legacy chat; cleared on reset"),
        Entry("eagle_archive.db", Class.EXCLUDED, "encrypted search index of past chats; derived, rebuilt"),
        Entry("eagle_facts.db", Class.EXCLUDED, "fact rows, live copy of facts.json; backed up via that entry"),
        Entry("facts-key.enc", Class.SECRET, "passphrase of the facts database, sealed under the device key"),
        Entry("facts-rows.created", Class.EXCLUDED, "marks the move of facts to rows; no fallback to the old file"),
        Entry("archive-key.enc", Class.SECRET, "passphrase of the archive index, sealed under the device key"),
        Entry("groq-key.enc", Class.SECRET, "model API key"),
        Entry("eagle_key_v1.created", Class.SECRET, "device key marker"),
        Entry("deepmemory", Class.SECRET, "backup key and salt, backup folder grant, cloud opt-in (re-consent)"),
        Entry("Eagle-memory.json", Class.EXPORT, "backup output"),
        Entry("Eagle-memory.eagle", Class.EXPORT, "encrypted backup output"),
        Entry("Eagle-memory-A.eagle", Class.EXPORT, "encrypted cloud copy, first of two"),
        Entry("Eagle-memory-B.eagle", Class.EXPORT, "encrypted cloud copy, second of two"),
        Entry("Eagle-memory-recovery.eagle", Class.EXPORT, "encrypted offline copy the owner keeps apart"),
        Entry("Eagle-memory-transfer.eagle", Class.EXPORT, "owner-selected encrypted phone transfer output"),
        Entry("Eagle-memory.md", Class.EXPORT, "readable export")
    )

    val names: Set<String> = entries.map { it.name }.toSet()

    init { require(names.size == entries.size) { "duplicate store name in StoreCatalog" } }

    fun backedUp(): List<String> = entries.filter { it.cls == Class.BACKED_UP }.map { it.name }
}
