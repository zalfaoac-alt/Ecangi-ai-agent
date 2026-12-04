package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.content.ContextWrapper
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.projects.ProjectTools
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** Prepare ordinary store merges in isolation, then publish one durable, recoverable restore intent. */
internal object StagedMemoryRestore {
    private val storePaths = listOf("deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "projects.json")
    private const val STAGE_PREFIX = ".eagle-memory-restore-stage-"

    internal fun <T> locked(context: Context, run: (FactStore, SessionSummaries, ProjectStore) -> T): T {
        val facts = DeepMemory.facts(context)
        val summaries = DeepMemory.summaries(context)
        val projects = ProjectTools.store(context)
        // Ordinary operations acquire only their own lock; restores and coherent exports always use this order.
        return facts.lockedForRestore {
            summaries.lockedForRestore { projects.lockedForRestore { ChatHistoryManager.lockedForRestore {
                run(facts, summaries, projects)
            } } }
        }
    }

    internal fun recoverPending(context: Context): Boolean = locked(context) { facts, _, _ ->
        val recovered = MemoryRestoreJournal.recover(context.filesDir) { facts.invalidateAfterRestore() }
        cleanStages(context.filesDir)
        recovered
    }

    private fun cleanStages(root: File) {
        root.listFiles()?.filter { it.name.startsWith(STAGE_PREFIX) && it.isDirectory &&
            it.canonicalFile.parentFile == root.canonicalFile && !Files.isSymbolicLink(it.toPath()) }
            ?.forEach { it.deleteRecursively() }
    }

    /** Staging never adds a second plaintext copy of a legacy file. */
    internal fun protectedCopy(bytes: ByteArray): ByteArray =
        if (MemoryCrypto.isSealed(bytes)) bytes else SecureJson.encode(String(bytes, Charsets.UTF_8))

    fun restore(context: Context, incomingFacts: JSONArray, incomingSummaries: JSONObject,
                incomingSessions: List<ChatSession>, incomingProjects: JSONArray): String = locked(context) { live, _, _ ->
        val root = context.filesDir
        MemoryRestoreJournal.recover(root) { live.invalidateAfterRestore() }
        MemoryRestoreJournal.requireNoPending(root)
        // Key rotation changes unrelated components too; never begin an in-place restore while the old device key is lost.
        if (DeviceKey.get() == null) throw SecureJson.Damaged(
            if (DeviceKey.lost) "The old device key was lost. Keep the originals and restore into a clean profile."
            else "The device key is unavailable; restore has not changed your saved data.")
        val history = File(root, "chat_sessions.json")
        if (!history.exists() && !File(history.path + ".bak").exists() &&
            JSONArray(context.getSharedPreferences("ignacio_minimal_chat", Context.MODE_PRIVATE)
                .getString("messages", "[]") ?: "[]").length() > 0)
            throw SecureJson.Damaged("Open the existing chat history to migrate it before restoring a backup.")
        validateSource(root)
        val stage = Files.createTempDirectory(root.toPath(), STAGE_PREFIX).toFile()
        try {
            val original = mutableMapOf<String, ByteArray>()
            for (relative in storePaths) {
                for (suffix in listOf("", ".prev", ".bak")) {
                    val old = File(root, relative + suffix)
                    if (!old.exists()) continue
                    if (!old.isFile) throw SecureJson.Damaged("A live memory store is not a regular file.")
                    val bytes = old.inputStream().use { MemoryBackupGeneration.readBounded(it) }
                    val dst = File(stage, relative + suffix)
                    check(dst.parentFile!!.exists() || dst.parentFile!!.mkdirs())
                    val protected = protectedCopy(bytes)
                    dst.writeBytes(protected)
                    if (suffix.isEmpty()) original[relative] = digest(protected)
                }
            }
            validateSource(stage)
            val result = prepare(context, stage, incomingFacts, incomingSummaries, incomingSessions, incomingProjects)
            val payload = storePaths.mapNotNull { name ->
                File(stage, name).takeIf(File::isFile)?.let { source ->
                    val bytes = source.inputStream().use { MemoryBackupGeneration.readBounded(it) }
                    (name to bytes).takeUnless { original[name]?.contentEquals(digest(bytes)) == true }
                }
            }.toMap()
            if (payload.isNotEmpty()) MemoryRestoreJournal.commit(root, payload) { live.invalidateAfterRestore() }
            result
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Non-mutating preflight prevents legacy readers from silently dropping malformed rows or stale data. */
    internal fun validateSource(root: File) {
        for (path in storePaths) {
            val target = File(root, path)
            if (path == storePaths[2] && File(target.path + ".bak").exists())
                throw SecureJson.Damaged("Chat history has an unresolved Android rollback file.")
            if (!target.exists()) {
                val dir = target.absoluteFile.parentFile!!
                val siblings = if (!Files.notExists(dir.toPath())) Files.newDirectoryStream(dir.toPath()).use { rows ->
                    rows.map { it.fileName.toString() }
                } else emptyList()
                val names = listOf(target.name, target.name + ".prev", target.name + ".bak")
                if (siblings.any { name -> name == names[1] || name == names[2] ||
                        names.any { name.startsWith(it + ".damaged-") || name.startsWith(it + ".lost-key-") } })
                    throw SecureJson.Damaged("Existing memory has an unresolved predecessor or quarantine.")
                continue
            }
            val chars = SecureJson.decode(target.inputStream().use { MemoryBackupGeneration.readBounded(it) })
            val reader = JSONTokener(chars)
            val value = reader.nextValue()
            if (reader.nextClean() != '\u0000' || (value !is JSONArray && value !is JSONObject))
                throw SecureJson.Damaged("Existing memory is invalid; live data was not changed.")
            when (path) {
                storePaths[0] -> {
                    val independentlyOpened = FactStore(target)
                    if (!independentlyOpened.healthy()) throw SecureJson.Damaged("Existing facts required recovery.")
                }
                storePaths[1] -> {
                    val summaries = value as JSONObject
                    summaries.keys().forEach { key ->
                        val row = summaries.getJSONObject(key)
                        require(row.getInt("covered") >= 0)
                        row.getString("text")
                    }
                }
                storePaths[2] -> {
                    val sessions = ChatHistoryManager.deserialize(chars)
                    val original = value as JSONArray
                    require(sessions.map(ChatSession::id).distinct().size == original.length())
                    val messageCount = (0 until original.length()).sumOf { original.getJSONObject(it).getJSONArray("messages").length() }
                    require(sessions.sumOf { it.messages.size } == messageCount) { "Invalid role in live chat history." }
                }
                storePaths[3] -> {
                    val projects = value as JSONArray
                    val ids = (0 until projects.length()).map { i -> checkedProject(projects.getJSONObject(i)).id }
                    require(ids.toSet().size == ids.size) { "Duplicate project in the live profile." }
                }
            }
        }
    }

    internal fun checkedProject(row: JSONObject): ProjectStore.Project {
        if (row.has("stage")) ProjectStore.Stage.valueOf(row.getString("stage"))
        if (row.has("status")) ProjectStore.Status.valueOf(row.getString("status"))
        if (row.has("entries")) {
            val entries = row.getJSONArray("entries")
            val ids = (0 until entries.length()).map { i ->
                val entry = entries.getJSONObject(i)
                if (entry.has("state")) ProjectStore.ActionState.valueOf(entry.getString("state"))
                entry.getString("id")
            }
            require(ids.toSet().size == ids.size) { "Duplicate project entry." }
        }
        if (row.has("history")) {
            val history = row.getJSONArray("history")
            for (i in 0 until history.length()) history.getJSONObject(i).getString("state")
        }
        return ProjectStore.decode(row)
    }

    private fun prepare(context: Context, stage: File, incomingFacts: JSONArray, incomingSummaries: JSONObject,
                        incomingSessions: List<ChatSession>, incomingProjects: JSONArray): String {
        // No staging operation may migrate or mutate the live app's old shared preferences.
        val stagedContext = object : ContextWrapper(context) {
            override fun getFilesDir(): File = stage
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                throw SecureJson.Damaged("Staging cannot change live preferences.")
        }
        val facts = FactStore(File(stage, storePaths[0]))
        val summaries = SessionSummaries(File(stage, storePaths[1]))
        val projects = ProjectStore(File(stage, storePaths[3]))
        if (!facts.healthy()) throw SecureJson.Damaged("Existing facts required recovery; live data was not changed.")
        val before = summaries.toJson()
        if (summaries.damaged) throw SecureJson.Damaged("Existing summaries cannot be read; live data was not changed.")
        projects.all()
        if (SecureJson.recovered?.startsWith(stage.absolutePath + File.separator) == true ||
            stage.walkTopDown().any { ".damaged-" in it.name })
            throw SecureJson.Damaged("A staged store required repair; no live files were changed.")
        val restoredFacts = facts.mergeFrom(incomingFacts)
        val restoredSummaries = summaries.mergeFrom(incomingSummaries)
        val afterSummaries = summaries.toJson()
        for (id in incomingSummaries.keys()) {
            val previous = before.optJSONObject(id)
            val candidate = incomingSummaries.getJSONObject(id)
            val wanted = if (previous == null || candidate.getInt("covered") > previous.optInt("covered")) candidate else previous
            val got = afterSummaries.optJSONObject(id)
            if (got?.optInt("covered") != wanted.getInt("covered") || got?.optString("text") != wanted.getString("text"))
                throw SecureJson.Damaged("Could not verify the restored summaries.")
        }
        val (oldCount, newCount) = ChatHistoryManager.stageRestore(stagedContext, incomingSessions)
        val restoredProjects = projects.mergeFrom(incomingProjects)
        val reopenedFacts = FactStore(File(stage, storePaths[0]))
        val reopenedProjects = ProjectStore(File(stage, storePaths[3]))
        if (!reopenedFacts.healthy() || reopenedFacts.toJson().toString() != facts.toJson().toString() ||
            reopenedProjects.all() != projects.all()) throw SecureJson.Damaged("Could not verify staged memory.")
        return "facts: $restoredFacts, summaries: $restoredSummaries, conversations: ${newCount - oldCount}, projects: $restoredProjects"
    }
}
