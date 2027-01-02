package org.ecangi.agent.iaaa.scam

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SafePublicPageFetcher
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Helps him see a fraud before it costs him: what the links of a message show by themselves, and since when each site
 * exists. The link is never opened, and only the name of the site leaves the phone, to the public register of names.
 */
internal class LinkTool(
    private val register: suspend (String) -> String? = ::ask,
    private val today: () -> LocalDate = LocalDate::now
) : NativeTool {
    override val definition = ToolDefinition(NAME,
        "Facts about the links in a message, an email or a page, without opening them: the real site behind each link, a name " +
            "that imitates another one, and the date the site was registered. Use it whenever he asks whether something is " +
            "genuine, or when something he received asks for money, a code, a password, his data or a quick click. Then judge " +
            "the whole: who claims to write and from which address or number, what is asked, hurry, threat or too good an " +
            "offer, and how it must be paid; check the claimed sender by its own official site with a search. Say how sure " +
            "you are, what gives it away, and the one safe thing to do now. A site without bad signs is not thereby honest, " +
            "and a young site is not thereby a fraud.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("text", JSONObject().put("type", "string").put("description", "The message, or only its links")))
            .put("required", JSONArray().put("text")))

    override suspend fun execute(arguments: JSONObject): String {
        val links = LinkFacts.links(arguments.optString("text"))
        val dates = links.map { it.host }.distinct().associateWith { since(it) }
        return JSONObject().put("status", "ok").put("links", JSONArray(links.map { l ->
            val since = dates[l.host]
            JSONObject().put("link", l.link).put("real_site", l.shown).put("looks_like", l.looksLike ?: JSONObject.NULL)
                .put("signs", JSONArray(l.signs)).put("registered", since?.toString() ?: "not known")
                .put("days_old", since?.let { ChronoUnit.DAYS.between(it, today()).coerceAtLeast(0) } ?:
                    JSONObject.NULL)
        })).put("note", if (links.isEmpty()) "No link in this text: judge the words, the sender and what is asked." else "Nothing was opened.").toString()
    }

    private suspend fun since(host: String): LocalDate? {
        for (name in LinkFacts.registered(host)) register(name)?.let(::registration)?.let { return it }
        return null
    }

    companion object {
        const val NAME = "check_link"
        private val EVENT = Regex("\\{[^{}]*\"eventAction\"\\s*:\\s*\"registration\"[^{}]*\\}")
        private val DATE = Regex("\"eventDate\"\\s*:\\s*\"([^\"]+)\"")

        /** The day a name was registered, from the register's own answer (RDAP, RFC 9083). */
        fun registration(answer: String): LocalDate? = EVENT.find(answer)?.value?.let { DATE.find(it) }
            ?.groupValues?.get(1)?.let { d ->
            runCatching { Instant.parse(d).atZone(ZoneOffset.UTC).toLocalDate() }.getOrNull() ?:
                runCatching { LocalDate.parse(d.take(10)) }.getOrNull()
        }

        private val fetcher by lazy { SafePublicPageFetcher().apply { types = listOf("application/rdap+json",
            "application/json") } }
        private suspend fun ask(name: String): String? = fetcher.fetch("https://rdap.org/domain/$name").takeIf {
            it.success }?.text
    }
}
