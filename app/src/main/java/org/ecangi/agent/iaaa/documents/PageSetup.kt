package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import java.util.Locale

/** ART-13: the paper of a document, in points (1/72 inch). A4 upright unless he asks for another. */
internal data class PageSetup(val paper: Paper = Paper.A4, val landscape: Boolean = false) {
    /** [excel] is the number Excel knows the paper by. */
    enum class Paper(val short: Int, val long: Int, val excel: Int) {
        A4(short = 595, long = 842, excel = 9),
        A3(short = 842, long = 1191, excel = 8),
        A5(short = 420, long = 595, excel = 11),
        LETTER(short = 612, long = 792, excel = 1),
        LEGAL(short = 612, long = 1008, excel = 5)
    }

    val width: Int get() = if (landscape) paper.long else paper.short
    val height: Int get() = if (landscape) paper.short else paper.long

    companion object {
        /** From {"page":{"size":"A5","orientation":"landscape"}}; an unknown paper is refused, never replaced silently. */
        fun of(content: JSONObject): PageSetup {
            val page = content.optJSONObject("page") ?: return PageSetup()
            val size = page.optString("size", Paper.A4.name).uppercase(Locale.ROOT)
            val paper = requireNotNull(Paper.entries.firstOrNull { it.name == size }) {
                "قياس الورق غير مدعوم: $size (المتاح: ${Paper.entries.joinToString("، ")})"
            }
            val turned = page.optString("orientation", "portrait")
            require(turned == "portrait" || turned == "landscape") { "اتجاه الصفحة portrait أو landscape" }
            return PageSetup(paper, turned == "landscape")
        }
    }
}
