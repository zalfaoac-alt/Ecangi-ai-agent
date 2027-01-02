package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.research.ResearchPlan.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchPlanTest {
    private fun learning(text: String) = DeepResearchEngine.Learning(text, "s", "https://www.example.org/a", text)
    private fun plan(vararg asks: String) = ResearchPlan().apply { asks.forEach { add(it, own = true) } }

    @Test fun nothingIsAnsweredWithoutEvidenceWhateverTheVerdictSays() {
        val plan = plan("who", "how much")
        plan.parts[0].found += learning("Ada")
        plan.parts[1].dry = 1
        plan.judged("""{"parts":[{"n":1,"state":"answered"},{"n":2,"state":"answered"}]}""", plan.open)
        assertEquals(listOf(State.ANSWERED, State.OPEN), plan.parts.map { it.state })
        assertTrue("Try a different angle" in plan.parts[1].next)
    }

    @Test fun aPartStaysOpenWhileItBringsNewsAndIsGivenUpAfterTwoDryLooks() {
        val plan = plan("history")
        val part = plan.parts.single()
        part.found += learning("founded 1900")
        repeat(6) { plan.judged("""{"parts":[{"n":1,"state":"open","next":"the years after"}]}""", plan.open) }
        assertEquals(State.OPEN, part.state)
        assertEquals("the years after", part.next)
        part.dry = 2
        plan.judged("""{"parts":[{"n":1,"state":"open"}]}""", plan.open)
        assertEquals(State.PARTLY, part.state)
        assertEquals(listOf(part), plan.short)
    }

    @Test fun aNewPartIsTakenOnlyFromARoundThatFoundSomethingAndIsNotHis() {
        val plan = plan("a")
        val raw = """{"parts":[{"n":1,"state":"open"}],"add":["b","A"]}"""
        plan.parts[0].dry = 1
        assertTrue(plan.judged(raw, plan.open).isEmpty())
        plan.parts[0].dry = 0
        assertEquals(listOf("b"), plan.judged(raw, plan.open).map { it.ask })
        assertEquals(listOf(true, false), plan.parts.map { it.own })
    }

    /** One true quote about one thing is not an answer to the whole question: nobody said that it is. */
    @Test fun withoutAVerdictNothingIsAnsweredAndItIsSaidThatNobodyKnows() {
        val plan = plan("a", "b")
        plan.parts[0].found += learning("x")
        plan.parts[1].dry = 1
        plan.judged("no json", plan.open)
        assertEquals(listOf(State.PARTLY, State.OPEN), plan.parts.map { it.state })
        assertEquals(listOf(true, false), plan.parts.map { it.unsure })
        plan.parts[1].dry = 2
        plan.judged(null, plan.open)
        assertEquals(State.NOT_FOUND, plan.parts[1].state)
    }

    @Test fun repliesAreReadLeniently() {
        val draft = ResearchPlanPrompts.draft("""Here: {"parts":["a"," b ","a",3],"reread":["https://x.org/1","http://y.org"]}""")
        assertEquals(listOf("a", "b"), draft.parts)
        assertEquals(listOf("https://x.org/1"), draft.reread)
        assertTrue(ResearchPlanPrompts.draft(null).parts.isEmpty())
        assertEquals(setOf(1, 3), ResearchPlanPrompts.chosen("""{"read":[1,3,9,"2"]}""", 4))
        assertNull(ResearchPlanPrompts.chosen("none", 4))
        assertNull(ResearchPlanPrompts.verdict("""{"parts":[]}"""))
        assertEquals("example.org", hostOf("https://www.Example.org/a"))
    }

    @Test fun theJudgeSeesEveryPartWithWhatWasFoundAndSearched() {
        val plan = plan("who", "when")
        plan.parts[0].found += learning("Ada")
        plan.parts[1].searches += "date of x"
        val prompt = ResearchPlanPrompts.judge("the request", plan)
        for (words in listOf("PART 1 (open): who", "found: Ada [example.org]", "found: nothing",
            "searched: date of x")) assertTrue(words, words in prompt)
    }

    @Test fun aPartTheJudgeForgotIsLookedAtOnceMoreAndThenClosedAsUnknown() {
        val plan = plan("a", "b")
        plan.parts.forEach { it.found += learning("x") }
        val forgetsB = """{"parts":[{"n":1,"state":"answered"}]}"""
        plan.judged(forgetsB, plan.open)
        assertEquals(listOf(State.ANSWERED, State.OPEN), plan.parts.map { it.state })
        plan.judged(forgetsB, plan.open)
        assertEquals(State.PARTLY to true, plan.parts[1].let { it.state to it.unsure })
    }

    @Test fun thePlanIsHeldAgainstHisOwnWords() {
        val asked = ResearchPlanPrompts.forgotten("jobs and salaries", listOf("which jobs?"))
        assertTrue("jobs and salaries" in asked && "1. which jobs?" in asked)
        assertEquals(listOf("which salaries?"), ResearchPlanPrompts.left("""{"forgotten":["which salaries?"," "]}"""))
        assertTrue(ResearchPlanPrompts.left(null).isEmpty())
    }

    /**
     * Two looks without news do not end it while the judge still knows a way that was not tried; repeating itself
     * does.
     */
    @Test fun anUntriedWayKeepsAPartOpenAndARepeatedOneDoesNot() {
        val plan = plan("price")
        val part = plan.parts.single()
        fun look(next: String) { part.dry++; plan.judged("""{"parts":[{"n":1,"state":"open","next":"$next"}]}""", plan.open) }
        listOf("in Arabic", "in French", "the ministry", "the trade register").forEach { look(it)
            assertEquals(it, State.OPEN, part.state) }
        look("In French")
        assertEquals(State.NOT_FOUND, part.state)
        val endless = plan("other"); val p = endless.parts.single(); var looks = 0
        while (p.state == State.OPEN) { p.dry++; looks++; endless.judged("""{"parts":[{"n":1,"state":"open","next":"way $looks"}]}""", endless.open) }
        assertEquals("even a judge that never tires comes to an end", 8, looks)
    }

    /** Dot M5-09, M5-12. */
    @Test fun theJudgeSeesEverySearchAndEveryIdeaApart() {
        val plan = plan("who")
        plan.parts.single().searches += listOf("first, old", "second")
        plan.parts.single().ideas += listOf("the archive, in French", "the court")
        val asked = ResearchPlanPrompts.judge("q", plan)
        assertTrue(asked, "  searched: first, old; second\n" in asked &&
            "  ideas: the archive, in French; the court\n" in asked)
    }
}
