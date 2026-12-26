package org.ecangi.agent.iaaa.improve

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption

/** Separate trusted anchor authority must supply durable authenticated compare-and-set (not part of candidate data). */
internal interface HistoryAnchorAuthority {
    fun read(): ImprovementHistory.Anchor?
    fun seal(expected: ImprovementHistory.Anchor?, next: ImprovementHistory.Anchor): Boolean
}

/**
 * Isolated synthetic/evidence-only archive. Never stores prompts, memory, credentials or approval proof.
 * Snapshot first, fsync, then independently seal the anchor; interruption before sealing leaves the last
 * accepted snapshot readable. Never repair from untrusted local bytes. No production wiring.
 */
internal class AnchoredFileJournal(private val directory: File, private val authority: HistoryAnchorAuthority) : HistoryJournal {
    private val root = directory.toPath()
    private val maxBytes = 8 * 1024 * 1024
    private val maxArchiveBytes = 32L * 1024 * 1024

    /** Explicit pristine bootstrap only. An absent anchor with any existing archive file is not pristine. */
    @Synchronized
    fun initialize(initial: ImprovementHistory): Boolean = safely {
        if (initial.records.size != 1 || authority.read() != null || !isDirectory() ||
            directory.list()?.isNotEmpty() != false) return@safely false
        writeSnapshot(initial) && authority.seal(null, initial.anchor)
    }

    @Synchronized
    override fun read(): HistoryJournal.Snapshot? = try {
        val anchor = authority.read()
        if (anchor == null || !isDirectory() || !validHead(anchor.head) || anchor.count !in 1..10000) null
        else {
            val file = root.resolve("${anchor.head}.json")
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) !in 1..maxBytes.toLong()) null
            else {
                val raw = JSONObject(String(Files.readAllBytes(file), Charsets.UTF_8))
                val rows = raw.getJSONArray("records")
                if (raw.getInt("schema") != 1 || rows.length() != anchor.count) null
                else {
                    val records = List(rows.length()) { decode(rows.getJSONObject(it)) }
                    ImprovementHistory.restore(records, anchor)?.let { HistoryJournal.Snapshot(it.records, it.anchor) }
                }
            }
        }
    } catch (_: Exception) { null }

    @Synchronized
    override fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean = safely {
        val current = read() ?: return@safely false
        if (current.anchor != expected || next.records.size != current.records.size + 1 ||
            next.records.dropLast(1) != current.records || ImprovementHistory.restore(next.records, next.anchor) == null)
            return@safely false
        writeSnapshot(next) && authority.seal(expected, next.anchor)
    }

    private fun isDirectory(): Boolean = Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
    private fun validHead(head: String): Boolean = head.length == 64 && head.all { it in '0'..'9' || it in 'a'..'f' }

    private fun writeSnapshot(history: ImprovementHistory): Boolean {
        val target = root.resolve("${history.anchor.head}.json")
        val array = JSONArray()
        history.records.forEach { array.put(encode(it)) }
        val bytes = JSONObject().put("schema", 1).put("records", array).toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > maxBytes) return false
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.size(target) == bytes.size.toLong() &&
                Files.readAllBytes(target).contentEquals(bytes)
        }
        val occupied = directory.listFiles()?.sumOf { it.length() } ?: return false
        if (occupied > maxArchiveBytes - bytes.size) return false
        val temporary = Files.createTempFile(root, ".pending-", ".json")
        try {
            FileOutputStream(temporary.toFile()).use { it.write(bytes); it.fd.sync() }
            // Hard link creates exactly one immutable name; it cannot overwrite an existing entry.
            // Filesystems that do not support this operation refuse the append.
            try { Files.createLink(target, temporary) }
            catch (_: java.nio.file.FileAlreadyExistsException) {
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) ||
                    Files.size(target) != bytes.size.toLong() || !Files.readAllBytes(target).contentEquals(bytes)) return false
            }
            FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
            return true
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun encode(row: ImprovementHistory.Entry): JSONObject = JSONObject()
        .put("kind", row.kind.name).put("parent", row.parent).put("timestamp", row.timestamp)
        .put("settings", row.settings?.let { JSONObject(it.fields()) } ?: JSONObject.NULL)
        .put("evidence", row.evidence).put("actor", row.actor).put("target", row.target).put("hash", row.hash)

    private fun decode(row: JSONObject): ImprovementHistory.Entry {
        val settings = if (row.isNull("settings")) null else {
            val s = row.getJSONObject("settings")
            val fields = s.keys().asSequence().associateWith { key ->
                val value = s.get(key)
                require(value is Int)
                value
            }
            requireNotNull(StrategySettings.parse(fields))
        }
        return ImprovementHistory.Entry(ImprovementHistory.Kind.valueOf(row.getString("kind")), row.getString("parent"),
            row.getLong("timestamp"), settings, row.getString("evidence"), row.getString("actor"), row.getString("target"), row.getString("hash"))
    }

    private fun safely(operation: () -> Boolean): Boolean = try { operation() } catch (_: Exception) { false }
}
