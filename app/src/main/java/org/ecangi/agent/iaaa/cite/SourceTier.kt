package org.ecangi.agent.iaaa.cite

import org.json.JSONArray
import org.json.JSONObject

/**
 * Labels each search result by how much it can be trusted and puts the strongest first, so the model reads
 * official pages and real newsrooms before blogs, forums and social posts. Pure; no network.
 */
object SourceTier {
    const val OFFICIAL = "official"; const val NEWS = "news"; const val REFERENCE = "reference"
    const val OTHER = "other"; const val SOCIAL = "social_or_forum"

    private val OFFICIAL_HOST = Regex("(?:^|\\.)(?:gov|gouv|gob|mil|int)(?:\\.[a-z]{2})?$|(?:^|\\.)go\\.(?:jp|kr|id|th|ke|tz|ug|cr)$|(?:^|\\.)edu(?:\\.[a-z]{2})?$|(?:^|\\.)ac\\.[a-z]{2}$")
    private val OFFICIAL_ORGS = setOf("un.org", "who.int", "worldbank.org", "imf.org", "oecd.org", "europa.eu", "bdl.gov.lb",
        "ilo.org", "wfp.org", "unhcr.org", "unicef.org", "iea.org", "fao.org", "federalreserve.gov", "ecb.europa.eu")
    private val NEWS_HOSTS = setOf("reuters.com", "apnews.com", "bbc.com", "bbc.co.uk", "aljazeera.net", "aljazeera.com", "afp.com",
        "france24.com", "lorientlejour.com", "naharnet.com", "annahar.com", "nna-leb.gov.lb", "the961.com", "lbcgroup.tv",
        "mtv.com.lb", "aljadeed.tv", "bloomberg.com", "ft.com", "nytimes.com", "theguardian.com", "washingtonpost.com",
        "wsj.com", "economist.com", "cnbc.com", "lemonde.fr", "skynewsarabia.com", "alarabiya.net", "asharq.com",
        "lebanondebate.com", "almodon.com", "nidaalwatan.com", "independent.co.uk", "dw.com", "euronews.com", "cnn.com")
    private val REFERENCE_HOSTS = setOf("wikipedia.org", "britannica.com", "investopedia.com")
    private val SOCIAL_HOSTS = setOf("reddit.com", "quora.com", "facebook.com", "x.com", "twitter.com", "tiktok.com", "instagram.com",
        "pinterest.com", "youtube.com", "medium.com", "blogspot.com", "wordpress.com", "tumblr.com", "linkedin.com", "telegram.me",
        "t.me", "threads.net", "answers.com", "brainly.com")

    private fun host(url: String): String = runCatching { java.net.URI(url.trim()).host.orEmpty() }.getOrDefault("")
        .lowercase().removePrefix("www.").removePrefix("m.")

    private fun inSet(host: String, set: Set<String>) = set.any { host == it || host.endsWith(".$it") }

    fun of(url: String): String {
        val h = host(url)
        return when {
            h.isEmpty() -> OTHER
            inSet(h, SOCIAL_HOSTS) -> SOCIAL
            inSet(h, NEWS_HOSTS) -> NEWS
            OFFICIAL_HOST.containsMatchIn(h) || inSet(h, OFFICIAL_ORGS) -> OFFICIAL
            inSet(h, REFERENCE_HOSTS) -> REFERENCE
            else -> OTHER
        }
    }


    /**
     * Each hit gets "tier". The search engine's relevance order is kept (deep research reads the first pages),
     * except that social posts and forums move to the end.
     */
    fun rank(hits: JSONArray): JSONArray {
        val rows = (0 until hits.length()).mapNotNull { hits.optJSONObject(it) }
            .map { JSONObject(it.toString()).put("tier", of(it.optString("url"))) }
        return JSONArray().apply { rows.sortedBy { if (it.optString("tier") == SOCIAL) 1 else 0 }.forEach { put(it) } }
    }

    const val NOTE = "Each result has a source tier: prefer 'official' and 'news' pages that answer the question; a 'social_or_forum' " +
        "page is never evidence for a fact; cite the strongest page that states the fact. The tier is only a starting " +
        "point: authority depends on the claim (the original document, the body concerned, its jurisdiction and date)."
}
