package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.PromiseIdentity.dedupeKey
import org.ecangi.agent.iaaa.promises.PromiseIdentity.sourceKey
import org.ecangi.agent.iaaa.promises.PromiseRecordValidation.account
import org.ecangi.agent.iaaa.promises.PromiseRecordValidation.validate
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicLong

/**
 * Phone-local encrypted storage. Rescans may advise review; owner decisions are not overwritten.
 * [twins] are the scopes of the mailbox's other route: a conversation stays with the route that was first to save it.
 */
internal class PromiseStore(dir: File, private val twins: Set<String> = emptySet()) {
    private val file = File(dir, FILE_NAME)
    private val disk = PromiseDiskStorage(file)
    fun load(): List<PromiseRecord> = synchronized(lock) { disk.read() }

    fun merge(records: List<PromiseRecord>): Int = synchronized(lock) {
        records.forEach(::validate)
        val existing = disk.read()
        val new = additions(existing, records)
        if (new.isNotEmpty()) disk.write(existing + new)
        new.size
    }

    private fun additions(existing: List<PromiseRecord>, records: List<PromiseRecord>): List<PromiseRecord> {
        val byId = existing.associateBy { it.id }.toMutableMap()
        val keys = existing.mapTo(hashSetOf(), ::dedupeKey)
        val sources = existing.flatMapTo(hashSetOf(), PromiseIdentity::knownSources)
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
        val body = PromisePublication.read(file, disk::validateJson)
        if (body == null) disk.ensureNotDisplaced()
        val existing = body?.let { decode(JSONArray(it)) }.orEmpty()
        val owners = existing.filter { it.sourceAccount in twins }.associate { it.sourceThreadId to it.sourceAccount }
        val found = records.map { row -> owners[row.sourceThreadId]?.let { PromiseIdentity.under(it, row) } ?: row }
        val new = additions(existing, found)
        val corroborated = found.filterNot(PromiseRecord::needsReview).mapTo(hashSetOf(), ::sourceKey)
        val updated = existing.map { row ->
            val source = sourceOf(row)
            val scope = owners[row.sourceThreadId] ?: sourceAccount
            val accountMatches = scope != null && row.sourceAccount == scope
            val confirmed = row.track?.grounding == CommitmentGrounding.CONFIRMED
            val reviewedOpen = row.status == PromiseStatus.OPEN && source in reviewed && !confirmed
            if (accountMatches && reviewedOpen) row.copy(needsReview = sourceKey(row) !in corroborated) else row
        }
        if (new.isNotEmpty() || updated != existing) {
            disk.ensureWritable()
            PromisePublication.store(file, encode(updated + new).toString(), disk::validateJson, publication) {
                disk.ensureWritable()
                beforeWrite()
            }
        }
        new.size
    }

    /**
     * The engine's one write path: [change] sees the current rows, may edit or add but never drop one, and nothing
     * is written once [publication] refuses (Stop, module off). Returns the rows as saved.
     */
    fun update(
        publication: PromisePublication.Permit, change: (List<PromiseRecord>) -> List<PromiseRecord>
    ): List<PromiseRecord> = synchronized(lock) {
        val before = PromisePublication.read(file, disk::validateJson)?.let { decode(JSONArray(it)) }
        if (before == null) disk.ensureNotDisplaced()
        val rows = before.orEmpty()
        val after = change(rows)
        val kept = after.mapTo(hashSetOf()) { it.id }
        check(rows.all { it.id in kept }) { "A commitment would be lost" }
        if (after != rows) {
            disk.ensureWritable()
            PromisePublication.store(file, encode(after).toString(), disk::validateJson, publication,
                disk::ensureWritable)
        }
        after
    }

    fun restore(records: List<PromiseRecord>) = synchronized(lock) {
        if (records.isEmpty()) return@synchronized
        val before = disk.read()
        merge(records)
        val saved = disk.read()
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
        val rows = disk.read()
        val original = rows.firstOrNull { it.id == id } ?: return@synchronized false
        if (original.status != status) {
            disk.write(rows.map { if (it.id == id) decided(it, status) else it })
        }
        true
    }
    fun <T> reminderTransaction(block: () -> T): T = synchronized(lock, block)
    fun reserveReminder(record: PromiseRecord, minute: LocalDateTime, beforeWrite: () -> Unit = {}): Boolean =
        synchronized(lock) {
            val rows = disk.read()
            val current = rows.singleOrNull { it.id == record.id }
            val key = minute.toString()
            val eligible = current == record && record.status == PromiseStatus.OPEN
            if (!eligible || key in record.reminderHistory) return@synchronized false
            val next = record.copy(reminderHistory = record.reminderHistory + (key to ""))
            disk.write(rows.map { if (it.id == record.id) next else it }, beforeWrite)
            true
        }

    fun linkReminder(recordId: String, minute: LocalDateTime, scheduleId: String) = synchronized(lock) {
        require(PromiseReminderHistory.validId(scheduleId))
        val rows = disk.read()
        val current = rows.singleOrNull { it.id == recordId } ?: return@synchronized
        val key = minute.toString()
        if (current.reminderHistory[key] != "") return@synchronized
        val next = current.copy(reminderHistory = current.reminderHistory + (key to scheduleId))
        disk.write(rows.map { if (it.id == recordId) next else it })
    }

    companion object {
        const val FILE_NAME = "promises.json"
        private val lock = Any()
        /** Changes with every write of the promises file, so a reader can tell that its rows are no longer the last. */
        internal val revision = AtomicLong()
        private val fields = setOf(
            "id", "kind", "counterpartyName", "counterpartyAddress", "what", "due",
            "sourceThreadId", "sourceMessageId", "evidenceQuote", "createdAt", "status"
        )

        private const val SOURCE_ACCOUNT = "sourceAccount"
        private const val NEEDS_REVIEW = "needsReview"
        private const val EVIDENCE_DATE = "evidenceDate"
        private fun sourceOf(row: PromiseRecord) = ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId)
        private val optionalFields = setOf(SOURCE_ACCOUNT, NEEDS_REVIEW, EVIDENCE_DATE, PromiseReminderHistory.FIELD,
            CommitmentTrackCodec.FIELD)

        /** The screen's plain Done and Dismiss: a row the engine follows also keeps the decision in its history. */
        private fun decided(row: PromiseRecord, status: PromiseStatus): PromiseRecord {
            val plain = row.copy(status = status, needsReview = false)
            val action = when (status) {
                PromiseStatus.DONE -> CommitmentOwner.Action.DONE
                PromiseStatus.DISMISSED -> CommitmentOwner.Action.NOT_A_COMMITMENT
                PromiseStatus.OPEN -> CommitmentOwner.Action.REOPEN
            }
            return if (row.track == null) plain
            else CommitmentOwner.decide(row, CommitmentOwner.Decision(action, System.currentTimeMillis()))
        }

        internal fun restoreIdentity(record: PromiseRecord): String = PromiseIdentity.restoreIdentity(record)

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
                        row.track?.let { put(CommitmentTrackCodec.FIELD, CommitmentTrackCodec.encode(it)) }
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
                val kindName = string("kind")
                val statusName = string("status")
                val kind = requireNotNull(PromiseKind.entries.firstOrNull { it.name == kindName }) {
                    "Invalid promise kind"
                }
                val status = requireNotNull(PromiseStatus.entries.firstOrNull { it.name == statusName }) {
                    "Invalid promise status"
                }
                val needsReview = if (row.has(NEEDS_REVIEW)) {
                    row.get(NEEDS_REVIEW) as? Boolean ?: error("Invalid promise review flag")
                } else false
                val record = PromiseRecord(string("id"), kind,
                    string("counterpartyName"), string("counterpartyAddress"), string("what"), due,
                    string("sourceThreadId"), string("sourceMessageId"), string("evidenceQuote"),
                    (created as Number).toLong(), status,
                    if (row.isNull(SOURCE_ACCOUNT)) null else string(SOURCE_ACCOUNT),
                    needsReview, PromiseReminderHistory.read(row),
                    if (row.has(EVIDENCE_DATE)) LocalDate.parse(string(EVIDENCE_DATE)) else null,
                    row.optJSONObject(CommitmentTrackCodec.FIELD)?.let(CommitmentTrackCodec::decode))
                validate(record)
                require(ids.add(record.id) && keys.add(dedupeKey(record)) && sources.add(sourceKey(record))) {
                    "Duplicate promise record"
                }
                record
            }
        }
    }
}
