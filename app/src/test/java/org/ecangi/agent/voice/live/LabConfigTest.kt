package org.ecangi.agent.voice.live
import org.junit.Assert.*
import org.junit.Test

class LabConfigTest {
    private val raw = """{"project_info":{"project_id":"eagle-voice-lab","project_number":"123"},"client":[{"client_info":{"mobilesdk_app_id":"1:123:android:fixture","android_client_info":{"package_name":"org.ecangi.voicelab"}},"api_key":[{"current_key":"FAKE_TEST_ONLY"}]}]}"""
    @Test fun acceptsMatchingConfig() { assertEquals("1:123:android:fixture", LabConfig.parse(raw).appId) }
    @Test(expected=IllegalArgumentException::class) fun rejectsOtherPackage() { LabConfig.parse(raw.replace("org.ecangi.voicelab", "org.ignacio.aiagent")) }
    @Test(expected=IllegalArgumentException::class) fun rejectsOtherProject() { LabConfig.parse(raw.replace("eagle-voice-lab", "other-project")) }
    @Test(expected=IllegalArgumentException::class) fun rejectsWrongSender() { LabConfig.parse(raw.replace("1:123:android", "1:456:android")) }
    @Test fun acceptsUtf8Bom() { assertEquals("eagle-voice-lab", LabConfig.parse("\uFEFF" + raw).project) }
    @Test(expected=IllegalArgumentException::class) fun rejectsOversizedInput() { LabConfig.parse(" ".repeat(65537)) }
    @Test fun doesNotPrintKey() { assertFalse(LabConfig.parse(raw).toString().contains("FAKE_TEST_ONLY")) }
}
