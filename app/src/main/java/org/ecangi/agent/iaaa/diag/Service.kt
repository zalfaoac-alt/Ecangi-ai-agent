package org.ecangi.agent.iaaa.diag

import java.security.MessageDigest

/**
 * One outside service Eagle depends on. [name] is what he called it, or its address; it is kept sealed on the phone and
 * shown only to him. Reports carry [label], which names the kind and a short mark that tells two of a kind apart.
 */
internal data class Service(val kind: Kind, val name: String = "") {
    enum class Kind(val title: String, val component: String, val main: Boolean) {
        DEEPSEEK("DeepSeek", "provider", true), GEMINI("Gemini", "provider", false),
        MODEL("Another model service", "provider", true), COMPOSIO("Composio", "connector", true),
        EXA("Exa", "provider", false), TAVILY("Tavily", "provider", false),
        GMAIL("Gmail (direct)", "connector", true), MCP("MCP server", "connector", false)
    }

    val id: String get() = if (name.isEmpty()) kind.name else kind.name + ":" + digest()
    val label: String get() = if (name.isEmpty()) kind.title else kind.title + " #" + mark()
    /** For his own screen. */
    val shown: String get() = if (name.isEmpty()) kind.title else name

    private fun digest(): String = MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private fun mark(): String = digest().take(MARK_LENGTH)

    private companion object { const val MARK_LENGTH = 12 }
}

/** Why a service did not answer, by what it said or did; [soon] = it usually passes by itself. */
internal enum class Fault(val reason: String, val soon: Boolean) {
    KEY_REFUSED("the service refused the key or the sign-in", false),
    NO_BALANCE("the account has no balance", false),
    LIMIT("the service limits the number of requests", true),
    SERVER("the service has an error of its own", true),
    TIMEOUT("the service did not answer in time", true),
    UNREACHABLE("the service could not be reached although the phone was online", true);

    companion object {
        private const val UNAUTHORIZED = 401
        private const val PAYMENT = 402
        private const val FORBIDDEN = 403
        private const val TOO_MANY = 429
        private val broken = 500..599

        /** Null for an answer that says nothing against the service: a success, or a request it rightly refused. */
        fun of(status: Int): Fault? = when (status) {
            UNAUTHORIZED, FORBIDDEN -> KEY_REFUSED
            PAYMENT -> NO_BALANCE
            TOO_MANY -> LIMIT
            in broken -> SERVER
            else -> null
        }
    }
}
