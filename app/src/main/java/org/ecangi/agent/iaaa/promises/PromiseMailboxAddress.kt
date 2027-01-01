package org.ecangi.agent.iaaa.promises

import org.json.JSONObject

/** Parse exactly one visible mailbox; ambiguous or malformed party headers are not guessed. */
internal object PromiseMailboxAddress {
    private val email = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private const val MAILBOX_LIMIT = 380
    private const val ADDRESS_LIMIT = 254
    private const val LOCAL_PART_LIMIT = 64
    private const val LABEL_LIMIT = 80

    private val quotedName = Regex("""^"((?:[^"\\]|\\["\\])*)"$""")
    private val escape = Regex("""\\(["\\])""")
    private val domainLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

    fun parse(raw: String): JSONObject? {
        if (raw.length > MAILBOX_LIMIT || raw.any(Char::isISOControl)) return null
        return parseMailbox(raw.trim())
    }

    private fun parseMailbox(text: String): JSONObject? {
        val bracket = text.lastIndexOf('<')
        val address = splitAddress(text, bracket)?.takeIf(::validAddress) ?: return null
        val phrase = if (bracket < 0) "" else text.substring(0, bracket).trim()
        return label(phrase)?.let { name ->
            val masked = PromiseMailRead.maskText(name).take(LABEL_LIMIT)
            JSONObject().put("address", address).put("name", masked.ifBlank { address })
        }
    }

    private fun splitAddress(text: String, bracket: Int): String? = when {
        bracket < 0 -> text
        text.endsWith(">") -> text.substring(bracket + 1, text.lastIndex).trim()
        else -> null
    }

    private fun validAddress(address: String): Boolean {
        if (address.length > ADDRESS_LIMIT || !email.matches(address)) return false
        val local = address.substringBefore('@')
        return validLocal(local) && address.substringAfter('@').split('.').all(domainLabel::matches)
    }

    private fun validLocal(local: String): Boolean =
        local.length <= LOCAL_PART_LIMIT && !local.startsWith('.') && !local.endsWith('.') && ".." !in local

    private fun label(phrase: String): String? {
        val decoded = if (phrase.startsWith('"')) {
            quotedName.matchEntire(phrase)?.groupValues?.get(1)?.let { quoted ->
                escape.replace(quoted) { it.groupValues[1] }
            }
        } else phrase.takeUnless { name -> name.any { it in ",\"\\:()" } }
        return decoded?.takeUnless { name ->
            name.any { it in "<>;@" || Character.getType(it) == Character.FORMAT.toInt() }
        }
    }
}
