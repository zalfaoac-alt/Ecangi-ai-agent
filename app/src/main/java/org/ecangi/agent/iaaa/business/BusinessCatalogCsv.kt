package org.ecangi.agent.iaaa.business

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Offline UTF-8 catalog preview only. Parsing has no storage, policy, account, or network effects. */
internal object BusinessCatalogCsv {
    private val header = listOf("entry_id", "kind", "name", "description", "variant_id", "variant_title",
        "minor_units", "currency", "stock")
    private val unsignedInteger = Regex("0|[1-9][0-9]*")
    internal const val MAX_BYTES = 512 * 1024
    private const val MAX_ROWS = 2_000
    private const val MAX_FIELDS = 9
    private const val MAX_FIELD = 2_500
    private const val MAX_ENTRIES = 500
    private const val MAX_VARIANTS = 32

    private data class EntryDraft(
        val kind: CatalogKind,
        val name: String,
        val description: String?,
        val variants: MutableMap<String, CatalogVariant> = linkedMapOf()
    )

    /** Every row must validate. Success returns entries only; the caller's policies are not replaced. */
    fun parse(bytes: ByteArray): List<CatalogEntry> {
        require(bytes.size in 1..MAX_BYTES) { "CSV size refused" }
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes))
            .toString().removePrefix("\uFEFF").replace("\r\n", "\n")
        require(text.none { it.code < 32 && it != '\n' && it != '\t' }) { "Invalid CSV control character" }
        val rows = parseRows(text)
        require(rows.firstOrNull() == header && rows.size > 1) { "Expected the catalog header and at least one row" }
        val entries = linkedMapOf<String, EntryDraft>()
        rows.drop(1).forEachIndexed { index, row ->
            try {
                require(row.size == MAX_FIELDS) { "Wrong column count" }
                val id = row[0]
                requireBusinessId(id)
                val kind = CatalogKind.valueOf(row[1])
                val name = row[2]
                requireText(name, 160)
                val description = row[3].ifEmpty { null }
                requireOptionalText(description, MAX_FIELD)
                val variant = CatalogVariant(row[4], row[5], integer(row[6]), row[7],
                    row[8].ifEmpty { null }?.let { integer(it).also { n -> require(n <= Int.MAX_VALUE) }.toInt() })
                val entry = entries[id] ?: run {
                    require(entries.size < MAX_ENTRIES) { "Too many catalog entries" }
                    EntryDraft(kind, name, description).also { entries[id] = it }
                }
                require(entry.kind == kind && entry.name == name && entry.description == description) { "Conflicting entry fields" }
                require(variant.id !in entry.variants && entry.variants.size < MAX_VARIANTS) { "Duplicate or excessive variants" }
                entry.variants[variant.id] = variant
            } catch (e: IllegalArgumentException) {
                // Keep untrusted product/customer-like strings out of diagnostics.
                throw IllegalArgumentException("Invalid catalog record ${index + 1}")
            }
        }
        return entries.map { (id, entry) ->
            CatalogEntry(id, entry.kind, entry.name, entry.description, entry.variants.values.toList())
        }
    }

    private fun integer(s: String): Long {
        require(unsignedInteger.matches(s)) { "Expected a non-negative integer" }
        return s.toLongOrNull() ?: throw IllegalArgumentException("Integer exceeds its supported range")
    }

    private enum class FieldState { PLAIN, QUOTED, CLOSED }

    private fun parseRows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var state = FieldState.PLAIN
        var started = false
        var index = 0

        fun pushField() {
            require(row.size < MAX_FIELDS) { "Too many columns" }
            row.add(field.toString())
            field.clear()
            state = FieldState.PLAIN
        }
        fun pushRow() {
            pushField()
            require(rows.size <= MAX_ROWS) { "Too many catalog records" }
            rows.add(row.toList())
            row.clear()
            started = false
        }
        fun append(c: Char) {
            require(field.length < MAX_FIELD) { "CSV field too long" }
            field.append(c)
        }

        while (index < text.length) {
            val c = text[index++]
            started = true
            when (state) {
                FieldState.QUOTED -> when {
                    c != '"' -> append(c)
                    index < text.length && text[index] == '"' -> { append('"'); index++ }
                    else -> state = FieldState.CLOSED
                }
                FieldState.PLAIN, FieldState.CLOSED -> when (c) {
                    ',' -> pushField()
                    '\n' -> pushRow()
                    '"' -> {
                        require(state == FieldState.PLAIN && field.isEmpty()) { "Misplaced quote" }
                        state = FieldState.QUOTED
                    }
                    else -> {
                        require(state == FieldState.PLAIN) { "Unexpected character after quoted field" }
                        append(c)
                    }
                }
            }
        }
        require(state != FieldState.QUOTED) { "Unclosed quoted field" }
        if (started) pushRow()
        return rows
    }
}
