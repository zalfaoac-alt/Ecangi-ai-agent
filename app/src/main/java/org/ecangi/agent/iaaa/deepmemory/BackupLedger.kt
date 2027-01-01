package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import java.io.File

/** Where copies can be. [OFFLINE] is a file he saves himself and keeps apart; Eagle does not update it. */
internal enum class BackupTarget { PHONE, FOLDER, SECOND_FOLDER, CLOUD, OFFLINE }

/** Why no copy could be made at all. One target that fails alone is reported on that target. */
internal enum class BackupProblem { NO_CREDENTIAL, RESTORE_PENDING, MEMORY_UNREADABLE, TOO_LARGE, NOT_COMPLETE, PHONE_FULL }

/** [okAt] = last copy read back and found exact; [failingSince] = first failure after it (0 = none). */
internal data class TargetStatus(val chosen: Boolean, val awayFromPhone: Boolean, val okAt: Long = 0,
                                 val failingSince: Long = 0,
                                 /** Where it is, to notice one place chosen twice. */
                                 val places: Set<String> = emptySet())

/** What the owner chose and how each target went, kept in the memory settings on this phone. */
internal class BackupLedger(private val prefs: SharedPreferences, private val files: File, private val app: Context?) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
        context.applicationContext.filesDir, context.applicationContext)

    companion object {
        private const val PREFS = "deepmemory"
        private const val SEPARATOR = "\n"
        private val LOCK = Any()
    }

    private fun place(t: BackupTarget) = if (t == BackupTarget.FOLDER) "backup_tree" else "backup_uri_${t.name}"

    fun uris(t: BackupTarget, choice: String? = choice(t)): List<Uri> =
        choice?.split(SEPARATOR)?.drop(1)?.filter { it.isNotBlank() }?.map(Uri::parse).orEmpty()

    /** What a copy that starts now belongs to: the number of his choice and the place. The same place again is new. */
    fun choice(t: BackupTarget): String? = synchronized(LOCK) {
        prefs.getString(place(t), null)?.takeIf { it.isNotBlank() }?.let { "${prefs.getLong("turn_${t.name}", 0)}$SEPARATOR$it" }
    }

    /** A new choice starts without the history of the old one. */
    fun choose(t: BackupTarget, uris: List<Uri>) = synchronized(LOCK) {
        require(uris.distinct().size == uris.size) { "one file chosen twice" }   // the choice before it stays
        prefs.edit().putString(place(t), uris.joinToString(SEPARATOR)).remove("ok_${t.name}").remove("bad_${t.name}")
            .remove("day_${t.name}").putLong("turn_${t.name}", prefs.getLong("turn_${t.name}", 0) + 1).apply()
    }

    /** Keeps the permission Android gave for his choice, also after a restart of the phone. */
    fun grant(t: BackupTarget, uris: List<Uri>) {
        uris.forEach {
            checkNotNull(app).contentResolver.takePersistableUriPermission(it,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val before = uris(t).map(Uri::toString)
        choose(t, uris)
        app?.let { FolderGrants.giveBack(it, before) }
    }

    fun status(t: BackupTarget): TargetStatus {
        val uris = uris(t)
        return TargetStatus(t == BackupTarget.PHONE || uris.isNotEmpty(),
            uris.isNotEmpty() && uris.all(BackupDistance::away),
            prefs.getLong("ok_${t.name}", 0), prefs.getLong("bad_${t.name}", 0),
            uris.map(BackupDistance::place).toSet())
    }

    /** The result of a copy made for [choice]. If he chose another place meanwhile, it says nothing about that one. */
    fun record(t: BackupTarget, ok: Boolean, now: Long, choice: String? = choice(t)) = synchronized(LOCK) {
        val current = t == BackupTarget.PHONE || !choice.isNullOrBlank() && choice == choice(t)
        if (current) prefs.edit().apply {
            if (ok) putLong("ok_${t.name}", now).remove("bad_${t.name}")
            else if (prefs.getLong("bad_${t.name}", 0) == 0L) putLong("bad_${t.name}", now)
        }.apply()
    }

    /** The dated copy already in place there: its day and its backup id. */
    fun day(t: BackupTarget): String? = prefs.getString("day_${t.name}", null)
    /** Only for the place it was written to: if he chose another meanwhile, that one has no dated copy yet. */
    fun day(t: BackupTarget, done: String, choice: String?) = synchronized(LOCK) {
        if (choice == choice(t)) prefs.edit().putString("day_${t.name}", done).apply()
    }

    var problem: BackupProblem?
        get() = prefs.getString("backup_problem", null)?.let { p -> BackupProblem.entries.firstOrNull { it.name == p } }
        set(value) {
            val since = if (value == null) 0L else problemSince.takeIf { it > 0 } ?: System.currentTimeMillis()
            prefs.edit().putString("backup_problem", value?.name).putLong("backup_problem_since", since).apply()
        }
    val problemSince get() = prefs.getLong("backup_problem_since", 0)

    var alertedAt: Long
        get() = prefs.getLong("backup_alerted", 0)
        set(value) = prefs.edit().putLong("backup_alerted", value).apply()

    /** The place of [choice], not of one he made meanwhile. */
    fun place(t: BackupTarget, choice: String?, id: ByteArray,
              held: Set<String> = emptySet()): MemoryBackupSlots.Place? {
        val uris = uris(t, choice)
        return when (t) {
            BackupTarget.PHONE -> phone
            BackupTarget.FOLDER, BackupTarget.SECOND_FOLDER ->
                uris.firstOrNull()?.let { FolderPlace(checkNotNull(app), it) }
            BackupTarget.CLOUD -> uris.takeIf { it.size == 2 }
                ?.let { (first, second) -> CloudPlace(checkNotNull(app), id, first, second, held) }
            BackupTarget.OFFLINE -> null
        }
    }

    val phone get() = PhonePlace(File(files, "memory-backups"))
}
