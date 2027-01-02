package org.ecangi.agent.iaaa.research

import java.time.LocalDate

/** A search kept to one site or to pages from a day on. What is not a plain site name or a real day narrows nothing. */
internal object SearchNarrow {
    private val SITE = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")

    fun site(raw: String): String =
        raw.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore(
            '/')
            .takeIf { it.length <= 253 && SITE.matches(it) }.orEmpty()

    /** A day in the future would find nothing. */
    fun since(raw: String, today: LocalDate = LocalDate.now()): String =
        runCatching { LocalDate.parse(raw.trim()) }.getOrNull()?.takeIf { it <= today }?.toString().orEmpty()
}
