package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WebPageReaderNativeToolTest {
    @Test fun declaresReadOnlyResearchInterface() {
        val definition = WebPageReaderNativeTool().definition
        assertEquals("read_web_page", definition.name)
        assertEquals("url", definition.parameters.getJSONArray("required").getString(0))
    }
    @Test fun rejectsNonHttpsAndInternalHosts() {
        runBlocking {
            val reader = WebPageReaderNativeTool()
            for (url in listOf("http://example.com/hello", "https://localhost/hello",
                "https://127.0.0.1/private", "file:///etc/passwd")) {
                try {
                    reader.execute(JSONObject().put("url", url))
                    fail("Unsafe URL accepted: $url")
                } catch (_: IllegalArgumentException) { }
            }
        }
    }
}
