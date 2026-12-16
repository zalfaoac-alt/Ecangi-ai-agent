package org.ecangi.agent.cleanv2.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceResultBindingTest {
    @Test fun exactForegroundRequestCanConsumeTheResultOnlyOnce() {
        val binding = LiveVoiceResultBinding()
        binding.preview("chat-a", "Read my calendar")
        val ticket = checkNotNull(binding.begin("chat-a", "Read my calendar", false, false))
        assertTrue(binding.take(ticket, "chat-a", foreground = true, stopped = false))
        assertFalse(binding.take(ticket, "chat-a", foreground = true, stopped = false))
    }

    @Test fun editedDraftAttachmentRetryAndOtherChatCannotClaimTheVoiceResult() {
        val binding = LiveVoiceResultBinding()
        val text = "Read my calendar"
        binding.preview("chat-a", text)
        assertNull(binding.begin("chat-a", "Delete my calendar", false, false))
        assertNull(binding.begin("chat-a", text, false, false))
        binding.preview("chat-a", text)
        assertNull(binding.begin("chat-a", text, true, false))
        binding.preview("chat-a", text)
        assertNull(binding.begin("chat-a", text, false, true))
        binding.preview("chat-a", text)
        assertNull(binding.begin("chat-b", text, false, false))
    }

    @Test fun stopBackgroundAndChatChangeInvalidateACompletedRequest() {
        val binding = LiveVoiceResultBinding()
        val text = "Read my calendar"
        binding.preview("chat-a", text)
        val stopped = checkNotNull(binding.begin("chat-a", text, false, false))
        assertFalse(binding.take(stopped, "chat-a", foreground = true, stopped = true))
        assertFalse(binding.take(stopped, "chat-a", foreground = true, stopped = false))
        binding.preview("chat-a", text)
        val background = checkNotNull(binding.begin("chat-a", text, false, false))
        assertFalse(binding.take(background, "chat-a", foreground = false, stopped = false))
        binding.preview("chat-a", text)
        val wrongChat = checkNotNull(binding.begin("chat-a", text, false, false))
        assertFalse(binding.take(wrongChat, "chat-b", foreground = true, stopped = false))
    }

    @Test fun lateOldRequestCannotConsumeANewerRequestAndStopClearsIt() {
        val binding = LiveVoiceResultBinding()
        val text = "Read my calendar"
        binding.preview("chat-a", text)
        val old = checkNotNull(binding.begin("chat-a", text, false, false))
        binding.preview("chat-a", text)
        val newer = checkNotNull(binding.begin("chat-a", text, false, false))
        assertFalse(binding.take(old, "chat-a", foreground = true, stopped = false))
        assertTrue(binding.take(newer, "chat-a", foreground = true, stopped = false))
        binding.preview("chat-a", text)
        val after = checkNotNull(binding.begin("chat-a", text, false, false))
        binding.invalidate()
        assertFalse(binding.take(after, "chat-a", foreground = true, stopped = false))
    }
}
