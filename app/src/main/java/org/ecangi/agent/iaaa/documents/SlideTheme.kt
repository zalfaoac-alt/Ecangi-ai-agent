package org.ecangi.agent.iaaa.documents

/** The colours and the font of every presentation Eagle makes: the same sky blue as the app, dark words on white. */
internal object SlideTheme {
    fun xml() = buildString {
        fun color(name: String, value: String) = "<a:$name><a:srgbClr val='$value'/></a:$name>"
        append("<a:theme xmlns:a='${SlideParts.DRAWING}' name='Eagle'><a:themeElements><a:clrScheme name='Eagle'>")
        listOf("dk1" to "0F2A44", "lt1" to "FFFFFF", "dk2" to "1B4664", "lt2" to "E8F3FD", "accent1" to "0369A1",
            "accent2" to "B45309", "accent3" to "047857", "accent4" to "6366F1", "accent5" to "B91C1C",
            "accent6" to "4E6A85", "hlink" to "0369A1", "folHlink" to "6366F1")
            .forEach { (name, value) -> append(color(name, value)) }
        append("</a:clrScheme><a:fontScheme name='Eagle'>")
        listOf("majorFont", "minorFont").forEach {
            append("<a:$it><a:latin typeface='Arial'/><a:ea typeface=''/><a:cs typeface='Arial'/></a:$it>")
        }
        val fill = "<a:solidFill><a:schemeClr val='phClr'/></a:solidFill>"
        append("</a:fontScheme><a:fmtScheme name='Eagle'>")
        append("<a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>")
        append("<a:ln w='9525'>$fill</a:ln>".repeat(3))
        append("</a:lnStyleLst><a:effectStyleLst>" + "<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3))
        append("</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme>")
        append("</a:themeElements></a:theme>")
    }
}
