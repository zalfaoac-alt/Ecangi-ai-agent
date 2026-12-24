package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailDeleteNoticeTest {
    @Test fun deletionsAreRecognisedByTheirOperationIdentifier() {
        assertEquals(MailDeleteNotice.Kind.PERMANENT, MailDeleteNotice.kind("GMAIL_DELETE_MESSAGE"))
        assertEquals(MailDeleteNotice.Kind.PERMANENT, MailDeleteNotice.kind("GMAIL_BATCH_DELETE_MESSAGES"))
        assertEquals(MailDeleteNotice.Kind.PERMANENT, MailDeleteNotice.kind("GMAIL_EMPTY_TRASH"))
        assertEquals(MailDeleteNotice.Kind.TRASH, MailDeleteNotice.kind("GMAIL_MOVE_TO_TRASH"))
    }

    @Test fun otherOperationsAndOtherAppsAreNotDeletions() {
        assertNull(MailDeleteNotice.kind("GMAIL_SEND_EMAIL"))
        assertNull(MailDeleteNotice.kind("GMAIL_FETCH_EMAILS"))
        assertNull(MailDeleteNotice.kind("GOOGLEDRIVE_DELETE_FILE"))
    }

    @Test fun theCountComesFromTheListOrTheSingleId() {
        assertEquals(3, MailDeleteNotice.count(JSONObject("""{"message_ids":["a","b","c"]}""")))
        assertEquals(2, MailDeleteNotice.count(JSONObject("""{"ids":["a","", "b"]}""")))
        assertEquals(1, MailDeleteNotice.count(JSONObject("""{"message_id":"a"}""")))
        assertNull(MailDeleteNotice.count(JSONObject("""{"query":"newsletters"}""")))
    }

    @Test fun permanentDeletionSaysItCannotBeUndoneInEveryLanguage() {
        val args = JSONObject("""{"message_ids":["a","b"]}""")
        assertTrue(MailDeleteNotice.text("GMAIL_DELETE_MESSAGE", args, "en")!!.contains("cannot be recovered"))
        assertTrue(MailDeleteNotice.text("GMAIL_DELETE_MESSAGE", args, "ar")!!.contains("لا يمكن استرجاع"))
        assertTrue(MailDeleteNotice.text("GMAIL_DELETE_MESSAGE", args, "fr")!!.contains("définitive"))
        assertTrue(MailDeleteNotice.text("GMAIL_DELETE_MESSAGE", args, "en")!!.contains("affected: 2"))
    }

    @Test fun trashSaysTheMessagesCanBeRestored() {
        val text = MailDeleteNotice.text("GMAIL_MOVE_TO_TRASH", JSONObject("""{"message_id":"a"}"""), "en")!!
        assertTrue(text.contains("restored"))
        assertTrue(text.contains("affected: 1"))
    }

    @Test fun anUnknownCountIsStatedNotGuessed() {
        val text = MailDeleteNotice.text("GMAIL_DELETE_MESSAGE", JSONObject(), "en")!!
        assertTrue(text.contains("does not say how many"))
    }

    @Test fun aNonDeletionHasNoNotice() {
        assertNull(MailDeleteNotice.text("GMAIL_SEND_EMAIL", JSONObject(), "en"))
    }
}
