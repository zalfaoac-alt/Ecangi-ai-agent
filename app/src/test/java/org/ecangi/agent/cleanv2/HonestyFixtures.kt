package org.ecangi.agent.cleanv2

import java.util.Locale
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.json.JSONObject

internal object HonestyFixtures {
    fun reply(content: String) = ChatTurn.Reply(ChatMessage("assistant", content), null, null)

    fun receipt(app: String, slug: String): JSONObject = JSONObject().put("toolkit", app).put("slug", slug)
        .put("success", true).put("result_type", "completed").put("read_only", true)

    fun composio(receipt: JSONObject) = rec("composio_execute", true, receipt.toString())

    fun english(block: () -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try { block() } finally { Locale.setDefault(previous) }
    }
}
