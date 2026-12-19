package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.composio.GmailPrivacyMask
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/** Phone-local encrypted storage. Rescans and restores only add records; owner decisions are not overwritten. */
internal class PromiseStore(dir: File) {
    private val file = File(dir, FILE_NAME)

    fun load(): List<PromiseRecord> = synchronized(lock) { read() }

    fun merge(records: List<PromiseRecord>): Int = synchronized(lock) {
        if (records.isEmpty()) return@synchronized 0
        records.forEach(::validate)
        val existing = read()
        val ids = existing.mapTo(hashSetOf()) { it.id }
        val keys = existing.mapTo(hashSetOf(), ::dedupeKey)
        val new = records.filter { it.id !in ids && dedupeKey(it) !in keys &&
            ids.add(it.id) && keys.add(dedupeKey(it)) }
        if (new.isNotEmpty()) write(existing + new)
        new.size
    }

    fun restore(records: List<PromiseRecord>) = synchronized(lock) {
        if (records.isEmpty()) return@synchronized
        val before = read()
        merge(records)
        val saved = read()
        val byId = saved.associateBy { it.id }
        val byKey = saved.associateBy(::dedupeKey)
        val localIds = before.associateBy { it.id }
        val localKeys = before.associateBy(::dedupeKey)
        check(before.all { byId[it.id] == it }) { "A local promise changed during restore" }
        check(records.all { row ->
            val local = localIds[row.id] ?: localKeys[dedupeKey(row)]
            if (local != null) byId[local.id] == local else byId[row.id] == row && byKey[dedupeKey(row)] == row
        }) { "Restored promises differ" }
    }

    fun setStatus(id: String, status: PromiseStatus): Boolean = synchronized(lock) {
        val rows = read()
        val original = rows.firstOrNull { it.id == id } ?: return@synchronized false
        if (original.status != status) write(rows.map { if (it.id == id) it.copy(status = status) else it })
        true
    }

    private fun read(): List<PromiseRecord> {
        val existed = SecureJson.exists(file)
        var records: List<PromiseRecord>? = null
        SecureJson.read(file) { records = decode(JSONArray(it)) }
        return records ?: if (existed) throw SecureJson.Damaged("Promises storage could not be read") else emptyList()
    }

    private fun write(records: List<PromiseRecord>) {
        if ((SecureJson.restoring || SecureJson.restoreHeld) && !SecureJson.restoreCaller()) {
            throw SecureJson.Damaged("A memory restore is incomplete; promises were not changed")
        }
        SecureJson.write(file, encode(records).toString())
    }

    companion object {
        const val FILE_NAME = "promises.json"
        private val lock = Any()
        private val spaces = Regex("[\\s\\p{Z}]+")
        private val fields = setOf(
            "id", "kind", "counterpartyName", "counterpartyAddress", "what", "due",
            "sourceThreadId", "sourceMessageId", "evidenceQuote", "createdAt", "status"
        )

        private fun dedupeKey(record: PromiseRecord): Pair<String, String> =
            record.sourceThreadId to spaces.replace(Normalizer.normalize(record.what, Normalizer.Form.NFC), " ")
                .trim().lowercase(Locale.ROOT)

        private fun validate(record: PromiseRecord) {
            require(listOf(record.id, record.counterpartyAddress, record.what, record.sourceThreadId,
                record.sourceMessageId, record.evidenceQuote).all(String::isNotBlank) &&
                record.evidenceQuote.length <= 200 && record.createdAt >= 0) { "Invalid promise record" }
            val text = listOf(record.id, record.counterpartyName, record.counterpartyAddress, record.what,
                record.sourceThreadId, record.sourceMessageId, record.evidenceQuote)
            require(text.all { GmailPrivacyMask.mask(it) == it && BackupSecretValues.text(it) == it }) {
                "A promise contained protected data"
            }
        }

        fun isPersistable(record: PromiseRecord): Boolean = try {
            validate(record)
            true
        } catch (_: IllegalArgumentException) {
            false
        }

        fun encode(records: List<PromiseRecord>): JSONArray = JSONArray().apply {
            records.forEach { row ->
                validate(row)
                put(JSONObject().put("id", row.id).put("kind", row.kind.name)
                    .put("counterpartyName", row.counterpartyName).put("counterpartyAddress", row.counterpartyAddress)
                    .put("what", row.what).put("due", row.due?.toString() ?: JSONObject.NULL)
                    .put("sourceThreadId", row.sourceThreadId).put("sourceMessageId", row.sourceMessageId)
                    .put("evidenceQuote", row.evidenceQuote).put("createdAt", row.createdAt)
                    .put("status", row.status.name))
            }
        }

        fun decode(rows: JSONArray): List<PromiseRecord> {
            val ids = hashSetOf<String>()
            val keys = hashSetOf<Pair<String, String>>()
            return List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                require(row.keys().asSequence().toSet() == fields) { "Invalid promise fields" }
                fun string(key: String) = row.get(key) as? String ?: error("Invalid promise field: $key")
                val created = row.get("createdAt")
                require(created is Int || created is Long) { "Invalid promise creation time" }
                val due = if (row.isNull("due")) null else try {
                    LocalDate.parse(string("due"))
                } catch (_: java.time.format.DateTimeParseException) {
                    throw IllegalArgumentException("Invalid promise due date")
                }
                val kind = PromiseKind.entries.firstOrNull { it.name == string("kind") }
                    ?: throw IllegalArgumentException("Invalid promise kind")
                val status = PromiseStatus.entries.firstOrNull { it.name == string("status") }
                    ?: throw IllegalArgumentException("Invalid promise status")
                val record = PromiseRecord(string("id"), kind,
                    string("counterpartyName"), string("counterpartyAddress"), string("what"), due,
                    string("sourceThreadId"), string("sourceMessageId"), string("evidenceQuote"),
                    (created as Number).toLong(), status)
                validate(record)
                require(ids.add(record.id) && keys.add(dedupeKey(record))) { "Duplicate promise record" }
                record
            }
        }
    }
}
