package org.ecangi.agent.iaaa

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/**
 * Explicit memory: everything saved is visible and erasable by the owner.
 * No size limit and no silent eviction. Deleting moves entries to a trash the owner can restore
 * from; only "empty trash", an explicit owner command, deletes for good.
 */
class SovereignMemory(
    private val store: MemoryStore,
    private val trashStore: MemoryStore = MemoryStore(File.createTempFile("memory-trash-", ".json").also { it.delete() })
) {
    data class Entry(
        val id: String,
        val key: String,
        val value: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    /** [deleted]: ids the owner permanently deleted here. They are intentionally absent from every backup, so a restore
     *  verifies them as deliberate exclusions, and never as missing records. */
    internal data class Snapshot(val active: List<Entry>, val trash: List<Entry>, val deleted: Set<String> = emptySet())

    internal suspend fun snapshotForBackup(): Snapshot = mutex.withLock {
        val recorded = trashStore.loadTrash().distinctBy { it.id }
        // C4-AUD-03: ids of notes the owner emptied from the trash are excluded from active notes; the record itself
        // (id only, no content) is never exported as a note.
        val archivedIds = recorded.mapTo(HashSet()) { it.id }
        Snapshot(store.loadActiveForBackup().filterNot { it.id in archivedIds }.distinctBy { it.id },
            recorded.filterNot { isTombstone(it) },
            recorded.filter { isTombstone(it) }.mapTo(HashSet()) { it.id })
    }

    /** Retains local decisions for known IDs, and never imports a trashed item as active. */
    internal suspend fun mergeBackup(snapshot: Snapshot) {
        ensureLoaded()
        mutex.withLock {
            // C4-AUD-03: a note the owner permanently deleted (its tombstone is kept) is never brought back by an
            // older backup.
            val existing = (entries.asSequence() + trash.asSequence()).map { it.id }.toHashSet()
            // C4-AUD-02: a secret in an imported note (an old backup) is not brought back into memory.
            fun clean(e: Entry) = !holdsSecret(e)
            // A deletion recorded in the backup is kept here as well (id only); a note still on this phone is never
            // removed.
            val tombstones = snapshot.deleted.filter { existing.add(it) }.map { Entry(it, TOMBSTONE, "", System.currentTimeMillis()) }
            val newTrash = trash + tombstones + snapshot.trash.filter { clean(it) && existing.add(it.id) }
            val newActive = entries + snapshot.active.filter { clean(it) && existing.add(it.id) }
            if (newTrash != trash) { trashStore.save(newTrash); trash = newTrash }
            if (newActive != entries) { store.save(newActive); entries = newActive }
        }
    }

    private val mutex = Mutex()
    private var entries: List<Entry> = emptyList()
    private var trash: List<Entry> = emptyList()
    @Volatile private var loaded = false

    private suspend fun ensureLoaded() {
        if (loaded) return
        mutex.withLock {
            if (!loaded) {
                val removed = trashStore.loadTrash().distinctBy { it.id }
                val active = store.load()
                val removedIds = removed.mapTo(HashSet()) { it.id }
                // A durable trash record is authoritative over any duplicate active copy left by interruption.
                entries = active.filterNot { it.id in removedIds }
                trash = removed
                loaded = true
            }
        }
    }

    /** C4-AUD-02: a password, key, token or card number is never kept in memory (it belongs in the credential store). */
    class SecretRefused : IllegalArgumentException("looks like a password, key, token or card number: never kept in memory")

    companion object {
        /** C4-AUD-03: the trash record of a note emptied for good. It carries no content and is never shown or exported. */
        internal const val TOMBSTONE = "\u0001permanently-deleted"
        internal fun isTombstone(e: Entry) = e.key == TOMBSTONE

        /**
         * C4-AUD-02: a note that still holds a secret in clear. Masked spans ("•••") are removed before the check, so a
         * record with a masked secret and a second clear secret in the same text is still refused, while a record whose
         * only secret is masked is kept. Credential labels (api key, access token…) count as secrets too.
         */
        fun holdsSecret(e: Entry): Boolean {
            // A masked span is removed together with the separator before it, so "password: •••" leaves no label
            // value behind.
            val clear = (e.key + ": " + e.value).replace(Regex("[:=،,]?\\s*•••"), " ")
            // A structured note key labels its value even when that value has no recognizable token shape.
            val named = org.ecangi.agent.iaaa.deepmemory.SecretFilter.isCredentialLabel(e.key) ||
                org.ecangi.agent.iaaa.deepmemory.BackupSecretValues.credentialField(e.key)
            if (named && e.value.replace("•••", "").isNotBlank()) return true
            return org.ecangi.agent.iaaa.deepmemory.SecretFilter.isSecret(clear) ||
                org.ecangi.agent.iaaa.deepmemory.BackupSecretValues.text(clear) != clear
        }
    }

    suspend fun remember(key: String, value: String): Entry {
        if (holdsSecret(Entry("", key, value))) throw SecretRefused()
        ensureLoaded()
        return mutex.withLock {
            // P5 (owner, Dec 10 2026): a new value for the same key replaces the old one; the old one goes to the trash
            // (restorable), so recall never returns two conflicting values for one key.
            moveToTrash { it.key == key }
            val entry = Entry(UUID.randomUUID().toString(), key, value)
            val next = entries + entry
            store.save(next)
            entries = next
            entry
        }
    }

    suspend fun recall(key: String): List<Entry> {
        ensureLoaded()
        return mutex.withLock { entries.filter { it.key == key } }
    }

    suspend fun recallAll(): List<Entry> {
        ensureLoaded()
        return mutex.withLock { entries.toList() }
    }

    /** Moves matching entries to the trash; returns how many moved. */
    private fun moveToTrash(match: (Entry) -> Boolean): Int {
        val moving = entries.filter(match)
        if (moving.isEmpty()) return 0
        // Once the trash record is durable, hide it even if active-file cleanup is interrupted.
        val nextTrash = (trash + moving).distinctBy { it.id }
        trashStore.save(nextTrash)
        trash = nextTrash
        val movedIds = moving.mapTo(HashSet()) { it.id }
        entries = entries.filterNot { it.id in movedIds }
        store.save(entries)
        return moving.size
    }

    suspend fun forget(id: String): Boolean {
        ensureLoaded()
        return mutex.withLock { moveToTrash { it.id == id } > 0 }
    }

    suspend fun forgetKey(key: String): Int {
        ensureLoaded()
        return mutex.withLock { moveToTrash { it.key == key } }
    }

    suspend fun clear(): Int {
        ensureLoaded()
        return mutex.withLock { moveToTrash { true } }
    }

    suspend fun trashed(): List<Entry> {
        ensureLoaded()
        return mutex.withLock { trash.filterNot { isTombstone(it) } }
    }

    suspend fun restore(id: String): Boolean {
        ensureLoaded()
        return mutex.withLock {
            val item = trash.firstOrNull { it.id == id && !isTombstone(it) } ?: return@withLock false
            val active = entries.filterNot { it.id == item.id } + item
            val remaining = trash.filterNot { it.id == item.id }
            store.save(active)
            trashStore.save(remaining)
            entries = active
            trash = remaining
            true
        }
    }

    /** Permanent deletion: only from the owner's explicit "Empty trash" command. */
    suspend fun emptyTrash(): Int {
        ensureLoaded()
        return mutex.withLock {
            val visible = trash.filterNot { isTombstone(it) }
            if (visible.isEmpty()) return@withLock 0
            // Clean any stale active duplicates before forgetting the trash decisions that hide them.
            store.save(entries)
            // C4-AUD-03: the content goes; the decision stays as an id-only tombstone so an older backup cannot
            // revive it.
            val tombstones = trash.filter { isTombstone(it) } + visible.map { Entry(it.id, TOMBSTONE, "", it.timestamp) }
            trashStore.save(tombstones.distinctBy { it.id })
            trash = tombstones.distinctBy { it.id }
            visible.size
        }
    }

    suspend fun count(): Int {
        ensureLoaded()
        return mutex.withLock { entries.size }
    }
}
