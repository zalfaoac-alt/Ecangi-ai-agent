package org.ecangi.agent.iaaa.tools.formats

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * A date in Excel is stored as a number of days; only the style of its cell says that it is a date. Without this the
 * owner's "26/12/2026" would be read as 46382.
 */
class SheetDates private constructor(private val dateStyles: Set<Int>, private val from1904: Boolean) {
    /** The value as he sees it: a date where the cell is one, otherwise the stored number itself. */
    fun shown(stored: String, style: Int?): String {
        val days = stored.toDoubleOrNull()?.takeIf { it in 0.0..LAST }
        if (days == null || style == null || style !in dateStyles) return stored
        // Excel counts a 29 February 1900 that never was, so days after it are one too many.
        val start = if (from1904) START_1904 else if (days < FALSE_LEAP_DAY) START_1900.plusDays(1) else START_1900
        val at = start.plusSeconds(Math.round(days * SECONDS))
        return when {
            days < 1 -> at.format(TIME)
            days % 1.0 == 0.0 -> at.toLocalDate().toString()
            else -> at.format(BOTH)
        }
    }

    companion object {
        val NONE = SheetDates(emptySet(), false)
        private const val SECONDS = 86_400.0
        private const val LAST = 2_958_466.0
        private const val FALSE_LEAP_DAY = 60
        private const val LETTERS = 26
        private val START_1900 = LocalDateTime.of(1899, 12, 30, 0, 0)
        private val START_1904 = LocalDateTime.of(1904, 1, 1, 0, 0)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val BOTH = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val BUILT_IN = (14..22).toSet() + (27..36) + (45..47) + (50..58)
        private val FORMAT = Regex("<numFmt\\s[^>]*>")
        private val ID = Regex("numFmtId=\"(\\d+)\"")
        private val CODE = Regex("formatCode=\"([^\"]*)\"")
        private val STYLE = Regex("<xf\\s[^>]*>")
        /** Words in quotes, colours in brackets and escaped letters are not part of a date pattern. */
        private val NOT_PATTERN = Regex("&quot;.*?&quot;|\\[[^\\]]*\\]|\\\\.")

        /** "A" is 0, "Z" is 25, "AA" is 26. */
        fun column(letters: String): Int = letters.fold(0) { sum, c -> sum * LETTERS + (c - 'A' + 1) } - 1

        fun of(styles: String?, workbook: String?): SheetDates {
            styles ?: return NONE
            val custom = FORMAT.findAll(styles).mapNotNull { m ->
                val code = CODE.find(m.value)?.groupValues?.get(1)?.replace(NOT_PATTERN, "").orEmpty().lowercase()
                ID.find(m.value)?.groupValues?.get(1)?.toInt()?.takeIf { code.any { c -> c in "ydhs" } || "mm" in code }
            }.toSet()
            val cells = styles.substringAfter("<cellXfs", "").substringBefore("</cellXfs>")
            val dates = STYLE.findAll(cells).map { ID.find(it.value)?.groupValues?.get(1)?.toInt() }.toList()
                .withIndex().filter { (_, id) -> id != null && (id in BUILT_IN || id in custom) }.map { it.index }.toSet()
            return SheetDates(dates, workbook.orEmpty().let { "date1904=\"1\"" in it || "date1904=\"true\"" in it })
        }
    }
}
