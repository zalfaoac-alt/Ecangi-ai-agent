package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject

/**
 * A service that stopped because its sign-in is no longer accepted. The receipt names which sign-in it is and where
 * the owner renews it, so the model does not guess a cause or try the same thing again, and the owner reads Eagle's
 * own sentence under the reply whatever the model wrote. No provider text, address or key is part of either.
 */
internal enum class SignInEnded(private val hint: String) {
    SERVICE_KEY("The Composio key is missing or no longer accepted. Do not retry. The owner renews it in Settings."),
    MAIL_PASSWORD("Google no longer accepts the saved app password of direct Gmail. Do not retry. " +
        "The owner enters a new one in Eagle's independence, Direct Gmail."),
    APP_ACCOUNT("The tool exists, but this app has no active sign-in: it expired or was never connected. " +
        "Offer composio_connect for this toolkit; do not look for another tool.");

    private fun words(app: String, question: String): String {
        val name = if (app.equals("gmail", ignoreCase = true)) "Gmail" else app
        return when (this) {
            SERVICE_KEY -> GmailIntentText.local(question,
                "لم يعد مفتاح Composio مقبولاً أو أنه غير محفوظ. ضع مفتاحاً جديداً في الإعدادات ثم أعد طلبك.",
                "La clé Composio manque ou n’est plus acceptée. Mettez-en une nouvelle dans les paramètres, " +
                    "puis redemandez.",
                "The Composio key is missing or no longer accepted. Put a new one in Settings, then ask again.")
            MAIL_PASSWORD -> GmailIntentText.local(question,
                "لم تعد Google تقبل كلمة مرور التطبيقات المحفوظة. ضع كلمة جديدة في «استقلال إيجل» ثم «Gmail المباشر».",
                "Google n’accepte plus le mot de passe d’application enregistré. Mettez-en un nouveau dans " +
                    "« Indépendance d’Eagle », « Gmail direct ».",
                "Google no longer accepts the saved app password. Put a new one in Eagle's independence, Direct Gmail.")
            APP_ACCOUNT -> GmailIntentText.local(question,
                "لا يوجد دخول فعّال إلى $name: انتهى أو لم يُربط بعد. اطلب من إيجل ربطه من جديد.",
                "Aucune connexion active à $name : expirée ou jamais établie. Demandez à Eagle de le reconnecter.",
                "There is no active sign-in to $name: it expired or was never connected. Ask Eagle to connect it again.")
        }
    }

    companion object {
        const val FIELD = "sign_in_ended"
        /** Only receipts Eagle itself wrote: a page or another server cannot put this sentence under a reply. */
        private val OWN_TOOLS = GmailTools.NAMES + GmailWriteIntent.names + ComposioExecutionTool.NAME

        fun of(failure: ComposioFailure): SignInEnded? = when {
            failure.diagnostic == MAIL_PASSWORD.name -> MAIL_PASSWORD
            failure.diagnostic == APP_ACCOUNT.name -> APP_ACCOUNT
            failure.code == ComposioError.AUTH -> SERVICE_KEY
            else -> null
        }

        /** What the model is told after a failed call: the ended sign-in, or the names that do exist. */
        fun guide(receipt: JSONObject, failure: ComposioFailure, sent: Boolean, known: List<String>): JSONObject {
            val ended = of(failure)
            val missing = !sent && failure.code == ComposioError.NOT_FOUND
            return when {
                ended != null -> receipt.put(FIELD, ended.name).put("hint", ComposioLinkState.hint(failure.code) ?: ended.hint).apply {
                    failure.app?.let { put("toolkit", it) }
                }
                // Live exam, Dec 11 2026: the model named tools that do not exist and then gave up.
                missing && known.isNotEmpty() -> receipt.put("tool_does_not_exist_use_one_of", JSONArray(known))
                missing -> receipt.put("hint", "call composio_search first; use only a tool_slug it returns")
                else -> receipt
            }
        }

        /** The sentences for the owner, one for each ended sign-in; null when none of these calls met one. */
        fun notice(records: List<ToolExecutionRecord>, question: String): String? {
            val receipts = records.filter { it.name in OWN_TOOLS }
                .mapNotNull { runCatching { JSONObject(it.output) }.getOrNull() }
            val working = receipts.filter { it.opt("success") == true }.map { it.optString("toolkit") }.toSet()
            return receipts.filter { it.opt("success") == false }.mapNotNull { receipt ->
                val ended = entries.firstOrNull { it.name == receipt.optString(FIELD) } ?: return@mapNotNull null
                val app = receipt.optString("toolkit").takeIf(ComposioClient::id) ?: "Composio"
                // The same app answered in this turn by another way: nothing for the owner to do about it now.
                if (app in working) null else ended.words(app, question)
            }.distinct().joinToString("\n").ifEmpty { null }
        }
    }
}
