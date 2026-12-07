package org.ecangi.agent.iaaa

import org.jsoup.nodes.Document

/**
 * C5.1: the identity a page declares about itself: title, language, publication and revision dates, author, publisher,
 * canonical address. Only what the page states is kept, never guessed; a missing field is simply absent. All of it is
 * SELF-DECLARED by the page: untrusted like its text, never independently established provenance (a canonical link is
 * the page's claim about its preferred address, not proof of origin).
 */
internal object PageMeta {
    private const val MAX = 200
    private val LD_PUBLISHED = Regex("\"datePublished\"\\s*:\\s*\"([^\"]{4,40})\"")
    private val LD_MODIFIED = Regex("\"dateModified\"\\s*:\\s*\"([^\"]{4,40})\"")

    fun read(doc: Document): Map<String, String> {
        fun meta(vararg keys: String): String? = keys.firstNotNullOfOrNull { k ->
            doc.selectFirst("meta[property=$k], meta[name=$k], meta[itemprop=$k]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
        }
        val ld = doc.select("script[type=application/ld+json]").joinToString("\n") { it.data() }
        val out = linkedMapOf<String, String?>(
            "title" to (meta("og:title") ?: doc.title().trim().takeIf { it.isNotEmpty() }),
            "language" to (doc.selectFirst("html")?.attr("lang")?.trim()?.takeIf { it.isNotEmpty() } ?: meta("og:locale", "language")),
            "published" to (meta("article:published_time", "datePublished", "citation_publication_date", "dc.date",
                "dcterms.date", "pubdate", "publishdate") ?: LD_PUBLISHED.find(ld)?.groupValues?.get(1)),
            // A <time> element may date anything (a comment, an event): kept apart, never as the publication date.
            "timeElement" to doc.selectFirst("article time[datetime], time[pubdate]")?.attr("datetime"),
            "modified" to (meta("article:modified_time", "og:updated_time", "dateModified", "dcterms.modified")
                ?: LD_MODIFIED.find(ld)?.groupValues?.get(1)),
            "author" to meta("author", "article:author", "citation_author", "dc.creator"),
            "publisher" to meta("og:site_name", "citation_publisher", "dc.publisher", "publisher"),
            "canonical" to doc.selectFirst("link[rel=canonical]")?.attr("href")?.trim()
        )
        return out.mapNotNull { (k, v) -> v?.trim()?.takeIf { it.isNotEmpty() }?.let { k to it.take(MAX) } }.toMap()
    }
}
