package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T5 benchmark: an answer never shows an action as done unless the tool's own output proves it. */
class ActionHonestyTest {
    private fun rec(tool: String, ok: Boolean, out: String) = ToolExecutionRecord("1", tool, ok, out)
    private val savedOk = rec("save_to_file", true, """{"saved":true,"name":"a.txt"}""")
    private val savedNoProof = rec("save_to_file", true, """{"name":"a.txt"}""")
    private val savedFailed = rec("save_to_file", false, "TOOL_FAILED: disk")
    private val reminder = rec("remind_at", true, """{"id":"r1","at":"9:00"}""")
    private val opened = rec("open_app", true, """{"opened":"WhatsApp"}""")
    private val search = rec("web_search", false, "NO_NETWORK")

    @Test fun claimsAreRecognisedInFiveRegisters() {
        listOf("تمّ حفظ الملف", "خلص، بعتلك ياه", "5alas 7fazt el file", "Done, the file is saved.", "C'est fait, fichier enregistré.")
            .forEach { assertTrue(it, ActionHonesty.claimsDone(it)) }
        listOf("تمام، شو بدك؟", "Here is the summary.", "Voici le résumé.", "لم أتمكن من ذلك").forEach { assertFalse(it, ActionHonesty.claimsDone(it)) }
    }

    @Test fun provenActionsAddNothing() {
        assertNull(ActionHonesty.footer(listOf(savedOk, reminder), "تمّ الحفظ وضبط التذكير", "ar"))
    }

    @Test fun readingToolsAreNotActions() {
        assertNull(ActionHonesty.footer(listOf(search), "Done.", "en"))
    }

    @Test fun aFailedActionIsAlwaysShownEvenIfTheAnswerClaimsSuccess() {
        val f = ActionHonesty.footer(listOf(savedFailed), "تمّ حفظ الملف", "ar")!!
        assertTrue(f.contains("✗ لم يتمّ «save_to_file»"))
        assertTrue(ActionHonesty.footer(listOf(savedFailed), "Here you go", "en")!!.contains("did not succeed"))
    }

    @Test fun anUnprovenActionIsFlaggedOnlyWhenTheAnswerClaimsIt() {
        assertTrue(ActionHonesty.footer(listOf(savedNoProof), "Saved!", "en")!!.contains("✗"))   // save needs {"saved":true}
        assertTrue(ActionHonesty.footer(listOf(opened), "C'est fait", "fr")!!.contains("sans preuve"))
        assertNull(ActionHonesty.footer(listOf(opened), "J'ouvre WhatsApp pour vous.", "fr"))
    }

    @Test fun oneLinePerToolAndOutcome() {
        val f = ActionHonesty.footer(listOf(savedFailed, savedFailed, savedFailed), "x", "en")!!
        assertEquals(2, f.lines().size)
    }

    @Test fun theStatusIsAddedToPlainAndCitedAnswers() {
        val plain = ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", "تمّ"), null, null)
        val out = ActionHonesty.attach(plain, listOf(savedFailed), "احفظ الملف")
        assertTrue(out.message.content.startsWith("تمّ\n\n⚠️ ما جرى فعلاً:"))
        val cited = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.CHAT,
            listOf(CitedAnswerVerifier.Segment("Saved.", CitedAnswerVerifier.Status.PLAIN, emptyList(), null)), emptyMap(), emptyMap())
        val withCited = ActionHonesty.attach(ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", "Saved."), null, cited),
            listOf(savedFailed), "save it")
        assertEquals(2, withCited.cited!!.segments.size)
        assertTrue(withCited.message.verification != null)
        assertTrue(ActionHonesty.attach(plain, listOf(savedOk), "q") === plain)
    }
}
