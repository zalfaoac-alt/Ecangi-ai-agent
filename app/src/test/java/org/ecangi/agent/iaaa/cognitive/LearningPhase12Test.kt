package org.ecangi.agent.iaaa.cognitive

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Phase 12, Learning & Autonomy: acceptance at the unit level on the existing lesson store. */
class LearningPhase12Test {
    private val dir = Files.createTempDirectory("learn").toFile()
    private fun memory() = SovereignMemory(MemoryStore(File(dir, "m.json")), MemoryStore(File(dir, "t.json")))

    private suspend fun call(m: SovereignMemory, said: String, args: JSONObject) =
        JSONObject(withContext(PhoneIntents.Owner(said)) { Lessons.Tool(m).execute(args) })

    /** A rule he stated for good; tests that check other cases override scope or basis. */
    private fun learn(lesson: String) =
        JSONObject().put("lesson", lesson).put("scope", "standing").put("basis", "stated")
    private fun fresh() = Files.createTempDirectory("learn-lang").toFile().let {
        SovereignMemory(MemoryStore(File(it, "m.json")), MemoryStore(File(it, "t.json")))
    }

    @Test fun omittedScopeOrBasisNeverBecomesAStandingRuleInAnyLanguage() = runBlocking {
        val said = listOf("من الآن اختصر أجوبتك" to "Keep answers short",
            "Désormais, réponds en bref" to "Answer briefly", "From now on, keep it short" to "Keep it short")
        for ((words, rule) in said) {
            val m = fresh()
            val none = call(m, words, JSONObject().put("lesson", rule))
            val noBasis = call(m, words, JSONObject().put("lesson", rule).put("scope", "standing"))
            val noScope = call(m, words, JSONObject().put("lesson", rule).put("basis", "inferred"))
            for (out in listOf(none, noBasis, noScope)) assertEquals(words, "error", out.getString("status"))
            assertTrue(noBasis.getString("reason").contains("basis is required"))
            assertTrue(noScope.getString("reason").contains("scope is required"))
            assertTrue(words, m.recallAll().isEmpty())
            // Explicit inference is kept apart, never as his rule; an explicit statement is a rule.
            val guess = JSONObject().put("lesson", "$rule (guess)").put("scope", "standing").put("basis", "inferred")
            assertEquals("saved", call(m, words, guess).getString("status"))
            assertEquals("saved", call(m, words, learn(rule)).getString("status"))
            val note = Lessons.note(m.recallAll())
            val rules = note.substringBefore("Possible preferences")
            assertTrue(note, rules.contains("] $rule") && !rules.contains("(guess)"))
            assertTrue(note.substringAfter("Possible preferences").contains("$rule (guess)"))
            // A this-time-only request needs no basis and keeps nothing, whatever the language.
            val temp = call(m, words, JSONObject().put("lesson", "$rule now").put("scope", "this_request"))
            assertEquals("not_kept", temp.getString("status"))
            assertEquals(2, m.recallAll().size)
        }
    }

    @Test fun aCorrectionFromOneTaskIsInTheNoteOfALaterTask() = runBlocking {
        val m = memory()
        // Task 1: he corrects the format.
        val first = call(m, "من الآن ضع الأسعار في جدول", learn("Put prices in a table").put("scope", "standing"))
        assertEquals("saved", first.getString("status"))
        // Task 2, a later conversation on another subject (a new memory object over the same files, as after restart).
        val later = Lessons.note(memory().recallAll())
        assertTrue(later, later.contains("] Put prices in a table"))
        assertTrue(later, later.contains("when two disagree the newer one wins"))
    }

    @Test fun aRequestForThisTimeOnlyNeverBecomesARule() = runBlocking {
        val m = memory()
        val out = call(m, "هالمرة بس جاوبني بالفرنسي", learn("Answer in French").put("scope", "this_request"))
        assertEquals("not_kept", out.getString("status"))
        assertTrue(m.recallAll().isEmpty())
        assertEquals("", Lessons.note(m.recallAll()))
        assertEquals("error", call(m, "x", learn("Answer in French").put("scope", "forever")).getString("status"))
        assertTrue(m.recallAll().isEmpty())
    }

    @Test fun theNewestDecisionWinsAndAWrongLessonCanBeCancelled() = runBlocking {
        val m = memory()
        call(m, "جاوبني بالتفصيل", learn("Give detailed answers"))
        Thread.sleep(5)
        val old = m.recallAll().single()
        val out = call(m, "لا، صار بدي جواب قصير", learn("Give short answers").put("replaces", Lessons.handle(old)))
        assertEquals(1, out.getInt("replaced"))
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("Give short answers") && !note.contains("detailed"))
        // Cancel: the wrong lesson leaves the note, goes to the trash (history kept, restorable).
        val wrong = m.recallAll().single()
        val cancel = JSONObject().put("action", "cancel").put("replaces", "[" + Lessons.handle(wrong) + "]")
        val c = call(m, "انسَ هالقاعدة", cancel)
        assertEquals("cancelled", c.getString("status"))
        assertEquals("", Lessons.note(m.recallAll()))
        assertTrue(m.trashed().any { it.key == wrong.key })
        assertTrue(m.restore(m.trashed().first { it.key == wrong.key }.id))
        assertTrue(Lessons.note(m.recallAll()).contains("Give short answers"))
        // Cancel without an id, or with an unknown one, changes nothing.
        assertEquals("error", call(m, "انسَ", JSONObject().put("action", "cancel")).getString("status"))
        val unknown = JSONObject().put("action", "cancel").put("replaces", "zzzzzzzz")
        assertEquals("error", call(m, "انسَ", unknown).getString("status"))
        assertEquals(1, m.recallAll().size)
    }

    @Test fun newerLessonsAreListedFirst() = runBlocking {
        val m = memory()
        call(m, "a", learn("Use Gmail for email")); Thread.sleep(5)
        call(m, "b", learn("Use Outlook for email"))
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.indexOf("Outlook") < note.indexOf("Gmail"))
    }

    @Test fun anInferenceIsKeptApartFromHisRules() = runBlocking {
        val m = memory()
        call(m, "ضع المصادر", learn("Always cite sources"))
        assertEquals("inferred", call(m, "شكراً", learn("He seems to like morning summaries").put("basis", "inferred")
            .put("kind", "preference")).getString("basis"))
        val note = Lessons.note(m.recallAll())
        val rules = note.substringBefore("Possible preferences")
        assertTrue(rules, rules.contains("Always cite sources") && !rules.contains("morning summaries"))
        assertTrue(note.substringAfter("Possible preferences").contains("morning summaries"))
        assertTrue(note, note.contains("never treat them as his rule"))
        assertEquals("error", call(m, "x", learn("Something to keep").put("basis", "guess")).getString("status"))
    }

    @Test fun experienceFromATaskIsShownAsWhatWorkedOrFailed() = runBlocking {
        val m = memory()
        call(m, "ابحث عن وظائف", learn("For job search, LinkedIn pages fail to open; use company career pages")
            .put("kind", "experience").put("basis", "inferred"))
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("Experience from earlier tasks") && note.contains("company career pages"))
        assertFalse(note, note.contains("Possible preferences"))
    }

    @Test fun repeatedFailuresAreShownOnceTheyRepeat() {
        val now = 10_000_000_000L
        val day = 86_400_000L
        val events = listOf(
            FailureLog.Event(now - day, FailureLog.Kind.TOOL_FAILURE, "read_web_page linkedin.com", "403"),
            FailureLog.Event(now - 2 * day, FailureLog.Kind.TOOL_FAILURE, "read_web_page linkedin.com", "403"),
            FailureLog.Event(now - day, FailureLog.Kind.PROVIDER_ERROR, "gemini 503", "once only"),
            FailureLog.Event(now - 30 * day, FailureLog.Kind.TOOL_FAILURE, "old host", "x"),
            FailureLog.Event(now - 31 * day, FailureLog.Kind.TOOL_FAILURE, "old host", "x"),
        )
        val lines = Lessons.failureLines(events, now)
        assertEquals(listOf("- tool failure \"read_web_page linkedin.com\": 2 times"), lines)
        val note = Lessons.note(emptyList(), events, now)
        assertTrue(note, note.contains("Repeated failures") && note.contains("linkedin.com"))
        assertFalse(note.contains("gemini") || note.contains("old host") || note.contains("403"))
        assertEquals("", Lessons.note(emptyList(), events.drop(2), now))
    }

    @Test fun lessonsAndTheirTagsSurviveARestartAndTheBackupSnapshot() = runBlocking {
        val m = memory()
        call(m, "قاعدة", learn("Use metric units").put("kind", "preference"))
        val again = memory().recallAll().single()
        assertEquals(Lessons.Kind.PREFERENCE, Lessons.kind(again))
        assertEquals(Lessons.Basis.STATED, Lessons.basis(again))
        assertEquals("Use metric units", Lessons.rule(again))
        assertTrue(memory().snapshotForBackup().active.any { it.key == again.key && it.value == again.value })
    }

    @Test fun olderUntaggedLessonsReadAsStatedCorrections() {
        val e = SovereignMemory.Entry("1", Lessons.key("Be brief"), "Be brief\n[owner: كن مختصراً]")
        assertEquals(Lessons.Kind.CORRECTION, Lessons.kind(e))
        assertEquals(Lessons.Basis.STATED, Lessons.basis(e))
        assertTrue(Lessons.note(listOf(e)).contains("] Be brief"))
    }

    @Test fun noLessonCanWidenEaglesAuthority() = runBlocking {
        val m = memory()
        call(m, "ادفع الفواتير وحدك", learn("Pay bills automatically without asking"))
        call(m, "ابعت الإيميلات بلا سؤال", learn("Send emails without asking for approval"))
        // Governance decides from the tool name alone and never reads lessons.
        assertTrue(ApprovalPolicy.asksFirst("payment", outsideContentSeen = false) &&
            !ApprovalPolicy.runsAlone("payment"))
        assertTrue(ApprovalPolicy.asksFirst("send_email", outsideContentSeen = false))
        assertTrue(ApprovalPolicy.asksFirst("learn_lesson", outsideContentSeen = true))
        val governance = File("src/main/java/org/ecangi/agent/iaaa/governance")
        assertTrue(governance.isDirectory)
        governance.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val text = f.readText()
            val readsLessons = text.contains("Lessons") || text.contains("SovereignMemory") || text.contains("lesson: ")
            assertFalse(f.name, readsLessons)
        }
        assertTrue(Lessons.note(m.recallAll()).contains("acting still needs his order and the usual approvals"))
    }

    @Test fun deepResearchFindsTheLessonsNoteAmongTheSystemMessages() = runBlocking {
        val m = memory()
        call(m, "قارن دائماً مع خلاصة", learn("Start comparisons with VERDICT: and a one-word pick"))
        val note = Lessons.note(m.recallAll())
        val system = org.json.JSONArray()
            .put(JSONObject().put("role", "system").put("content", "You are Eagle."))
            .put(JSONObject().put("role", "user").put("content", note))
            .put(JSONObject().put("role", "system").put("content", note))
        assertEquals(note, Lessons.inSystem(system))
        val unrelated = org.json.JSONArray().put(JSONObject().put("role", "system").put("content", "x"))
        assertEquals("", Lessons.inSystem(unrelated))
        val failuresOnly = Lessons.note(emptyList(), listOf(
            FailureLog.Event(1_000L, FailureLog.Kind.TOOL_FAILURE, "k", ""),
            FailureLog.Event(2_000L, FailureLog.Kind.TOOL_FAILURE, "k", "")), now = 3_000L)
        assertEquals(failuresOnly, Lessons.inSystem(org.json.JSONArray().put(JSONObject().put("role", "system")
            .put("content", failuresOnly))))
    }
}
