package org.ecangi.agent.iaaa.documents

import org.json.JSONArray
import org.json.JSONObject

/** One change he asked for, in the only words the tool accepts. */
internal data class DocumentChange(val op: String, val given: JSONObject) {
    val find: String get() = (given.opt("find") as? String).orEmpty()
    val with: String get() = requireNotNull(given.opt("with") as? String) { "حدّد النص البديل (with)" }
    val all: Boolean get() = (given.opt("all") as? Boolean) ?: false
    val part: Int get() = (given.opt("part") as? Int) ?: -1
    val sheet: String get() = given.optString("sheet")
    val cell: String get() = given.optString("cell").uppercase()

    companion object {
        const val REPLACE_TEXT = "replace_text"
        const val REPLACE_PART = "replace_part"
        const val INSERT_AFTER = "insert_after"
        const val DELETE_PART = "delete_part"
        const val SET_CELL = "set_cell"
        const val ADD_ROW = "add_row"
        val OPS = listOf(REPLACE_TEXT, REPLACE_PART, INSERT_AFTER, DELETE_PART, SET_CELL, ADD_ROW)
        internal const val SAID = 80
        private const val MAX = 50

        fun parse(edits: JSONArray?): List<DocumentChange> {
            val list = (0 until (edits?.length() ?: 0)).map { index ->
                val given = requireNotNull(edits!!.optJSONObject(index)) { "كل تعديل يجب أن يكون كائنًا فيه op" }
                DocumentChange(given.optString("op"), given)
            }
            require(list.size <= MAX) { "عدد التعديلات كبير (حتى $MAX)" }
            list.forEach {
                require(it.op in OPS) { "نوع التعديل غير معروف: ${it.op}" }
                require(!it.given.has("all") || it.given.opt("all") is Boolean) { "all must be boolean" }
                require(!it.given.has("part") || it.given.opt("part") is Int) { "part must be an integer" }
                require(it.op != REPLACE_TEXT || it.find.isNotEmpty()) { "حدّد النص المطلوب تغييره" }
                require(it.op != REPLACE_TEXT || it.given.opt("with") is String) { "حدّد النص البديل (with)" }
            }
            return list
        }

        /** A text that is missing, or found several times without saying "all", stops the whole edit. */
        fun requireFound(change: DocumentChange, count: Int) {
            require(count > 0) { "هذا النص غير موجود في الملف: ${change.find.take(SAID)}" }
            require(count == 1 || change.all) {
                "هذا النص موجود $count مرات: اختر نصًا أطول أو اطلب تغييرها كلها (all): ${change.find.take(SAID)}"
            }
        }
    }
}

/** Applies changes to the source of a document. Part numbers are always those of the document as it was opened. */
internal object DocumentEdit {
    data class Edited(val title: String, val content: JSONObject, val untouched: Int)

    private class Slot(var part: JSONObject?, val after: MutableList<JSONObject> = mutableListOf())

    fun apply(source: DocumentSource, changes: List<DocumentChange>): Edited {
        val content = SheetRequest.canonicalContent(JSONObject(source.content.toString()))
        val before = parts(content).map { it.toString() }
        val (words, structure) = changes.partition { it.op == DocumentChange.REPLACE_TEXT }
        val title = words.fold(source.title) { title, change -> replaceWords(title, content, change) }
        if (content.has("blocks")) blocks(content, structure) else SheetEdit.apply(content, structure)
        val after = parts(content).map { it.toString() }.toMutableList()
        return Edited(title, content, before.count { after.remove(it) })
    }

    /** What the model sees before it edits: every part with its number, or every sheet with its cells. */
    fun outline(source: DocumentSource): JSONArray = JSONArray(parts(SheetRequest.canonicalContent(JSONObject(source.content.toString()))).mapIndexed { index, part ->
        JSONObject().put("part", index + 1).put("is", part)
    })

    internal fun parts(content: JSONObject): List<JSONObject> {
        val list = content.optJSONArray("blocks") ?: content.optJSONArray("sheets") ?: return listOf(content)
        return (0 until list.length()).map(list::getJSONObject)
    }

    private fun replaceWords(title: String, content: JSONObject, change: DocumentChange): String {
        val found = occurrences(title, change.find) + parts(content).sumOf { count(it, change.find) }
        DocumentChange.requireFound(change, found)
        parts(content).forEach { rewrite(it, change) }
        return title.replace(change.find, change.with)
    }

    internal fun occurrences(text: String, find: String): Int = text.split(find).size - 1

    private val WORDS = listOf("text", "items", "header", "rows")

    private fun count(value: Any?, find: String): Int = when (value) {
        is String -> occurrences(value, find)
        is JSONArray -> (0 until value.length()).sumOf { count(value.get(it), find) }
        is JSONObject -> WORDS.sumOf { count(value.opt(it), find) }
        else -> 0
    }

    private fun rewrite(value: Any?, change: DocumentChange): Any? = when (value) {
        is String -> value.replace(change.find, change.with)
        is JSONArray -> value.also { for (i in 0 until it.length()) it.put(i, rewrite(it.get(i), change)) }
        is JSONObject -> value.also {
            WORDS.filter(it::has).forEach { key -> it.put(key, rewrite(it.get(key), change)) }
        }
        else -> value
    }

    private fun blocks(content: JSONObject, changes: List<DocumentChange>) {
        val slots = listOf(Slot(null)) + parts(content).map { Slot(it) }
        changes.forEach { change ->
            require(change.op != DocumentChange.SET_CELL && change.op != DocumentChange.ADD_ROW) {
                "هذا المستند ليس جدول Excel: استعمل replace_part للجدول"
            }
            val first = if (change.op == DocumentChange.INSERT_AFTER) 0 else 1
            require(change.part in first until slots.size) {
                "رقم القسم خارج المستند (من $first إلى ${slots.size - 1})"
            }
            val slot = slots[change.part]
            when (change.op) {
                DocumentChange.INSERT_AFTER -> slot.after += block(change)
                DocumentChange.DELETE_PART -> slot.part = null
                else -> slot.part = block(change)
            }
        }
        content.put("blocks", JSONArray(slots.flatMap { listOfNotNull(it.part) + it.after }))
    }

    private fun block(change: DocumentChange): JSONObject =
        requireNotNull(change.given.optJSONObject("block")) { "القسم الجديد (block) ناقص" }
}

/** The same for the rows and cells of a workbook Eagle made. */
internal object SheetEdit {
    fun apply(content: JSONObject, changes: List<DocumentChange>) = changes.forEach { change ->
        val sheet = sheet(content, change.sheet)
        val rows = sheet.getJSONArray("rows")
        when (change.op) {
            DocumentChange.ADD_ROW ->
                rows.put(requireNotNull(change.given.optJSONArray("row")) { "الصف الجديد (row) ناقص" })
            DocumentChange.SET_CELL -> setCell(sheet, rows, change)
            else -> throw IllegalArgumentException("هذا جدول: استعمل set_cell أو add_row أو replace_text")
        }
    }

    private fun sheet(content: JSONObject, name: String): JSONObject {
        val sheets = DocumentEdit.parts(content)
        if (name.isBlank() && sheets.size == 1) return sheets.first()
        // One table without a list of sheets is saved as the sheet "Sheet1"; another name means another file.
        return requireNotNull(sheets.firstOrNull { called(content, it).equals(name.trim(), ignoreCase = true) }) {
            "حدّد اسم الورقة: " + sheets.joinToString("، ") { called(content, it) }
        }
    }

    private fun called(content: JSONObject, sheet: JSONObject) = if (content.has("sheets")) sheet.optString("name") else ONLY

    private const val ONLY = "Sheet1"

    private fun setCell(sheet: JSONObject, rows: JSONArray, change: DocumentChange) {
        val at = CellAddress.of(change.cell)
        val header = sheet.optJSONArray("header")?.takeIf { it.length() > 0 }
        val lines = listOfNotNull(header) + (0 until rows.length()).map(rows::optJSONArray)
        val line = lines.getOrNull(at.row - 1)
        require(line != null && at.column <= line.length()) { "الخلية ${change.cell} خارج الجدول" }
        line.put(at.column - 1, change.given.get("value"))
    }
}

/** "C12" → column 3, row 12. */
internal data class CellAddress(val column: Int, val row: Int) {
    companion object {
        private val SHAPE = Regex("([A-Z]{1,3})([1-9][0-9]{0,6})")
        private const val LETTERS = 26

        fun of(text: String): CellAddress {
            val (letters, row) = requireNotNull(SHAPE.matchEntire(text)) { "عنوان الخلية غير صحيح: $text" }.destructured
            return CellAddress(letters.fold(0) { sum, letter -> sum * LETTERS + (letter - 'A' + 1) }, row.toInt())
        }
    }
}
