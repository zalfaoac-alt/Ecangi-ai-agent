package org.ecangi.agent.cleanv2

import java.util.Locale

/** Runs [body] as if Eagle's language were [tag], then puts the old one back. */
internal fun <T> speaking(tag: String, body: () -> T): T {
    val before = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag(tag))
    return try { body() } finally { Locale.setDefault(before) }
}
