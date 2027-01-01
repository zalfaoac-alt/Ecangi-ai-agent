package org.ecangi.agent.iaaa.composio

import java.nio.file.Files
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertFalse

internal object ComposioToolFixtures {
    private val root = Files.createTempDirectory("composio-more-fixture").toFile()

    fun tool(stopped: Boolean = false) = ComposioExecutionTool(
        { throw IllegalStateException("the client must not be reached") }, root,
        previewLanguage = { "en" }, stopped = { stopped })

    fun owner() = PhoneIntents.Owner("send my fixture request", "")

    fun call(args: JSONObject, context: CoroutineContext, stopped: Boolean = false): String {
        val reply = JSONObject(runBlocking(context) { tool(stopped).execute(args) })
        assertFalse(reply.getBoolean("success"))
        return reply.getJSONObject("error").getString("code")
    }

    fun request(slug: Any?, arguments: JSONObject? = JSONObject()): JSONObject = JSONObject().apply {
        if (slug != null) put("tool_slug", slug)
        if (arguments != null) put("arguments", arguments)
    }

    fun ready() = ComposioRun(SessionToolApproval()) + owner()
}
