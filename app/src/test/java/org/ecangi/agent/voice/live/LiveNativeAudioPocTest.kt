package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveNativeAudioPocTest {
    @Test fun everyToolCallIsRefusedAndKeepsItsId() {
        val call = FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive("افتح الصور")), "call-7")
        val response = LiveNativeAudioPoc.refuse(call)
        assertEquals("ask_eagle", response.name)
        assertEquals("call-7", response.id)
        assertEquals("POC_NO_ACTIONS", (response.response["status"] as JsonPrimitive).content)
    }
}
