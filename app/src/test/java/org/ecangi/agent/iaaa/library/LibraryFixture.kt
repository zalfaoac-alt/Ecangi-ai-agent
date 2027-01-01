package org.ecangi.agent.iaaa.library

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/** Made-up researches for the library's tests. */
internal object LibraryFixture {
    const val SOURCE = "11111111-1111-4111-8111-111111111111"
    fun item(id: String, at: Long = 1, question: String = "What does a solar inverter cost in Beirut?",
             report: String = "About 900 dollars.", project: String = "", chat: String = "", personal: Boolean = false) =
        LibraryItem(id, at, question, report, listOf(LibraryFact("An inverter costs 900 dollars", SOURCE, "https://a.example/p")), true,
            project, chat, personal)

    fun page(text: String = "An inverter costs 900 dollars.", source: String = SOURCE) =
        LibraryPage(source, "https://a.example/p", text, 1)

    fun read(text: String = "An inverter costs 900 dollars.", source: String = SOURCE) = record("read_web_page", JSONObject()
        .put("success", true).put("error", JSONObject.NULL).put("httpCode", 200).put("sourceId", source)
        .put("url", "https://a.example/p").put("text", text))

    fun record(name: String, body: JSONObject = JSONObject().put("success", true)) =
        ToolExecutionRecord("call-$name", name, true, body.toString(), transportSuccess = true)
}
