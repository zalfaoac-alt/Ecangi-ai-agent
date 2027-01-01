package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import androidx.annotation.VisibleForTesting
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * The phone's memory key is gone (Android wiped it), so nothing it sealed can be opened by anyone. Memory comes back
 * from a backup and one of the owner's credentials. Before that, everything sealed with the lost key is moved together
 * into one folder: never deleted, never mixed with what is restored.
 *
 * Every step is written down first ([LostKeyJournal]). If the app dies anywhere, the next start finishes the same steps
 * into the same folder before any store is opened ([resume]). From the first step until a backup was restored and
 * verified, recovery is reported as unfinished and no backup is written, so an empty memory never replaces a good copy.
 */
internal object LostKeyRecovery {
    private const val KEPT = "lost-key-"
    private const val MIGRATED = ".migrated-"
    private const val SEALED_HEAD = 6
    private val databases = listOf("eagle_facts.db", "eagle_archive.db", "facts-key.enc", "archive-key.enc",
        "facts-rows.created")
    /** Files that are not sealed but describe the memory being set aside. */
    private val state = setOf(VaultState.FILE, "memory-restore-progress", "memory-restore-progress.new")

    /** Tests stop the app here: "files:1" is after the first file moved, "ring", "key", "new-key" before that step. */
    @VisibleForTesting @Volatile internal var at: (String) -> Unit = {}

    /** Pure file work: moves what the lost key sealed out of [files], [noBackup] and [db] into one folder. */
    fun setAside(files: File, noBackup: File, db: File, now: Long): Int {
        val kept = File(files, KEPT + now)
        val memory = files.walkTopDown().onEnter { it.name != "memory-backups" && !it.name.startsWith(KEPT) }
            .filter { it.isFile && (sealed(it) || MIGRATED in it.name || it.name in state) }.toList()
        val stores = noBackup.walkTopDown()
            .filter { f -> f.isFile && (sealed(f) || f.parentFile == noBackup && databases.any(f.name::startsWith)) }
            .toList()
        val vault = db.listFiles().orEmpty().filter { it.name.startsWith(VaultRouting.DATABASE) }
        return move(memory, files, File(kept, "files")) + move(stores, noBackup, File(kept, "no-backup")) +
            move(vault, db, File(kept, "databases"))
    }

    private fun sealed(f: File): Boolean = f.inputStream().use { input ->
        val head = ByteArray(SEALED_HEAD)
        input.read(head) == SEALED_HEAD && MemoryCrypto.isSealed(head)
    }

    private fun move(from: List<File>, root: File, to: File): Int {
        val touched = mutableSetOf<File>()
        from.forEachIndexed { n, f ->
            val target = free(File(to, f.relativeTo(root).path))
            check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true && f.renameTo(target)) {
                "could not set ${f.name} aside; nothing was deleted"
            }
            touched += setOfNotNull(f.parentFile, target.parentFile)
            at("${to.name}:${n + 1}")
        }
        // The next step is written down only after these moves would survive a power cut.
        touched.forEach { dir -> FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } }
        return from.size
    }

    /** A rename replaces what is there, so a second file of the same name gets a name of its own. */
    private fun free(wanted: File): File =
        if (!wanted.exists()) wanted
        else generateSequence(1) { it + 1 }.map { File("${wanted.path}.again-$it") }.first { !it.exists() }

    /**
     * Only when the key is really gone, and only after [backup] was opened with [secret]: he never lets go of the old
     * files before a working way back is in his hand. Eagle then starts again; the restore is as on a new phone.
     */
    fun prepare(context: Context, backup: ByteArray, secret: CharArray): Int {
        DeviceKey.init(context)
        DeviceKey.get()
        check(DeviceKey.lost) { "the phone's memory key is present; nothing to recover" }
        require(MemoryCrypto.isBackup(backup)) { "only an encrypted Eagle backup proves a credential" }
        val input = MemoryRestoreInput.parse(MemoryBackup.openBytes(backup, secret))
        SecureJson.vault = null
        val journal = LostKeyJournal(context.filesDir)
        val step = journal.read()?.takeIf { it.phase != LostKeyJournal.Phase.AWAITING_RESTORE }
            ?: LostKeyJournal.Step(LostKeyJournal.Phase.MOVING, System.currentTimeMillis(), input.empty)
                .also(journal::write)
        return finish(context, journal, step)
    }

    /**
     * At every start, before a store is opened: finishes a preparation the owner had authorized and the app did not
     * live to complete. true = nothing is half done. false = it could not be finished now; memory stays closed.
     */
    fun resume(context: Context): Boolean {
        val journal = LostKeyJournal(context.filesDir)
        val step = journal.read()?.takeIf { it.phase != LostKeyJournal.Phase.AWAITING_RESTORE } ?: return true
        return runCatching { finish(context, journal, step) }
            .onFailure { runCatching { android.util.Log.e("EagleRecovery", "preparation not finished", it) } }.isSuccess
    }

    private fun finish(context: Context, journal: LostKeyJournal, step: LostKeyJournal.Step): Int {
        val moved = setAside(context.filesDir, context.noBackupFilesDir,
            checkNotNull(context.getDatabasePath(VaultRouting.DATABASE).parentFile), step.since)
        at("ring")
        check(RecoveryKeyring.setAside(context, step.since)) { "the settings could not be saved" }
        at("key")
        if (step.phase == LostKeyJournal.Phase.MOVING) journal.write(step.copy(phase = LostKeyJournal.Phase.NEW_KEY))
        DeviceKey.startOverAfterLoss(emptyList())
        at("new-key")
        if (step.nothingToRestore) journal.clear()
        else journal.write(step.copy(phase = LostKeyJournal.Phase.AWAITING_RESTORE))
        return moved
    }

    /** The old memory was set aside, or is being set aside, and no backup has been restored and verified since. */
    fun unfinished(context: Context): Boolean = LostKeyJournal(context.filesDir).read() != null

    /** Only after a restore was verified and committed. */
    fun restored(context: Context) = LostKeyJournal(context.filesDir).clear()
}
