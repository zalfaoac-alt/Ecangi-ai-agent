package org.ecangi.agent.iaaa.scam

import java.net.IDN
import java.net.URI
import java.text.Normalizer

/**
 * What a link shows by itself, without opening it. Facts only: whether it is a trap is weighed by the mind, with the
 * rest.
 */
internal object LinkFacts {
    data class Link(val link: String, val host: String, /** The name as a reader sees it. */ val shown: String,
                    /** The Latin name it can be taken for, when its letters are not what they look like. */ val looksLike: String?,
                    val signs: List<String>)

    private val LINK = Regex(
        "(?i)\\b(?:https?://|www\\.)[^\\s<>\"'«»،؛]+|\\b(?:[\\p{L}\\p{N}-]+\\.)+[\\p{L}]{2,}(?:/[^\\s<>\"'«»،؛]*)?")
    private val IPV4 = Regex("\\d{1,3}(?:\\.\\d{1,3}){3}")
    private const val MANY_PARTS = 5

    /** Letters of other alphabets that are drawn like a Latin one. */
    private val TWINS = ("аa еe оo рp сc хx уy іi јj ѕs һh ԁd ԛq ԝw ӏl вb нh кk мm тt " +
        "αa οo ρp νv υu ιi κk τt εe ηn ɡg ı" + "i").split(' ').associate { it[0] to it[1] }

    fun links(text: String): List<Link> = LINK.findAll(text).map {
        it.value.trimEnd('.', ',', ')', ']', '!', '?', ':', ';', '؟') }
        .distinct().mapNotNull(::read).distinctBy { it.link }.toList()

    private fun read(raw: String): Link? {
        val full = if (raw.contains("://")) raw else "https://$raw"
        val authority = full.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        val named = authority.substringAfterLast('@').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else
            it.substringBefore(':') }
            .trimEnd('.').lowercase(java.util.Locale.ROOT)
        val host = runCatching { IDN.toASCII(named) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val shown = runCatching { IDN.toUnicode(host) }.getOrDefault(host)
        val twin = shown.map { TWINS[it] ?: it }.joinToString("").let {
            Normalizer.normalize(it, Normalizer.Form.NFD).replace(Regex("\\p{Mn}"), "") }
        val address = IPV4.matches(host) || host.startsWith("[")
        val scripts = shown.filter { it.isLetter() }.map { Character.UnicodeScript.of(it.code) }.distinct()
        val rest = full.substringAfter("://").removePrefix(authority)
        return Link(raw, host, shown, twin.takeIf { it != shown && it.all { c -> c.code < ASCII } }, listOfNotNull(
            "not encrypted (http)".takeIf { full.startsWith("http://", true) },
            "a bare number instead of a name".takeIf { address },
            "a name before @ that is not the real site; the real one is $shown".takeIf { '@' in authority },
            "letters of different alphabets in one name".takeIf { scripts.size > 1 },
            "an unusual port".takeIf { runCatching { URI(full).port }.getOrDefault(-1) !in setOf(-1, 80, 443) },
            "many parts in the name: only the last ones say whose site it is".takeIf {
                !address && host.split('.').size >= MANY_PARTS },
            "another address hidden inside it".takeIf { Regex("(?i)https?(?:://|%3a%2f%2f)").containsMatchIn(rest) }))
    }

    /** The names a registry may know this site by, the shortest first: example.com, then example.co.uk. */
    fun registered(host: String): List<String> {
        val parts = host.split('.')
        return if (IPV4.matches(host) || host.startsWith("[") || parts.size < 2) emptyList()
        else (2..minOf(3, parts.size)).map { parts.takeLast(it).joinToString(".") }
    }

    private const val ASCII = 128
}
