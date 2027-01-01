package org.ecangi.agent.iaaa.cite

/** Small, language-agnostic highlighter for code blocks: comments, strings, numbers and common keywords. */
object CodeHighlight {
    enum class Kind { COMMENT, STRING, NUMBER, KEYWORD }
    data class Span(val start: Int, val end: Int, val kind: Kind)

    private val KEYWORDS = setOf(
        "fun", "val", "var", "class", "object", "interface", "return", "if", "else", "when", "for", "while", "in", "is",
        "import", "package", "def", "lambda", "function", "const", "let", "public", "private", "static", "void", "int",
        "new", "try", "catch", "finally", "throw", "null", "true", "false", "None", "True", "False",
        "select", "from", "where"
    )
    private val TOKEN = Regex(
        "(?<comment>//[^\\n]*|#[^\\n]*|/\\*[\\s\\S]*?\\*/)" +
            "|(?<string>\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')" +
            "|(?<number>\\b\\d+(?:\\.\\d+)?\\b)|(?<word>[A-Za-z_][A-Za-z_0-9]*)"
    )

    fun spans(code: String): List<Span> = TOKEN.findAll(code).mapNotNull { m ->
        val groups = m.groups as MatchNamedGroupCollection
        val kind = when {
            groups["comment"] != null -> Kind.COMMENT
            groups["string"] != null -> Kind.STRING
            groups["number"] != null -> Kind.NUMBER
            m.value in KEYWORDS -> Kind.KEYWORD
            else -> null
        }
        kind?.let { Span(m.range.first, m.range.last + 1, it) }
    }.toList()
}
