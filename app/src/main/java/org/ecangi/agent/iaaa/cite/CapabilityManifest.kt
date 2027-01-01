package org.ecangi.agent.iaaa.cite

/** Built from what is really registered and enabled, so the agent never invents abilities — or denies real ones. */
object CapabilityManifest {
    /** Abilities Eagle has nothing for at all. Every new module batch must update this list and its test. */
    val NOT_YET_AVAILABLE = listOf("reading text messages (SMS)", "making payments or purchases")

    /** Abilities that depend on a tool being offered in this conversation. */
    private val DEPENDENT = listOf("read_notifications" to "reading notifications",
        "gmail_" to "reading or sending email")

    /** Modules that exist but the owner has switched off (names as shown to him). */
    private fun switchedOff(): List<String> = org.ecangi.agent.iaaa.modules.ModuleRegistry.activeOrNull()
        ?.rows?.value?.filter { !it.enabled }?.map { it.name }.orEmpty()

    fun build(tools: List<Pair<String, String>>, enabledModules: List<String>,
              offModules: List<String> = switchedOff(), mind: String? = null): String {
        // Each tool's own description travels with its definition; the names are enough here.
        val lines = mutableListOf("Tools available in this conversation: " +
            tools.map { it.first }.sorted().joinToString(", ").ifEmpty { "none" } + ".")
        lines += if (enabledModules.isEmpty()) "Enabled phone modules: none."
        else "Enabled phone modules: " + enabledModules.sorted().joinToString(", ") + "."
        if (offModules.isNotEmpty()) lines += "Phone modules that exist but are switched off: " +
            offModules.sorted().joinToString(", ") + ". If his request needs one of them, do not say you cannot: " +
            "tell him in one short line to turn it on in Eagle ⚙️ → «الوحدات / Modules» (and allow Android's permission), then ask him to repeat the request."
        lines += "App features the user operates: background research tasks that can be stopped " +
            "and resume after the app reopens, chat history, file attachments, a microphone button that writes " +
            "what he says into the message box, and a button that reads an answer aloud. There is no live voice conversation."
        mind?.let { lines += "The model that normally writes your replies here: $it. When another service answers, " +
            "the app writes its name above that reply. If he asks who answers, say exactly this." }
        val missing = DEPENDENT.filter { (start, _) -> tools.none { it.first.startsWith(start) } }.map { it.second }
        lines += "Not available now: " + (missing + NOT_YET_AVAILABLE).joinToString("; ") + "."
        return lines.joinToString("\n")
    }
}
