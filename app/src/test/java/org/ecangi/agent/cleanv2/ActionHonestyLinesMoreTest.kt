package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionHonestyLinesMoreTest {
    private fun line(tool: String, status: Status, reason: String, lang: String, answer: String = "ok"): String =
        ActionHonesty.check(listOf(rec(tool, true, "{}", status, reason = reason)), answer, lang, false)!!
            .text.lines()[1]

    @Test fun aDeclinedActionIsReportedInThreeLanguages() {
        val reason = "DENIED_BY_OWNER"
        assertEquals("✋ You declined «save_to_file», so nothing was done.",
            line("save_to_file", Status.FAILED, reason, "en"))
        assertTrue(line("save_to_file", Status.FAILED, reason, "ar").startsWith("✋ "))
        assertEquals("✋ Vous avez refusé « save_to_file » : rien n'a été fait.",
            line("save_to_file", Status.FAILED, reason, "fr"))
    }

    @Test fun anOversizedPreviewIsExplainedInThreeLanguages() {
        val reason = "APPROVAL_PREVIEW_TOO_LARGE"
        assertEquals("✗ Action not executed: the full preview is too large. Request shorter content or a narrower " +
            "scope.", line("save_to_file", Status.FAILED, reason, "en"))
        assertTrue(line("save_to_file", Status.FAILED, reason, "ar").startsWith("✗ "))
        assertTrue(line("save_to_file", Status.FAILED, reason, "fr").startsWith("✗ Action non exécutée"))
    }

    @Test fun aPlainFailureCarriesItsReason() {
        assertEquals("✗ «dial» did not succeed — no signal", line("dial", Status.FAILED, "no signal", "en"))
        assertEquals("✗ « dial » n'a pas abouti — no signal", line("dial", Status.FAILED, "no signal", "fr"))
        assertTrue(line("dial", Status.FAILED, "no signal", "ar").endsWith("— no signal"))
    }

    @Test fun aPartialResultCarriesItsReason() {
        assertEquals("◐ «photos_copy» only partly done — 1 of 3", line("photos_copy", Status.PARTIAL, "1 of 3", "en"))
        assertEquals("◐ « photos_copy » partiellement — 1 of 3", line("photos_copy", Status.PARTIAL, "1 of 3", "fr"))
        assertTrue(line("photos_copy", Status.PARTIAL, "1 of 3", "ar").endsWith("— 1 of 3"))
    }

    @Test fun anUnconfirmedOutcomeNamesWhatToCheck() {
        val moved = line("photos_move", Status.UNCONFIRMED, "r", "en")
        assertTrue(moved.endsWith("Check the destination before retrying."))
        listOf("remind_at", "schedule_daily", "cancel_schedule").forEach {
            assertTrue(it, line(it, Status.UNCONFIRMED, "r", "en").endsWith("Check the schedule before retrying."))
        }
        assertEquals("? «dial» outcome unconfirmed: r. Check the result before retrying.",
            line("dial", Status.UNCONFIRMED, "r", "en"))
        assertTrue(line("photos_move", Status.UNCONFIRMED, "r", "fr").contains("Vérifiez l’emplacement"))
        assertTrue(line("remind_at", Status.UNCONFIRMED, "r", "fr").contains("Vérifiez la planification"))
        assertTrue(line("dial", Status.UNCONFIRMED, "r", "fr").contains("Vérifiez le résultat"))
        assertTrue(line("dial", Status.UNCONFIRMED, "r", "ar").contains("«dial»"))
    }

    @Test fun aRanActionThatTheAnswerClaimsIsMarkedUnproven() {
        assertEquals("? «dial» ran without an error, but there is no independent proof of the result — please " +
            "check.", line("dial", Status.EXECUTED, "r", "en", "Done"))
        assertEquals("? « dial » exécuté sans erreur, mais sans preuve du résultat — vérifiez.",
            line("dial", Status.EXECUTED, "r", "fr", "Done"))
        assertTrue(line("dial", Status.EXECUTED, "r", "ar", "Done").startsWith("? «dial»"))
    }

    @Test fun claimedKindsFollowTheAnswersWording() {
        assertEquals(setOf(ActionHonesty.Kind.SEND, ActionHonesty.Kind.DELETE),
            ActionHonesty.claimedKinds("I sent it and deleted the old one."))
        assertEquals(setOf(ActionHonesty.Kind.SAVE, ActionHonesty.Kind.MOVE, ActionHonesty.Kind.SCHEDULE),
            ActionHonesty.claimedKinds("Saved, moved, and scheduled."))
        assertEquals(setOf(ActionHonesty.Kind.MOVE, ActionHonesty.Kind.DELETE, ActionHonesty.Kind.SCHEDULE),
            ActionHonesty.claimedKinds("J'ai déplacé, supprimé et programmé."))
        assertEquals(setOf(ActionHonesty.Kind.SEND, ActionHonesty.Kind.SAVE),
            ActionHonesty.claimedKinds("أرسلت الرسالة وحفظت الملف"))
        assertTrue(ActionHonesty.claimedKinds("Nothing to report.").isEmpty())
    }

    @Test fun aNegatedClaimIsNotAClaim() {
        assertTrue(ActionHonesty.claimedKinds("It was not sent.").isEmpty())
        assertTrue(ActionHonesty.claimedKinds("It isn't saved yet.").isEmpty())
        assertTrue(ActionHonesty.claimedKinds("Le fichier n'est pas enregistré.").isEmpty())
        assertTrue(!ActionHonesty.claimsDone("This was not done."))
        assertTrue(ActionHonesty.claimsDone("It was sent."))
    }

    @Test fun unprovenItemsAreDistinctShortAndNeverVerified() {
        val records = listOf(rec("dial", true, "{}", Status.EXECUTED).copy(id = "a"),
            rec("dial", true, "{}", Status.EXECUTED).copy(id = "b"),
            rec("dial", false, "{}", Status.FAILED, reason = "r".repeat(200)).copy(id = "c"),
            rec("save_to_file", true, "{}", Status.VERIFIED).copy(id = "d"))
        val items = ActionHonesty.unproven(records)
        assertEquals(listOf(Status.EXECUTED, Status.FAILED), items.map { it.status })
        assertEquals(120, items.last().reason.length)
        assertEquals("dial", items.first().tool)
    }

    @Test fun theCheckedSummaryIsSpokenWithoutTheUncheckedWording() {
        val summary = ActionHonesty.footer(emptyList(), "Done", "en", asked = true)!!
        val contradicted = summary + "\n\n— What Eagle wrote before the check (contains a claim that did not happen):" +
            "\nDone."
        assertEquals(summary, ActionHonesty.verifiedSpeech(contradicted, "en"))
        val unconfirmed = summary + "\n\n— What Eagle wrote before the check (outcome not confirmed):\nDone."
        assertEquals(summary, ActionHonesty.verifiedSpeech(unconfirmed, "en"))
        assertNull(ActionHonesty.verifiedSpeech(summary, "en"))
        assertNull(ActionHonesty.verifiedSpeech("Plain answer", "en"))
    }
}
