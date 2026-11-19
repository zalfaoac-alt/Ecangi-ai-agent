package org.ignacio.next.core

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class SnapshotCodecTest {
    @Test fun conversationTaskAndApprovalRoundTripWithoutCrossTalk() {
        val one = Conversation.new("First chat")
        val two = Conversation.new("Second chat")
        val saved = Snapshot(
            conversations = listOf(one.copy(messages =
                listOf(Message.make("user", "Private first chat"))),
                two.copy(messages =
                    listOf(Message.make("user", "Separate second chat")))),
            tasks = listOf(StoredTask.make(one.id, "Hello", WorkMode.BACKGROUND)),
            approvals = listOf(ApprovalRequest.new("task-for-second-chat", two.id,
                "com.photos", "tap",
                "Delete", "Sensitive exact action")),
            config = UserConfig(Provider.OPENROUTER_FREE,
                "deep-placeholder", "free-placeholder", true)
        )
        val recovered = Snapshot.from(JSONObject(saved.json().toString()))
        assertEquals(saved, recovered)
        assertNotEquals(recovered.conversations[0].messages.first().text,
            recovered.conversations[1].messages.first().text)
        assertEquals(one.id, recovered.tasks.first().chatId)
        assertEquals(two.id, recovered.approvals.first().chatId)
    }
    @Test fun unknownSchemaMustNotBeAccepted() {
        val invalid = Snapshot.DEFAULT.json().put("schema", 999)
        assertThrows(IllegalArgumentException::class.java) {
            Snapshot.from(invalid)
        }
    }
}
