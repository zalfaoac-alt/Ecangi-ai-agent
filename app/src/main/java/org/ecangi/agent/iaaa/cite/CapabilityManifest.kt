package org.ecangi.agent.iaaa.cite

/** Built from what is really registered and enabled, so the agent never invents abilities. */
object CapabilityManifest {
    /** Every new module batch must update this list and its test. */
    val NOT_YET_AVAILABLE = listOf(
        "controlling other apps or the phone screen",
        "reading notifications or text messages",
        "organizing or deleting photos and files on the device",
        "reading or sending email",
        "making payments or purchases"
    )

    fun build(tools: List<Pair<String, String>>, enabledModules: List<String>): String {
        val lines = mutableListOf("Tools available in this conversation:")
        tools.sortedBy { it.first }.forEach { (name, description) ->
            lines += "- $name: ${description.replace('\n', ' ').take(160)}"
        }
        lines += if (enabledModules.isEmpty()) "Enabled phone modules: none."
        else "Enabled phone modules: " + enabledModules.sorted().joinToString(", ") + "."
        lines += "App features the user operates: background research tasks that can be stopped " +
            "and resume after the app reopens, voice input, read-aloud, chat history, file attachments."
        lines += "Not available yet: " + NOT_YET_AVAILABLE.joinToString("; ") + "."
        return lines.joinToString("\n")
    }
}
