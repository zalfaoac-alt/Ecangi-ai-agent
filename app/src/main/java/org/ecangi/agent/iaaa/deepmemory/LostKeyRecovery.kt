package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import java.io.File

/**
 * The phone's memory key is gone (Android wiped it), so nothing it sealed can be opened by anyone. Memory comes back
 * from a backup and one of the owner's credentials. Before that, everything sealed with the lost key is moved together
 * into one folder: never deleted, never mixed with what is restored.
 */
internal object LostKeyRecovery {
    private const val KEPT = "lost-key-"
    private const val MIGRATED = ".migrated-"
    private const val SEALED_HEAD = 6
    private val databases = listOf("eagle_facts.db", "eagle_archive.db", "facts-key.enc", "archive-key.enc",
        "facts-rows.created")

    /** Pure file work: moves what the lost key sealed out of [files], [noBackup] and [db] into one folder. */
    fun setAside(files: File, noBackup: File, db: File, now: Long): Int {
        val kept = File(files, KEPT + now)
        val memory = files.walkTopDown().onEnter { it.name != "memory-backups" && !it.name.startsWith(KEPT) }
            .filter { it.isFile && (sealed(it) || MIGRATED in it.name || it.name == VaultState.FILE) }.toList()
        val stores = noBackup.listFiles().orEmpty().filter { f -> databases.any { f.name.startsWith(it) } }
        val vault = db.listFiles().orEmpty().filter { it.name.startsWith(VaultRouting.DATABASE) }
        return move(memory, files, File(kept, "files")) + move(stores, noBackup, File(kept, "no-backup")) +
            move(vault, db, File(kept, "databases"))
    }

    private fun sealed(f: File): Boolean = f.inputStream().use { input ->
        val head = ByteArray(SEALED_HEAD)
        input.read(head) == SEALED_HEAD && MemoryCrypto.isSealed(head)
    }

    private fun move(from: List<File>, root: File, to: File): Int = from.onEach { f ->
        val target = File(to, f.relativeTo(root).path)
        check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true && f.renameTo(target)) {
            "could not set ${f.name} aside; nothing was deleted"
        }
    }.size

    /**
     * Only when the key is really gone, and only after [backup] was opened with [secret]: he never lets go of the old
     * files before a working way back is in his hand. Eagle must then start again; the restore follows as on a new phone.
     */
    fun prepare(context: Context, backup: ByteArray, secret: CharArray): Int {
        DeviceKey.init(context)
        DeviceKey.get()
        check(DeviceKey.lost) { "the phone's memory key is present; nothing to recover" }
        MemoryRestoreInput.parse(MemoryBackup.openBytes(backup, secret))
        SecureJson.vault = null
        val moved = setAside(context.filesDir, context.noBackupFilesDir,
            checkNotNull(context.getDatabasePath(VaultRouting.DATABASE).parentFile), System.currentTimeMillis())
        check(RecoveryKeyring.setAside(context)) { "the settings could not be saved" }
        DeviceKey.startOverAfterLoss(emptyList())
        return moved
    }
}
