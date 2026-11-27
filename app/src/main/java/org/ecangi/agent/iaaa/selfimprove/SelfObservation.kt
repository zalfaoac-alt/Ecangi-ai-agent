package org.ecangi.agent.iaaa.selfimprove

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONObject

/** SI v1: turns one finished request into failure-log events. Never throws: observing must not break a reply. */
object SelfObservation {
    const val LOW_SHARE = 0.6

    fun observe(log: FailureLog?, question: String, answer: AgentAnswer, backedShare: Double?, prompt: String = question) {
        log ?: return  // a temporary chat leaves no trace
        runCatching {
            answer.toolResults.filter { !it.success }.forEach { r ->
                val o = runCatching { JSONObject(r.output) }.getOrNull()
                val host = o?.optString("url")?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty()
                val reason = o?.optString("failureReason")?.takeIf { it.isNotBlank() && it != "null" }
                log.record(FailureLog.Kind.TOOL_FAILURE, r.name + if (host.isEmpty()) "" else ":$host",
                    listOfNotNull(question, reason).joinToString(" — "))
            }
            if (ProviderFailure.isFailure(answer, prompt))
                log.record(FailureLog.Kind.PROVIDER_ERROR, "unreachable", question)
            else if (backedShare != null && backedShare < LOW_SHARE)
                log.record(FailureLog.Kind.LOW_VERIFICATION, "research", question)
        }
    }

    /** A request that failed with an exception (key, balance, rate limit...). */
    fun observeError(log: FailureLog?, question: String, error: Throwable) {
        log ?: return
        runCatching {
            val code = Regex("HTTP (\\d{3})").find(error.message.orEmpty())?.value ?: error.javaClass.simpleName
            log.record(FailureLog.Kind.PROVIDER_ERROR, code, question)
        }
    }
}
