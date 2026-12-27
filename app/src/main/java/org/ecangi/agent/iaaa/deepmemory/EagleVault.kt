package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.learning.ExperienceInbox
import org.ecangi.agent.iaaa.learning.ExperienceStore
import java.io.File

/**
 * Memory unification (plan step 3): one store for every memory record on the phone. Each record is one named
 * document, sealed with the phone's key before it reaches the vault, so the vault itself never holds plain text.
 * A write keeps the previous sealed version beside the new one (replaces the ".prev" file), and an unreadable record
 * is moved to a side table, never deleted. The Android implementation is one SQLite database ([SqliteVault]).
 */
interface EagleVault {
    companion object {
        /** 512 KB slices: far below Android's 2 MB cursor window, whatever else the row holds. */
        const val SLICE = 512 * 1024
        /** Pure: 1-based (start, size) slices covering [length] bytes, for SQLite substr(). */
        fun slices(length: Long): List<Pair<Long, Int>> =
            (0 until length step SLICE.toLong()).map { from -> (from + 1) to minOf(SLICE.toLong(), length - from).toInt() }
    }
    class Row(val body: ByteArray, val prev: ByteArray?)
    class Aside(val id: Long, val name: String, val at: Long, val reason: String)

    /** The app directory whose memory files are served by this vault. */
    val root: File

    fun load(name: String): Row?
    /** One atomic step: the current body becomes the previous version. */
    fun store(name: String, body: ByteArray)
    /** Several records in one transaction: all are written or none (used by migration). */
    fun storeAll(rows: Map<String, ByteArray>)
    /** Moves the record to the side table (kept for review) and removes it from use. */
    /**
     * C1-AUD-06: in ONE transaction, keeps the damaged current body aside (never deleted) and stores [body] with
     * [lastGood] as its previous version, so the last good version is never replaced by the damaged one.
     */
    /** C2 (11): what was set aside, for the owner to review (newest first). */
    fun asideRows(): List<EagleVault.Aside>
    fun asideBody(id: Long): ByteArray?
    /** The owner's explicit choice only: removes one kept row for good. */
    fun dropAside(id: Long)

    fun replaceDamaged(name: String, body: ByteArray, lastGood: ByteArray)

    /**
     * [store], or [replaceDamaged] when [lastGood] is given, whose transaction ends only if [gate] allows it at that
     * moment (AL-01-R1). false = it was refused and the record is as it was.
     */
    fun storeWhen(name: String, body: ByteArray, lastGood: ByteArray?, gate: CommitGate): Boolean

    fun setAside(name: String, reason: String)
    /** When the record was last set aside (epoch ms), or null. */
    fun lastAsideAt(name: String): Long?
    fun names(): Set<String>
    /** Deletes a record outright. Only for an explicit reset (tests, owner's full erase); stores never call it. */
    fun remove(name: String)
}

/** Which memory files the vault serves. Task, schedule, stop and replay-fence state stay in their own files (EAG-020). */
object VaultRouting {
    const val DATABASE = "eagle_vault.db"

    /** A row holding the database's own identity; never a memory record (not in [ROUTED]). */
    const val IDENTITY = "__eagle_vault_identity"

    val ROUTED: Set<String> = setOf(
        "deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "sovereign_memory.json",
        "sovereign_memory_trash.json", "projects.json", "usage.json", "source_ledger.json", "improvement_log.json",
        "improvement_decisions.json"
    )

    /** Sealed files outside the vault that a copy must carry. He decides about a lost one, as about a vault record. */
    private val FILES = listOf(ExperienceStore.FILE_NAME, ExperienceInbox.FILE_NAME, "schedules.json")

    /** Ends the name of a file that was set aside because neither of its versions opened. */
    const val LOST = "-lost"

    /** Those of [FILES] lost after [decided], the time of his last decision about lost records. */
    fun lostFiles(root: File, decided: Long): List<String> = FILES.filter { lastLost(File(root, it)) > decided }

    /** When [file] was last lost, by the names of what was set aside (0 = never). */
    private fun lastLost(file: File): Long {
        val lost = Regex(Regex.escape(file.name) + """(?:\.prev)?\.damaged-(\d+)""" + LOST)
        val beside = file.parentFile?.list().orEmpty()
        return beside.maxOfOrNull { lost.matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() ?: 0 } ?: 0
    }

    /** The time a loss of [file] is kept under: never one already used, so nothing set aside is replaced. */
    fun lostAt(file: File, now: Long): Long = maxOf(now, lastLost(file) + 1)

    /** The latest loss of anything he decides about. His decision covers it even if the clock was set back since. */
    fun lastLoss(root: File, vault: EagleVault?): Long =
        maxOf(FILES.maxOf { lastLost(File(root, it)) }, ROUTED.maxOf { vault?.lastAsideAt(it) ?: 0 })

    /** The vault name of [file], or null when the file is not a routed memory file under [root]. */
    fun nameOf(root: File, file: File): String? {
        val base = root.canonicalFile
        val target = file.canonicalFile
        if (!target.path.startsWith(base.path + File.separator)) return null
        val relative = target.path.substring(base.path.length + 1).replace(File.separatorChar, '/')
        return relative.takeIf { it in ROUTED }
    }

    /** Files that belong to a legacy store (the primary and its write companions). */
    fun companions(file: File): List<File> =
        listOf("", ".prev", ".tmp", ".prev.tmp", ".bak", ".new").map { File(file.path + it) }
}

/** The vault on the phone: one SQLite database in the app's private storage, holding only sealed records. */
class SqliteVault private constructor(override val root: File, private val db: android.database.sqlite.SQLiteDatabase) : EagleVault {
    companion object {
        fun open(context: android.content.Context): SqliteVault = open(context, VaultRouting.DATABASE, context.applicationContext.filesDir)

        /** A separate database serving a separate directory (tests). */
        fun open(context: android.content.Context, database: String, root: File): SqliteVault {
            val app = context.applicationContext
            val path = app.getDatabasePath(database)
            // A file that is not an SQLite database at all is moved aside before the library touches it.
            if (path.isFile && path.length() > 0 && !isSqlite(path)) setAside(path)
            return runCatching { SqliteVault(root, helper(app, database).writableDatabase) }.getOrElse { first ->
                // Corruption found while opening: the handler has moved the file aside; open once more on a fresh file.
                // Android 8 may find it while it sets the language and wraps it, and then asks no handler.
                if (path.exists() && corrupt(first)) setAside(path)
                if (path.exists()) throw first
                SqliteVault(root, helper(app, database).writableDatabase)
            }
        }

        internal fun corrupt(e: Throwable): Boolean =
            generateSequence(e) { it.cause }.take(CAUSES).any { it is android.database.sqlite.SQLiteDatabaseCorruptException }

        private const val CAUSES = 8
        private val HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        private const val REPLACED_DAMAGED = "damaged body kept; replaced over the last good version"

        /** Set when a damaged database was moved aside and a fresh one created; read once by the installer. */
        @Volatile private var replacedDamaged = false
        fun consumeReplacedDamaged(): Boolean = replacedDamaged.also { replacedDamaged = false }

        private fun isSqlite(path: File): Boolean = runCatching {
            java.io.FileInputStream(path).use { input -> val head = ByteArray(HEADER.size); input.read(head) == HEADER.size && head.contentEquals(HEADER) }
        }.getOrDefault(false)

        /** Never deleted: the database and its journal files are renamed beside themselves and the owner is told. */
        private fun setAside(path: File) {
            val parts = listOf("", "-journal", "-wal", "-shm")
            val now = StorageRecovery.freeTime(path, ".corrupt-", parts = parts)
            parts.map { File(path.path + it) }.filter { it.exists() }
                .forEach { check(it.renameTo(File(it.path + ".corrupt-$now"))) { "cannot set aside ${it.name}" } }
            replacedDamaged = true
            SecureJson.setAside = VaultRouting.DATABASE
        }

        private fun helper(app: android.content.Context, database: String): android.database.sqlite.SQLiteOpenHelper {
            // Android's default handler DELETES a corrupt database; this one closes it and moves it aside instead.
            val keepCorrupt = android.database.DatabaseErrorHandler { db ->
                if (db.isOpen) runCatching { db.close() }
                setAside(File(db.path))
            }
            return object : android.database.sqlite.SQLiteOpenHelper(app, database, null, 1, keepCorrupt) {
                override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
                    db.execSQL("CREATE TABLE docs (name TEXT PRIMARY KEY NOT NULL, body BLOB NOT NULL, prev BLOB, updated INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE aside (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, body BLOB, prev BLOB, " +
                        "at INTEGER NOT NULL, reason TEXT NOT NULL)")
                }
                override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, old: Int, new: Int) = Unit
            }
        }
    }

    /** SQLite's own check of the whole file: "ok", or what is wrong. */
    internal fun integrity(): List<String> = db.rawQuery("PRAGMA quick_check(8)", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }

    /**
     * Owner's phone, Dec 11 2026: «Row too big to fit into CursorWindow» once a conversation grew past Android's 2 MB
     * cursor limit, so the whole stored file became unreadable. Blobs are now read in slices well under that limit.
     */
    private fun blob(table: String, column: String, where: String, args: Array<String>): ByteArray? {
        val length = db.rawQuery("SELECT length($column), $column IS NULL FROM $table WHERE $where", args).use { c ->
            if (!c.moveToFirst() || c.getInt(1) == 1) null else c.getLong(0) } ?: return null
        val out = java.io.ByteArrayOutputStream(length.toInt())
        for ((start, size) in EagleVault.slices(length)) db.rawQuery("SELECT substr($column, $start, $size) FROM $table WHERE $where", args)
            .use { c -> check(c.moveToFirst()) { "row vanished while reading" }; out.write(c.getBlob(0)) }
        return out.toByteArray()
    }

    override fun load(name: String): EagleVault.Row? {
        val body = blob("docs", "body", "name = ?", arrayOf(name)) ?: return null
        return EagleVault.Row(body, blob("docs", "prev", "name = ?", arrayOf(name)))
    }

    override fun store(name: String, body: ByteArray) = storeAll(mapOf(name to body))

    override fun storeAll(rows: Map<String, ByteArray>) = inTransaction {
        val now = System.currentTimeMillis()
        rows.forEach { (name, body) ->
            val values = android.content.ContentValues().apply {
                put("name", name); put("body", body); put("updated", now)
                load(name)?.body?.let { put("prev", it) } ?: putNull("prev")
            }
            check(db.insertWithOnConflict("docs", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                "vault write failed for $name"
            }
        }
    }

    override fun setAside(name: String, reason: String) = inTransaction {
        val row = load(name) ?: return@inTransaction
        val values = android.content.ContentValues().apply {
            put("name", name); put("body", row.body); row.prev?.let { put("prev", it) } ?: putNull("prev")
            put("at", SecureJson.lossTime()); put("reason", reason)
        }
        check(db.insert("aside", null, values) != -1L) { "vault could not set $name aside" }
        db.delete("docs", "name = ?", arrayOf(name))
    }

    override fun replaceDamaged(name: String, body: ByteArray, lastGood: ByteArray) = inTransaction {
        val now = System.currentTimeMillis()
        load(name)?.let { row ->
            val kept = android.content.ContentValues().apply {
                put("name", name); put("body", row.body); row.prev?.let { put("prev", it) } ?: putNull("prev")
                put("at", now); put("reason", REPLACED_DAMAGED)
            }
            check(db.insert("aside", null, kept) != -1L) { "vault could not keep the damaged $name" }
        }
        val values = android.content.ContentValues().apply { put("name", name); put("body", body); put("prev", lastGood); put("updated", now) }
        check(db.insertWithOnConflict("docs", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
            "vault write failed for $name"
        }
    }

    override fun asideRows(): List<EagleVault.Aside> =
        db.rawQuery("SELECT id, name, at, reason FROM aside ORDER BY at DESC, id DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(EagleVault.Aside(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3))) }
        }

    override fun asideBody(id: Long): ByteArray? = blob("aside", "body", "id = ?", arrayOf(id.toString()))

    override fun dropAside(id: Long) = inTransaction { db.delete("aside", "id = ?", arrayOf(id.toString())) }

    /** Only records set aside for the owner count (a damaged body kept while recovering does not block the record). */
    override fun lastAsideAt(name: String): Long? =
        db.rawQuery("SELECT MAX(at) FROM aside WHERE name = ? AND reason != '$REPLACED_DAMAGED'", arrayOf(name)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }

    override fun names(): Set<String> =
        db.rawQuery("SELECT name FROM docs", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    override fun remove(name: String) = inTransaction { db.delete("docs", "name = ?", arrayOf(name)) }

    /** The changes of [store] nest in this transaction, so they take effect only when it ends. */
    override fun storeWhen(name: String, body: ByteArray, lastGood: ByteArray?, gate: CommitGate): Boolean {
        db.beginTransaction()
        var ended = false
        try {
            if (lastGood == null) store(name, body) else replaceDamaged(name, body, lastGood)
            return gate.commit { db.setTransactionSuccessful(); ended = true; db.endTransaction() }
        } finally {
            if (!ended) db.endTransaction()
        }
    }

    private fun inTransaction(block: () -> Unit) {
        db.beginTransaction()
        try { block(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
}
