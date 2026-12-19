package org.ecangi.agent.voice.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSharePolicyTest {
    @Test fun aPlainQuestionAndPublicToolsNeedNoShareApproval() {
        assertFalse(VoiceSharePolicy.publicOnly(emptyList())); assertTrue(VoiceSharePolicy.publicOnly(listOf("get_time")))
        assertTrue(VoiceSharePolicy.publicOnly(listOf("web_search", "read_web_page")))
        assertTrue(VoiceSharePolicy.publicOnly(listOf("open_app", "remind_at")))
    }

    @Test fun anyPrivateSourceStillAsks() {
        assertFalse(VoiceSharePolicy.publicOnly(listOf("web_search", "gmail_open")))
        assertFalse(VoiceSharePolicy.publicOnly(listOf("read_document")))
        assertFalse(VoiceSharePolicy.publicOnly(listOf("recall_memory")))
        assertFalse(VoiceSharePolicy.publicOnly(listOf("photos_describe")))
        assertFalse(VoiceSharePolicy.publicOnly(listOf("read_notifications")))
    }
}
