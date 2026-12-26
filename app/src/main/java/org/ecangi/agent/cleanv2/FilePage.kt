package org.ecangi.agent.cleanv2

/** One page of a file as it is shown. [text] is what the search reads and what a screen reader says. */
internal sealed interface FilePage {
    val text: String

    /** A real page of a PDF, or a picture. */
    data class Drawn(override val text: String) : FilePage
    data class Words(override val text: String) : FilePage
    data class Markdown(override val text: String) : FilePage

    /** One sheet of a workbook, or a CSV file. */
    data class Grid(val name: String, val rows: List<List<String>>, val cut: Boolean = false) : FilePage {
        override val text: String get() = rows.joinToString("\n") { it.joinToString(" | ") }
    }

    /** Part of a Word document with its headings, lists and tables. */
    data class Document(val blocks: List<WordBlock>) : FilePage {
        override val text: String get() = blocks.joinToString("\n") { it.text }
    }
}

internal sealed interface WordBlock {
    val text: String

    data class Heading(val level: Int, override val text: String) : WordBlock
    data class Item(override val text: String) : WordBlock
    data class Paragraph(override val text: String) : WordBlock
    data class Table(val rows: List<List<String>>) : WordBlock {
        override val text: String get() = rows.joinToString("\n") { it.joinToString(" | ") }
    }
}

/** Why a file cannot be shown, said exactly. */
internal enum class ViewProblem {
    GONE, LOCKED, EMPTY, TOO_LARGE, DAMAGED, UNSUPPORTED;

    fun words(): String = when (this) {
        GONE -> tr("الملف لم يعد موجوداً")
        LOCKED -> tr("الملف محمي بكلمة سر، فلا أستطيع عرضه")
        EMPTY -> tr("الملف فارغ")
        TOO_LARGE -> tr("الملف أكبر من أن يُعرض هنا")
        DAMAGED -> tr("الملف تالف، فلا أستطيع عرضه")
        UNSUPPORTED -> tr("لا يمكن عرض هذا النوع من الملفات هنا")
    }

    companion object {
        fun of(problem: Throwable): ViewProblem = when {
            problem is SecurityException || problem.javaClass.simpleName == "InvalidPasswordException" -> LOCKED
            problem is OutOfMemoryError || problem.message.orEmpty().contains("too large") -> TOO_LARGE
            else -> DAMAGED
        }
    }
}
