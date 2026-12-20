package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.composio.GmailPrivacyMask
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.promises.PromiseIdentity.dedupeKey
import org.ecangi.agent.iaaa.promises.PromiseIdentity.sourceKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/** Phone-local encrypted storage. Rescans may advise review; owner decisions are not overwritten. */
internal class PromiseStore(dir: File) {
    private val file = File(dir, FILE_NAME)
    fun load(): List<PromiseRecord> = synchronized(lock) { read() }

    fun merge(records: List<PromiseRecord>): Int = synchronized(lock) {
        records.forEach(::validate)
        val existing = read()
        val new = additions(existing, records)
        if (new.isNotEmpty()) write(existing + new)
        new.size
    }

    private fun additions(existing: List<PromiseRecord>, records: List<PromiseRecord>): List<PromiseRecord> {
        val byId = existing.associateBy { it.id }.toMutableMap()
        val keys = existing.mapTo(hashSetOf(), ::dedupeKey)
        val sources = existing.mapTo(hashSetOf(), ::sourceKey)
        return records.filter { row ->
            val old = byId.putIfAbsent(row.id, row)
            require(old == null || dedupeKey(old) == dedupeKey(row) || sourceKey(old) == sourceKey(row)) {
                "Conflicting promise identity"
            }
            if (old != null || sourceKey(row) in sources || !keys.add(dedupeKey(row))) false
            else sources.add(sourceKey(row))
        }
    }

    /** Exact revalidation may update an advisory only; it never changes an owner's disposition. */
    fun mergeScan(
        records: List<PromiseRecord>,
        sourceAccount: String?,
        reviewed: Set<ReviewedPromiseSource>,
        publication: PromisePublication.Permit = PromisePublication.foregroundOnly,
        beforeWrite: () -> Unit = {}
    ): Int = synchronized(lock) {
        require(sourceAccount?.let(account::matches) != false && records.all { it.sourceAccount == sourceAccount }) {
            "Conflicting promise scan account"
        }
        records.forEach(::validate)
        val body = PromisePublication.read(file, ::validateJson)
        if (body == null) ensureNotDisplaced()
        val existing = body?.let { decode(JSONArray(it)) }.orEmpty()
        val incoming = records.map { if (it.needsReview) it.copy(needsReview = false) else it }
        val new = additions(existing, incoming)
        val corroborated = incoming.mapTo(hashSetOf(), ::sourceKey)
        val updated = existing.map { row ->
            val source = sourceOf(row)
            if (sourceAccount == null || row.sourceAccount != sourceAccount ||
                row.status != PromiseStatus.OPEN || source !in reviewed
            ) row else row.copy(needsReview = sourceKey(row) !in corroborated)
        }
        if (new.isNotEmpty() || updated != existing) {
            ensureWritable()
            PromisePublication.store(file, encode(updated + new).toString(), ::validateJson, publication) {
                ensureWritable()
                beforeWrite()
            }
        }
        new.size
    }

    private fun sourceOf(row: PromiseRecord) = ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId)
    fun restore(records: List<PromiseRecord>) = synchronized(lock) {
        if (records.isEmpty()) return@synchronized
        val before = read()
        merge(records)
        val saved = read()
        val byId = saved.associateBy { it.id }
        val byKey = saved.associateBy(::dedupeKey)
        val localIds = before.associateBy { it.id }
        val localKeys = before.associateBy(::dedupeKey)
        val localSources = before.associateBy(::sourceKey)
        check(before.all { byId[it.id] == it }) { "A local promise changed during restore" }
        check(records.all { row ->
            val local = localIds[row.id] ?: localSources[sourceKey(row)] ?: localKeys[dedupeKey(row)]
            if (local != null) byId[local.id] == local else byId[row.id] == row && byKey[dedupeKey(row)] == row
        }) { "Restored promises differ" }
    }

    fun setStatus(id: String, status: PromiseStatus): Boolean = synchronized(lock) {
        val rows = read()
        val original = rows.firstOrNull { it.id == id } ?: return@synchronized false
        if (original.status != status) {
            write(rows.map { if (it.id == id) it.copy(status = status, needsReview = false) else it })
        }
        true
    }
    fun <T> reminderTransaction(block: () -> T): T = synchronized(lock, block)
    fun reserveReminder(record: PromiseRecord, minute: LocalDateTime, beforeWrite: () -> Unit = {}): Boolean =
        synchronized(lock) {
            val rows = read()
            val current = rows.singleOrNull { it.id == record.id }
            val key = minute.toString()
            val eligible = current == record && record.status == PromiseStatus.OPEN
            if (!eligible || key in record.reminderHistory) return@synchronized false
            val next = record.copy(reminderHistory = record.reminderHistory + (key to ""))
            write(rows.map { if (it.id == record.id) next else it }, beforeWrite)
            true
        }

    fun linkReminder(recordId: String, minute: LocalDateTime, scheduleId: String) = synchronized(lock) {
        require(PromiseReminderHistory.validId(scheduleId))
        val rows = read()
        val current = rows.singleOrNull { it.id == recordId } ?: return@synchronized
        val key = minute.toString()
        if (current.reminderHistory[key] != "") return@synchronized
        val next = current.copy(reminderHistory = current.reminderHistory + (key to scheduleId))
        write(rows.map { if (it.id == recordId) next else it })
    }

    private fun read(): List<PromiseRecord> {
        val existed = SecureJson.exists(file)
        if (!existed) ensureNotDisplaced()
        var records: List<PromiseRecord>? = null
        SecureJson.read(file) { records = decode(JSONArray(it)) }
        return records ?: if (existed) throw SecureJson.Damaged("Promises storage could not be read") else emptyList()
    }

    private fun ensureNotDisplaced() {
        if (!SecureJson.restoreCaller() && hasDisplacedCopies()) {
            throw SecureJson.Damaged("Promises were set aside; restore from an approved backup")
        }
    }
    private fun hasDisplacedCopies(): Boolean {
        val dir = checkNotNull(file.parentFile)
        if (!dir.exists()) return false
        val prefixes = listOf("", ".prev", ".tmp", ".prev.tmp", ".bak", ".new").flatMap { companion ->
            listOf(".damaged-", ".lost-key-").map { suffix -> file.name + companion + suffix }
        }
        val names = dir.list() ?: throw SecureJson.Damaged("Promises storage directory could not be read")
        return names.any { name -> prefixes.any(name::startsWith) }
    }

    private fun ensureWritable() {
        if ((SecureJson.restoring || SecureJson.restoreHeld) && !SecureJson.restoreCaller()) {
            throw SecureJson.Damaged("A memory restore is incomplete; promises were not changed")
        }
    }

    private fun write(records: List<PromiseRecord>, beforeWrite: () -> Unit = {}) {
        ensureWritable()
        val payload = encode(records).toString()
        val primaryNeedsMoving = file.exists() && !validCopy(file)
        if (primaryNeedsMoving) {
            // Preserve a previous copy with a valid promise schema.
            val previous = File(file.path + ".prev")
            if (!validCopy(previous)) throw SecureJson.Damaged("No readable copy of promises; nothing was written")
        }
        // Admission follows validation, encoding and previous-copy checks.
        beforeWrite()
        if (primaryNeedsMoving) SecureJson.moveAside(file, ".damaged-" + System.currentTimeMillis())
        SecureJson.write(file, payload)
    }

    private fun validateJson(body: String) { decode(JSONArray(body)) }
    private fun validCopy(copy: File): Boolean = try {
        validateJson(SecureJson.decode(copy.readBytes()))
        true
    } catch (_: Exception) { false }
    companion object {
        const val FILE_NAME = "promises.json"
        private val lock = Any()
        private val fields = setOf(
            "id", "kind", "counterpartyName", "counterpartyAddress", "what", "due",
            "sourceThreadId", "sourceMessageId", "evidenceQuote", "createdAt", "status"
        )

        private const val SOURCE_ACCOUNT = "sourceAccount"
        private const val NEEDS_REVIEW = "needsReview"
        private const val EVIDENCE_DATE = "evidenceDate"
        private const val MAX_CALENDAR_YEAR = 9999
        private val optionalFields = setOf(SOURCE_ACCOUNT, NEEDS_REVIEW, EVIDENCE_DATE, PromiseReminderHistory.FIELD)
        private val account = Regex("[a-f0-9]{64}")
        private val promiseId = Regex("[A-Za-z0-9_-]{1,128}")
        private val sourceId = Regex("[A-Za-z0-9_-]{6,64}")
        private val address = Regex("[A-Za-z0-9.!#\$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+[.][A-Za-z]{2,}")

        private val domainLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

        private fun validAddress(value: String): Boolean {
            if (value.length > 254 || !address.matches(value)) return false
            val local = value.substringBefore('@')
            return local.length <= 64 && !local.startsWith('.') && !local.endsWith('.') && ".." !in local &&
                value.substringAfter('@').split('.').all(domainLabel::matches)
        }

        internal fun restoreIdentity(record: PromiseRecord): String = PromiseIdentity.restoreIdentity(record)

        private fun validate(record: PromiseRecord) {
            val anchor = record.evidenceDate
            require(anchor == null || anchoredDateValid(record, anchor)) { "Invalid promise date identity" }
            require(PromiseReminderHistory.valid(record.reminderHistory)) { "Invalid promise reminder history" }
            require(record.sourceAccount?.let(account::matches) != false &&
                promiseId.matches(record.id) && sourceId.matches(record.sourceThreadId) &&
                sourceId.matches(record.sourceMessageId) && validAddress(record.counterpartyAddress) &&
                record.counterpartyName.isNotBlank() && record.counterpartyName.length <= 254 &&
                record.counterpartyName.none(Char::isISOControl) &&
                record.what.isNotBlank() && record.what.length <= 200 &&
                record.evidenceQuote.isNotBlank() && record.evidenceQuote.length <= 200 &&
                record.createdAt >= 0 && record.due?.year?.let { it in 1..MAX_CALENDAR_YEAR } != false) {
                "Invalid promise record"
            }
            val text = listOf(record.id, record.counterpartyName, record.counterpartyAddress, record.what,
                record.sourceThreadId, record.sourceMessageId, record.evidenceQuote)
            require(text.all(::unredactedAndSafe)) {
                "A promise contained protected data"
            }
        }

        private fun anchoredDateValid(record: PromiseRecord, anchor: LocalDate): Boolean =
            anchor.year in 1..MAX_CALENDAR_YEAR && (record.due == null || record.due == anchor)

        private fun unredactedAndSafe(value: String): Boolean {
            val ascii = buildString(value.length) {
                for (ch in value) append(if (Character.isDigit(ch)) '0' + Character.digit(ch, 10) else ch)
            }
            return GmailPrivacyMask.mask(ascii) == ascii && BackupSecretValues.text(value) == value &&
                "[code hidden]" !in value && "[card number hidden]" !in value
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
                    .put("status", row.status.name).put(SOURCE_ACCOUNT, row.sourceAccount).apply {
                        if (row.needsReview) put(NEEDS_REVIEW, true)
                        row.evidenceDate?.let { put(EVIDENCE_DATE, it.toString()) }
                        if (row.reminderHistory.isNotEmpty()) {
                            put(PromiseReminderHistory.FIELD, JSONObject(row.reminderHistory.toSortedMap()))
                        }
                    })
            }
        }

        fun decode(rows: JSONArray): List<PromiseRecord> {
            val ids = hashSetOf<String>()
            val keys = hashSetOf<PromiseIdentity.DeadlineKey>()
            val sources = hashSetOf<PromiseIdentity.SourceKey>()
            return List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                require(row.keys().asSequence().filterNot { it in optionalFields }.toSet() == fields) {
                    "Invalid promise fields"
                }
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
                val needsReview = if (row.has(NEEDS_REVIEW)) {
                    row.get(NEEDS_REVIEW) as? Boolean ?: error("Invalid promise review flag")
                } else false
                val record = PromiseRecord(string("id"), kind,
                    string("counterpartyName"), string("counterpartyAddress"), string("what"), due,
                    string("sourceThreadId"), string("sourceMessageId"), string("evidenceQuote"),
                    (created as Number).toLong(), status,
                    if (row.isNull(SOURCE_ACCOUNT)) null else string(SOURCE_ACCOUNT),
                    needsReview, PromiseReminderHistory.read(row),
                    if (row.has(EVIDENCE_DATE)) LocalDate.parse(string(EVIDENCE_DATE)) else null)
                validate(record)
                require(ids.add(record.id) && keys.add(dedupeKey(record)) && sources.add(sourceKey(record))) {
                    "Duplicate promise record"
                }
                record
            }
        }
    }
}
