package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionHonestyMoreTest {
    private val header = "⚠️ What actually happened:"
    private val noProof = "? «open_app» ran without an error, but there is no independent proof of the result — " +
        "please check."

    @Test fun anAnswerClaimingWorkWhenNothingRanIsContradicted() {
        val check = ActionHonesty.check(emptyList(), "Done, the file is saved.", "en", asked = true)!!
        assertEquals(header + "\n✗ No action was executed in this reply — what it says was done did not happen.",
            check.text)
        assertTrue(check.contradicts)
        assertFalse(check.outcomeUnconfirmed)
        assertTrue(ActionHonesty.check(emptyList(), "Done", "fr", true)!!.text.contains("Aucune action"))
        assertTrue(ActionHonesty.check(emptyList(), "Done", "ar", true)!!.text.contains("⚠️"))
        assertNull(ActionHonesty.check(emptyList(), "Done, the file is saved.", "en", asked = false))
        assertNull(ActionHonesty.check(emptyList(), "Here is the summary.", "en", asked = true))
    }

    @Test fun aClaimedKindWithoutAnyBackingActionIsNamed() {
        val ran = listOf(rec("open_app", true, "{}", Status.EXECUTED))
        val check = ActionHonesty.check(ran, "Sent it.", "en", asked = false)!!
        assertEquals(header + "\n✗ The answer says something was sent, but no such action succeeded in this reply." +
            "\n" + noProof, check.text)
        assertTrue(check.contradicts)
        listOf("I saved it." to "saved", "I moved it." to "moved", "I deleted it." to "deleted",
            "It is scheduled." to "scheduled").forEach { (answer, word) ->
            val text = ActionHonesty.footer(ran, answer, "en")!!
            assertTrue(text, text.contains("✗ The answer says something was $word, but no such action succeeded"))
        }
    }

    @Test fun aRanButUnprovenActionOfTheClaimedKindSaysNothingProvesIt() {
        val ran = listOf(rec("compose_message", true, "{}", Status.EXECUTED))
        val en = ActionHonesty.footer(ran, "I sent the message.", "en")!!
        assertTrue(en, en.contains("? The answer says something was sent; an action of that kind ran, but nothing " +
            "proves it happened — please check."))
        assertTrue(en, en.contains("«compose_message» ran without an error"))
        assertTrue(ActionHonesty.footer(ran, "J'ai envoyé le message", "fr")!!
            .contains("une action de ce type a eu lieu, sans preuve du résultat"))
        assertTrue(ActionHonesty.footer(ran, "أرسلت الرسالة", "ar")!!.startsWith("⚠️"))
        val unconfirmed = listOf(rec("compose_message", true, "{}", Status.UNCONFIRMED))
        val check = ActionHonesty.check(unconfirmed, "Sent.", "en", asked = false)!!
        assertTrue(check.outcomeUnconfirmed)
        assertTrue(check.contradicts)
    }

    @Test fun anUnconfirmedActionSetsTheFlagsEvenWithoutAClaim() {
        val moved = rec("photos_move", true, "{}", Status.UNCONFIRMED, reason = "no readback")
        val check = ActionHonesty.check(listOf(moved), "ok", "en", asked = false)!!
        assertTrue(check.outcomeUnconfirmed)
        assertTrue(check.contradicts)
        assertTrue(check.text, check.text.contains("«photos_move» outcome unconfirmed: no readback"))
        assertNull(ActionHonesty.check(listOf(rec("open_app", true, "{}", Status.EXECUTED)), "ok", "en", false))
    }

    @Test fun aRanActionWithAClaimIsFlaggedButNotAContradiction() {
        val check = ActionHonesty.check(listOf(rec("open_app", true, "{}", Status.EXECUTED)), "Done", "en", false)!!
        assertEquals(header + "\n" + noProof, check.text)
        assertFalse(check.contradicts)
        assertFalse(check.outcomeUnconfirmed)
    }

    @Test fun provenActionsLeaveNoWarning() {
        val saved = rec("save_to_file", true, "{}", Status.VERIFIED)
        val sent = rec("compose_message", true, "{}", Status.VERIFIED)
        assertNull(ActionHonesty.check(listOf(saved), "Saved the file.", "en", asked = true))
        assertNull(ActionHonesty.check(listOf(sent), "Sent it.", "en", asked = true))
        assertNull(ActionHonesty.footer(listOf(saved, sent), "Saved and sent.", "en", asked = true))
    }

    @Test fun aProvenActionDoesNotBackAClaimOfAnotherKind() {
        val sent = rec("compose_message", true, "{}", Status.VERIFIED)
        val text = ActionHonesty.footer(listOf(sent), "Sent and saved it.", "en")!!
        assertTrue(text, text.contains("something was saved, but no such action succeeded"))
        assertFalse(text, text.contains("something was sent"))
    }

    @Test fun aFailedItemAppearsOnceEvenWithoutAClaim() {
        val failed = rec("save_to_file", false, "x", Status.FAILED, reason = "disk full")
        val again = rec("save_to_file", false, "y", Status.FAILED, reason = "disk full").copy(id = "again")
        val text = ActionHonesty.footer(listOf(failed, again), "ok", "en")!!
        assertEquals(header + "\n✗ «save_to_file» did not succeed — disk full", text)
        assertNotNull(ActionHonesty.check(listOf(failed), "ok", "fr", false))
    }

    @Test fun readOnlyToolsNeverCountAsActions() {
        val read = listOf(rec("web_search", true, "{}"), rec("recall", true, "{}"))
        assertNull(ActionHonesty.check(read, "Done, saved it.", "en", asked = false))
        assertTrue(ActionHonesty.unproven(read).isEmpty())
    }
}
