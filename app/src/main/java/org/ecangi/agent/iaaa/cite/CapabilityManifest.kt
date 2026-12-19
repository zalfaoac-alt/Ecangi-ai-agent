package org.ecangi.agent.iaaa.cite

/** Built from what is really registered and enabled, so the agent never invents abilities — or denies real ones. */
object CapabilityManifest {
    /** Abilities Eagle has no module for at all. Every new module batch must update this list and its test. */
    val NOT_YET_AVAILABLE = listOf(
        "reading notifications or text messages",
        "reading or sending email",
        "making payments or purchases"
    )

    /** Modules that exist but the owner has switched off (names as shown to him). */
    private fun switchedOff(): List<String> = org.ecangi.agent.iaaa.modules.ModuleRegistry.activeOrNull()
        ?.rows?.value?.filter { !it.enabled }?.map { it.name }.orEmpty()

    fun build(tools: List<Pair<String, String>>, enabledModules: List<String>,
              offModules: List<String> = switchedOff()): String {
        val lines = mutableListOf("Tools available in this conversation:")
        tools.sortedBy { it.first }.forEach { (name, description) ->
            lines += "- $name: ${description.replace('\n', ' ').take(160)}"
        }
        lines += if (enabledModules.isEmpty()) "Enabled phone modules: none."
        else "Enabled phone modules: " + enabledModules.sorted().joinToString(", ") + "."
        if (offModules.isNotEmpty()) lines += "Phone modules that exist but are switched off: " +
            offModules.sorted().joinToString(", ") + ". If his request needs one of them, do not say you cannot: " +
            "tell him in one short line to turn it on in Eagle ⚙️ → «الوحدات / Modules» (and allow Android's permission), then ask him to repeat the request."
        lines += "App features the user operates: background research tasks that can be stopped " +
            "and resume after the app reopens, chat history, file attachments. Eagle has no voice or microphone: say so if asked."
        lines += "Not available yet: " + NOT_YET_AVAILABLE.joinToString("; ") + "."
        return lines.joinToString("\n")
    }
}
