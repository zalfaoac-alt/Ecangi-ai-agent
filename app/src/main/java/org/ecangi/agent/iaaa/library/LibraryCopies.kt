package org.ecangi.agent.iaaa.library

import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.FolderPlace
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupSlots
import org.ecangi.agent.iaaa.deepmemory.PhonePlace
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.ecangi.agent.iaaa.perf.PhoneRoom

/** Where the library's copies lie, how the last run went, and the trial that they really come back. */
internal object LibraryCopies {
    enum class Trouble { NO_CREDENTIAL, PHONE_FULL, FAILED }

    /** [outside]: the copies lie in a folder he chose, not only inside Eagle. */
    data class State(val okAt: Long, val parts: Int, val outside: Boolean, val trouble: Trouble?, val provenAt: Long)

    private const val PREFS = "eagle_library"
    private val turn = Mutex()

    fun state(context: Context): State = prefs(context).run {
        State(getLong("ok", 0), getInt("parts", 0), places(context).keys.any { it != BackupTarget.PHONE },
            getString("trouble", null)?.let { t -> Trouble.entries.firstOrNull { it.name == t } }, getLong("proven", 0))
    }

    /** Pure: a missing credential needs him; a full phone or a folder out of reach may be over at the next try. */
    fun again(trouble: Trouble?): Boolean = trouble != null && trouble != Trouble.NO_CREDENTIAL

    /** With every timed copy of the memory, and when he asks. True when every place holds all of it, read back. */
    suspend fun run(context: Context, now: Long = System.currentTimeMillis()): Boolean = withContext(Dispatchers.IO) {
        turn.withLock {
        val trouble = runCatching { write(context, now) }.getOrElse { e ->
            if (e !is java.lang.Exception || e is CancellationException) throw e
            if (PhoneRoom.isFull(e)) Trouble.PHONE_FULL else Trouble.FAILED
        }
        prefs(context).edit().putString("trouble", trouble?.name).apply()
        trouble == null
    } }

    private fun write(context: Context, now: Long): Trouble? {
        val library = ResearchLibrary.of(context)
        val ring by lazy { RecoveryKeyring.of(context).state() }
        return when {
            library.empty() && state(context).parts == 0 -> null
            MemoryBackup.held(context) -> Trouble.FAILED
            else -> when (val open = ring) { null -> Trouble.NO_CREDENTIAL; else -> written(context, library, open, now) }
        }
    }

    private fun written(context: Context, library: ResearchLibrary, ring: RecoveryKeyring.State, now: Long): Trouble? {
        LibraryBackup.assign(library)
        // One folder that cannot be reached never keeps the other one from its copy.
        val done = places(context).values.map { place -> runCatching { LibraryBackup.write(library, ring, place()) } }
        done.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        if (!done.all { it.getOrThrow().whole }) return Trouble.FAILED
        prefs(context).edit().putLong("ok", now).putInt("parts", done.maxOf { it.getOrThrow().parts }).apply()
        return null
    }

    /**
     * Opens the copies with what he typed, as a new phone would, and compares them with the library. Writes nothing.
     */
    suspend fun trial(context: Context, secret: CharArray, now: Long = System.currentTimeMillis()): Pair<Int, Int> =
        withContext(Dispatchers.IO) { turn.withLock {
            try {
                val library = ResearchLibrary.of(context)
                val all = library.all().size
                // The weakest place counts: a good copy in one folder says nothing about the other.
                val proven = places(context).values.minOf { LibraryBackup.proven(library, LibraryBackup.read(
                    it(), secret)) }
                if (all > 0 && proven == all) prefs(context).edit().putLong("proven", now).apply()
                proven to all
            } finally { secret.fill('\u0000') }
        } }

    /** From a folder he chose, or from the copies inside Eagle. */
    suspend fun restore(context: Context, tree: Uri?, secret: CharArray): LibraryBackup.Restored? =
        withContext(Dispatchers.IO) { turn.withLock {
            try {
                val read = LibraryBackup.read(if (tree == null) inside(context) else FolderPlace(context, tree), secret)
                if (read.files == 0 || read.foreign == read.files) null
                else LibraryBackup.restore(ResearchLibrary.of(context), read)
            } finally { secret.fill('\u0000') }
        } }

    /**
     * The folders he chose for his memory; only without one, a copy inside Eagle. Two cloud files cannot hold many
     * parts.
     */
    private fun places(context: Context): Map<BackupTarget, () -> MemoryBackupSlots.Place> {
        val ledger = BackupLedger(context)
        val folders = listOf(BackupTarget.FOLDER, BackupTarget.SECOND_FOLDER).mapNotNull { target ->
            ledger.uris(target).firstOrNull()?.let {
                uri -> target to { FolderPlace(context, uri) as MemoryBackupSlots.Place } }
        }
        return if (folders.isNotEmpty()) folders.toMap() else mapOf(BackupTarget.PHONE to { inside(context) })
    }

    private fun inside(context: Context) = PhonePlace(File(context.filesDir, "memory-backups/library"))

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
