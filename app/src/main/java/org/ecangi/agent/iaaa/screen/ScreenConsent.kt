package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.mcp.McpFinancial
import org.ecangi.agent.iaaa.orchestra.OrchestraTurn
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** One request at work on the screen: which money apps he let Eagle into for this request only. */
internal class ScreenRun : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ScreenRun>
    private val apps: MutableSet<String> = ConcurrentHashMap.newKeySet()
    fun enter(app: String) { apps += app }
    fun entered(app: String): Boolean = app in apps
}

/** One act on the screen that only he may allow; [words] is the button's own text or the text to be typed. */
internal data class ScreenAct(val kind: Kind, val app: String, val words: String = "", val money: Boolean = false) {
    enum class Kind { ENTER, TAP, TYPE }
}

/**
 * His rule of 1 Jan 2027: money, and anything sent from the phone, happens with his direct permission for that exact
 * act. Eagle asks over the app he is looking at, and does it only after his yes. Nobody present, no answer, or Stop:
 * nothing is pressed. Password and login-code apps stay closed, and a phone reset is never done.
 */
internal object ScreenConsent {
    /** Shows the question; true = yes, false = no, null = no answer came or it could not be shown. */
    fun interface Asker { suspend fun ask(act: ScreenAct): Boolean? }

    const val DENIED = "DENIED_BY_OWNER"
    const val NO_ANSWER = "NEEDS_OWNER"
    const val PRIVATE = "PRIVATE_INPUT_BLOCKED"

    /** null = he said yes; otherwise why the act is not done. */
    suspend fun refusal(act: ScreenAct, asker: Asker): String? {
        if (coroutineContext[PhoneIntents.UnattendedKey] != null || coroutineContext[PhoneIntents.Owner] == null)
            return error(NO_ANSWER, "The owner is not here to allow it. Nothing was done; leave this step for him.")
        coroutineContext[OrchestraTurn]?.waitedForOwner()
        return when (asker.ask(act)) {
            true -> { coroutineContext[org.ecangi.agent.iaaa.actions.ActionTrail]?.approved(); null }
            false -> error(DENIED, "The owner said no to this step. Nothing was done. Do not ask for it again in " +
                "this request.")
            null -> error(NO_ANSWER, "The owner did not answer. Nothing was done; tell him which step waits for him.")
        }
    }

    /** Card numbers, passwords and codes are never typed by Eagle, with or without a yes. */
    fun privateText(text: String): String? = if (!McpFinancial.privateInput(JSONObject().put("text", text))) null else
        error(PRIVATE, "Passwords, codes and card or account numbers are typed by the owner himself. Nothing was " +
            "typed.")

    private fun error(code: String, message: String) = ScreenPolicy.error(code, message)
}
