package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.SovereignMemory.Entry
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** Explicit memory and its trash in one authenticated snapshot. Other stores are not part of this transaction. */
class MemoryStore internal constructor(private val file: File, private val publish: (File, ByteArray) -> Unit) {
    constructor(file: File) : this(file, StorageRecovery::writeAtomically)

    companion object {
        private val LOCK = Any()
        private const val FORMAT = "eagle-explicit-memory"
        private const val VERSION = 2
    }

    internal data class State(val active: List<Entry> = emptyList(), val trash: List<Entry> = emptyList())
    private data class Copy(val state: State, val bundle: Boolean, val primary: Boolean)
    private val previous get() = File(file.path + ".prev")
    private val legacyArchivePrefix get() = file.name + ".legacy-active-"

    internal fun legacyTrashStore(): MemoryStore =
        MemoryStore(File(file.parentFile, file.nameWithoutExtension + "_trash.json"))

    private fun entries(arr: JSONArray): List<Entry> = List(arr.length()) { i ->
        val item = arr.getJSONObject(i)
        Entry(item.getString("id"), item.getString("key"), item.getString("value"), item.optLong("timestamp", 0L))
    }

    private fun checked(state: State): State = state.also {
        val ids = (it.active + it.trash).map(Entry::id)
        check(ids.toSet().size == ids.size) { "Duplicate explicit-memory entry ID" }
    }

    private fun read(source: File, primary: Boolean): Copy {
        val tokens = JSONTokener(SecureJson.decode(source.readBytes()))
        val value = tokens.nextValue()
        check(tokens.nextClean() == '\u0000') { "Unexpected data after explicit memory" }
        return when (value) {
            is JSONArray -> Copy(State(active = entries(value)), bundle = false, primary = primary)
            is JSONObject -> {
                check(value.getString("format") == FORMAT && value.getInt("version") == VERSION) {
                    "Unknown explicit-memory format"
                }
                Copy(checked(State(entries(value.getJSONArray("active")), entries(value.getJSONArray("trash")))),
                    bundle = true, primary = primary)
            }
            else -> error("Invalid explicit-memory snapshot")
        }
    }

    private fun hasCopies() = file.exists() || previous.exists()

    private fun stored(): Copy? {
        if (!hasCopies()) return null
        val current = runCatching { read(file, primary = true) }
        current.getOrNull()?.let { return it }
        val fallback = runCatching { read(previous, primary = false) }.getOrNull()
            ?: throw SecureJson.Damaged("Explicit memory is unreadable; recovery is required.", current.exceptionOrNull())
        StorageRecovery.reportRecovered("The memory file")
        return fallback
    }

    private fun snapshot(current: Copy?, legacy: MemoryStore): State {
        require(file.canonicalFile != legacy.file.canonicalFile) { "Memory and legacy trash must differ" }
        if (current?.bundle == true) return current.state
        val oldTrash = legacy.stored()?.state ?: State()
        val trash = (oldTrash.active + oldTrash.trash).distinctBy(Entry::id)
        val trashIds = trash.map(Entry::id).toSet()
        // An old interrupted move or restore cannot prove intent. Keep the existing trash copy private until the owner restores it.
        val active = current?.state?.active.orEmpty().distinctBy(Entry::id).filterNot { it.id in trashIds }
        return State(active, trash)
    }

    private fun array(items: List<Entry>) = JSONArray(items.map { e ->
        JSONObject().put("id", e.id).put("key", e.key).put("value", e.value).put("timestamp", e.timestamp)
    })

    private fun encode(state: State): ByteArray {
        checked(state)
        if (DeviceKey.lost) throw SecureJson.Damaged("The phone's memory key is unavailable; no write was made.")
        return SecureJson.encode(JSONObject().put("format", FORMAT).put("version", VERSION)
            .put("active", array(state.active)).put("trash", array(state.trash)).toString())
    }

    private fun preserveDamagedPrimary() {
        if (file.exists() && StorageRecovery.moveAside(file, "The memory file") == null)
            throw SecureJson.Damaged("Could not preserve damaged memory; nothing was overwritten.")
    }

    /** Keep legacy active files available to recovery without treating them as a live fallback. */
    private fun archiveLegacyActive() {
        val parent = requireNotNull(file.absoluteFile.parentFile)
        listOf("primary" to file, "previous" to previous).forEach { (kind, source) ->
            val old = runCatching { read(source, primary = false) }.getOrNull()
            if (old?.bundle != false) return@forEach // corrupt files follow the separately retained damaged-file path
            val raw = source.readBytes()
            val digest = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
            val archive = File(parent, legacyArchivePrefix + kind + "-" + digest)
            val alreadySealed = MemoryCrypto.isSealed(raw)
            val key = if (alreadySealed) null else DeviceKey.get()
            if (!alreadySealed && key == null && DeviceKey.onPhone)
                throw SecureJson.Damaged("Cannot preserve legacy memory without the phone key.")
            if (archive.exists()) {
                val valid = runCatching {
                    val saved = archive.readBytes()
                    val original = if (key == null) saved else MemoryCrypto.open(key, saved)
                    original.contentEquals(raw)
                }.getOrDefault(false)
                if (!valid) throw SecureJson.Damaged("Previously migrated raw memory copy is damaged; nothing was overwritten.")
                return@forEach
            }
            publish(archive, if (key == null) raw else MemoryCrypto.seal(key, raw))
        }
    }

    private fun persist(current: Copy?, before: State, next: State) {
        val bytes = encode(next)
        if (current?.bundle == false) archiveLegacyActive()
        if (current?.primary == true || current?.bundle == false || (current == null && before != State())) {
            // Even when upgrading a split legacy store, never fall back to a new active list plus an old trash list.
            publish(previous, encode(before))
        }
        if (current?.primary == false) preserveDamagedPrimary()
        publish(file, bytes)
    }

    fun load(): List<Entry> = synchronized(LOCK) { stored()?.state?.active.orEmpty() }

    /** Compatibility for direct active-list callers; preserve trash if the file already has a bundle. */
    fun save(entries: List<Entry>) = synchronized(LOCK) {
        val current = stored()
        val before = current?.state?.let { if (current.bundle) it else it.copy(active = it.active.distinctBy(Entry::id)) } ?: State()
        persist(current, before, before.copy(active = entries))
    }

    internal fun readState(legacy: MemoryStore): State = synchronized(LOCK) { snapshot(stored(), legacy) }

    internal fun <T> update(legacy: MemoryStore, change: (State) -> Pair<State, T>): T = synchronized(LOCK) {
        val current = stored()
        val before = snapshot(current, legacy)
        val (next, result) = change(before)
        if (next != before) persist(current, before, next)
        result
    }

    /** Purge explicit trash and both automatic fallback copies, not exported or quarantined records. */
    internal fun purge(legacy: MemoryStore): Int = synchronized(LOCK) {
        val current = stored()
        val before = snapshot(current, legacy)
        if (current == null && !legacy.hasCopies()) return@synchronized 0
        val emptied = encode(before.copy(trash = emptyList()))
        // First establish a good unchanged primary if we are reading a predecessor or importing legacy files.
        if (current?.primary != true || !current.bundle) persist(current, before, before)
        legacy.eraseLegacyCopies()
        eraseLegacyArchives()
        // A failure before the final replacement still leaves the old authoritative primary in place.
        publish(previous, emptied)
        publish(file, emptied)
        before.trash.size
    }

    private fun eraseLegacyArchives() {
        val dir = requireNotNull(file.absoluteFile.parentFile)
        val suffix = Regex("^(primary|previous)-[0-9a-f]{64}$")
        checkNotNull(dir.listFiles()) { "Cannot inspect migrated memory copies." }.filter {
            it.name.startsWith(legacyArchivePrefix) && suffix.matches(it.name.removePrefix(legacyArchivePrefix))
        }.forEach { Files.deleteIfExists(it.toPath()) }
    }

    private fun eraseLegacyCopies() {
        val old = stored() ?: return
        val empty = SecureJson.encode("[]")
        if (!old.primary) preserveDamagedPrimary()
        publish(previous, empty)
        publish(file, empty)
    }
}
