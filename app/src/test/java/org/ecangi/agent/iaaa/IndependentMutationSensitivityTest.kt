package org.ecangi.agent.iaaa

import java.io.ByteArrayInputStream
import org.ecangi.agent.iaaa.composio.GmailAttachmentFailure
import org.ecangi.agent.iaaa.composio.GmailAttachmentFiles
import org.ecangi.agent.iaaa.deepmemory.BackupDistance
import org.ecangi.agent.iaaa.diag.ServiceCredentialCheck
import org.ecangi.agent.iaaa.execution.TaskOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests derived from surviving source mutants, not from reading the mutation's output as product evidence. */
class IndependentMutationSensitivityTest {
    @Test fun allAdvertisedCloudAuthoritiesKeepTheirDistanceClassification() {
        val supported = listOf(
            "com.google.android.apps.docs.storage", "com.google.android.apps.docs.storage.legacy",
            "com.dropbox.product.android.dbapp.document_provider.documents", "com.dropbox.android.document",
            "com.microsoft.skydrive.content.StorageAccessProvider", "com.box.android.documents",
            "org.nextcloud.documents", "org.owncloud.documents"
        )
        supported.forEach { assertTrue(it, BackupDistance.away(it, "synthetic-document")) }
        assertFalse(BackupDistance.away("org.example.unverified", "synthetic-document"))
    }

    @Test fun ownerPriorityRemainsEquivalentInSupportedLanguages() {
        listOf("high", "urgent", "عاجل", "عالية", "haute", "urgente", " Haute ").forEach {
            assertEquals(it, TaskOrder.HIGH, TaskOrder.priorityOf(it))
        }
        listOf("low", "منخفضة", "basse").forEach { assertEquals(it, TaskOrder.LOW, TaskOrder.priorityOf(it)) }
        assertEquals(TaskOrder.NORMAL, TaskOrder.priorityOf("synthetic-unknown"))
    }

    @Test fun boundedAttachmentReadRejectsExactlyOneByteBeyondLimit() {
        val bytes = byteArrayOf(1, 2, 3)
        assertArrayEquals(bytes, GmailAttachmentFiles.bounded(ByteArrayInputStream(bytes), bytes.size))
        assertThrows(GmailAttachmentFailure::class.java) {
            GmailAttachmentFiles.bounded(ByteArrayInputStream(bytes + byteArrayOf(4)), bytes.size)
        }
    }

    @Test fun explicitSearchFailureCannotProveTheKeyEvenWithAResultsArray() {
        listOf(
            """{"success":false,"results":[]}""", """{"success":"false","results":[]}""",
            """{"success":"true","results":[]}""", """{"success":null,"results":[]}""",
            """{"success":1,"results":[]}"""
        ).forEach { raw -> assertFalse(raw, ServiceCredentialCheck.verifiedSearch("exa", "/search", 200, raw)) }
        assertTrue(ServiceCredentialCheck.verifiedSearch("exa", "/search", 200, """{"results":[]}"""))
        assertTrue(ServiceCredentialCheck.verifiedSearch("exa", "/search", 200, """{"success":true,"results":[]}"""))
    }

    @Test fun explicitNativeReceiptFlagsMustBeActualBooleans() {
        val call = NativeToolCall("fixture", "save_to_file", "{}")
        listOf("""{"saved":"false"}""", """{"saved":"true"}""", """{"ok":1}""",
            """{"success":null}""", """{"success":"true"}""").forEach {
            assertFalse(it, ReturnedToolResult.record(call, it).success)
        }
        assertTrue(ReturnedToolResult.record(call, """{"saved":true}""").success)
    }
}
