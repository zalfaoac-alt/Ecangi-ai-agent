package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/**
 * The owner's rule for mail deletion: allowed only after he approves with the consequences in front of him — which
 * action, how many messages, and whether it can be undone. Recognised by the connector's exact operation identifier,
 * never by wording in an email or a web page.
 */
internal object MailDeleteNotice {
    enum class Kind { TRASH, PERMANENT }

    private val countKeys = listOf("message_ids", "ids", "thread_ids")
    private val singleKeys = listOf("message_id", "thread_id", "id")

    /** Mail operations that remove messages; anything else is not a deletion. */
    fun kind(slug: String): Kind? = when {
        !slug.startsWith("GMAIL_") -> null
        "DELETE" in slug || "EMPTY_TRASH" in slug -> Kind.PERMANENT
        "TRASH" in slug -> Kind.TRASH
        else -> null
    }

    /** How many messages or threads the call names; null when the arguments do not say. */
    fun count(args: JSONObject): Int? {
        countKeys.firstNotNullOfOrNull { args.optJSONArray(it) }?.let { return count(it) }
        return if (singleKeys.any { args.optString(it).isNotBlank() }) 1 else null
    }

    private fun count(list: JSONArray): Int = (0 until list.length()).count { list.optString(it).isNotBlank() }

    private fun pick(lang: String, ar: String, en: String, fr: String) =
        when (lang) { "ar" -> ar; "fr" -> fr; else -> en }

    /** The consequence lines shown above the details of the approval, or null when the call is not a deletion. */
    fun text(slug: String, args: JSONObject, lang: String): String? {
        val kind = kind(slug) ?: return null
        val n = count(args)
        val how = when (kind) {
            Kind.PERMANENT -> pick(lang,
                "حذف نهائي: لا يمكن استرجاع الرسائل بعد ذلك، ولا حتى من سلة المهملات.",
                "Permanent deletion: the messages cannot be recovered afterwards, not even from Trash.",
                "Suppression définitive : les messages ne pourront plus être récupérés, même depuis la corbeille.")
            Kind.TRASH -> pick(lang,
                "نقل إلى سلة المهملات: يمكن استرجاعها من هناك لمدة محدودة قبل أن يحذفها البريد نهائياً.",
                "Move to Trash: they can be restored from there for a limited time before the mail service empties it.",
                "Déplacement vers la corbeille : récupérables pendant une durée limitée avant le vidage définitif.")
        }
        val howMany = when (n) {
            null -> pick(lang, "عدد الرسائل غير محدد في الطلب.", "The request does not say how many messages.",
                "Le nombre de messages n'est pas précisé.")
            else -> pick(lang, "عدد الرسائل أو المحادثات: $n", "Messages or threads affected: $n",
                "Messages ou fils concernés : $n")
        }
        return listOf(how, howMany).joinToString("\n")
    }
}
