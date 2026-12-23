package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.diag.ToolFailureHistory.Action
import org.ecangi.agent.iaaa.diag.ToolFailureHistory.Code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolFailureHistoryMoreTest {
    @Test fun everyToolNameMapsToItsOwnOwnerFacingAction() {
        val expected = mapOf(
            "web_search" to Action.SEARCH, "read_web_page" to Action.WEB_PAGE, "read_saved_file" to Action.READ_FILE,
            "read_document" to Action.READ_DOCUMENT, "save_to_file" to Action.WRITE_FILE,
            "create_document" to Action.DOCUMENT, "arithmetic" to Action.CALCULATE, "gmail_list" to Action.GMAIL_LIST,
            "gmail_open" to Action.GMAIL_OPEN, "composio_execute" to Action.CONNECTOR,
            "read_calendar" to Action.CALENDAR, "find_contact" to Action.CONTACT,
            "compose_message" to Action.DRAFT_MESSAGE, "dial" to Action.CALL, "open_app" to Action.OPEN_APP,
            "screen_tap" to Action.SCREEN, "screen_home" to Action.SCREEN, "photos_find" to Action.PHOTOS,
            "photos_share" to Action.PHOTOS, "remind_at" to Action.SCHEDULE, "set_timer" to Action.SCHEDULE,
            "remember" to Action.MEMORY, "recall" to Action.MEMORY, "project_list" to Action.PROJECT,
            "project_update" to Action.PROJECT, "anything_else" to Action.OTHER
        )
        expected.forEach { (tool, action) -> assertEquals(tool, action, Action.of(tool)) }
    }

    @Test fun plainCodesMapToTheirReason() {
        val expected = mapOf(
            "READ_TIMEOUT" to Code.TIMEOUT, "NO_NETWORK" to Code.NETWORK_UNAVAILABLE,
            "UnknownHostException" to Code.NETWORK_UNAVAILABLE, "AUTH" to Code.AUTHENTICATION_REQUIRED,
            "PROVIDER" to Code.REMOTE_ERROR, "UNAVAILABLE" to Code.REMOTE_ERROR, "CONFLICT" to Code.CONFLICT,
            "UNSUPPORTED" to Code.UNSUPPORTED, "RATE_LIMITED" to Code.RATE_LIMIT, "FILE_NOT_FOUND" to Code.NOT_FOUND,
            "ANDROID_PERMISSION_DENIED" to Code.DEVICE_PERMISSION_REQUIRED, "INVALID_ARGUMENT" to Code.INVALID_INPUT,
            "ENOSPC" to Code.STORAGE_ERROR, "ALARM_REGISTRATION_FAILED" to Code.ALARM_REGISTRATION_FAILED,
            "WHATSAPP_NOT_INSTALLED" to Code.WHATSAPP_NOT_INSTALLED, "BUDGET_REACHED" to Code.POLICY_REFUSAL,
            "OUTCOME_UNKNOWN_NO_RETRY" to Code.OUTCOME_UNKNOWN, "ERROR" to Code.TOOL_FAILED,
            "something unreadable" to Code.RECEIPT_INVALID
        )
        expected.forEach { (output, code) -> assertEquals(output, code, Code.of(output)) }
    }

    @Test fun aWrappedFailureIsClassifiedByItsExceptionName() {
        assertEquals(Code.TIMEOUT, Code.of("TOOL_FAILED:SocketTimeoutException"))
        assertEquals(Code.NETWORK_UNAVAILABLE, Code.of("TOOL_FAILED:ConnectException"))
        assertEquals(Code.STORAGE_ERROR, Code.of("TOOL_FAILED:IOException"))
        assertEquals(Code.TOOL_FAILED, Code.of("TOOL_FAILED:IllegalStateException"))
    }

    @Test fun httpStatusDecidesWhenTheReceiptCarriesOne() {
        assertEquals(Code.RATE_LIMIT, Code.of("""{"httpCode":429}"""))
        assertEquals(Code.TIMEOUT, Code.of("""{"httpCode":408}"""))
        assertEquals(Code.WEB_ACCESS_DENIED, Code.of("""{"httpCode":403}"""))
        assertEquals(Code.REMOTE_ERROR, Code.of("""{"httpCode":503}"""))
        assertEquals(Code.NOT_FOUND, Code.of("""{"httpCode":404}"""))
    }

    @Test fun ownerDecisionsAreNeverFailures() {
        assertNull(Code.of("STOPPED_BY_OWNER"))
        assertNull(Code.of("""{"code":"DENIED_BY_OWNER"}"""))
    }
}
