package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Test

class ToolPolicyHardeningTest {
    @Test fun explicitReadOnlyAndFailClosedUnknown() {
        listOf("arithmetic", "web_search", "resolve_installed_app", "gmail_read_message")
            .forEach { assertEquals(ToolPermission.READ_ONLY, ToolPolicy.permissionFor(it)) }
        listOf("accessibility_one_action", "navigate_device", "gmail_modify_labels",
            "save_to_file", "delete_authorized_documents", "index_approved_semantic_memory",
            "new_unknown_tool").forEach {
            assertEquals(ToolPermission.APPROVAL_REQUIRED, ToolPolicy.permissionFor(it))
        }
    }

    @Test fun negativeToolReceiptsAreNotSuccesses() {
        listOf("ACCESSIBILITY_NOT_ENABLED", "TARGET_NOT_FOUND", "ACTIVE_APP_MISMATCH",
            "APP_NOT_FOUND", "ANDROID_ACTION_REJECTED").forEach {
            assertTrue(ToolReceiptPolicy.isFailure("accessibility_one_action", """{"status":"$it"}"""))
        }
        assertTrue(ToolReceiptPolicy.isFailure("web_search", """{"results":[]}"""))
        assertTrue(ToolReceiptPolicy.isFailure("search_and_index_public_web",
            """{"results":[],"inspectedSources":[]}"""))
        assertFalse(ToolReceiptPolicy.isFailure("navigate_device",
            """{"status":"NAVIGATION_INTENT_SENT","verified_opened":false}"""))
        assertFalse(ToolReceiptPolicy.isFailure("arithmetic", """{"result":42}"""))
    }
}
