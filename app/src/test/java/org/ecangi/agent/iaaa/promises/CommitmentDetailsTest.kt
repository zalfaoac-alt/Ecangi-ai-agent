package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class CommitmentDetailsTest {
    private fun said(sentence: String) = row("a1").copy(evidenceQuote = sentence, what = sentence)
        .with { it.copy(detailed = false, timing = CommitmentTiming()) }

    private fun read(target: PromiseRecord, reply: String, all: List<PromiseRecord> = listOf(target)) =
        CommitmentDetails.apply(listOf(target), all, """{"details":[{"id":"a1",$reply}]}""").single()

    @Test fun aDateCountsOnlyWithTheWordsThatNameIt() {
        val monday = said("I will send the offer on Monday at 3 pm.")
        val found = read(monday, """"due":"2026-12-28","dueWords":"on Monday at 3 pm","time":"15:00"""")
        assertEquals(TODAY.plusDays(4), found.due)
        assertEquals(LocalTime.of(15, 0), found.track?.timing?.time)
        assertFalse("read from words, not proven by the calendar rules", checkNotNull(found.track).timing.verified)
        assertTrue(checkNotNull(found.track).detailed)
        val invented = read(said("I will send the offer."), """"due":"2026-12-28","dueWords":"on Monday"""")
        assertNull(invented.due)
        assertEquals("", invented.track?.timing?.words)
        assertNull(read(monday, """"due":"2020-01-01","dueWords":"on Monday"""").due)
    }

    @Test fun anHourInAnotherZoneBecomesBeirutTime() {
        val call = said("I will call you on 28 December 2026 at 8 pm New York time.")
        val found = read(call, """"due":"2026-12-28","dueWords":"on 28 December 2026 at 8 pm New York time",
            "time":"20:00","zone":"America/New_York"""")
        assertEquals("2026-12-29", found.due.toString())
        assertEquals(LocalTime.of(3, 0), found.track?.timing?.time)
        val nowhere = read(call, """"due":"2026-12-28","dueWords":"at 8 pm","time":"20:00","zone":"Mars/Base"""")
        assertNull(nowhere.track?.timing?.time)
    }

    @Test fun aConditionMakesItConditionalUntilTheOwnerConfirms() {
        val sentence = "سأرسل العقد إذا وصل العربون."
        val found = read(said(sentence), """"condition":"إذا وصل العربون","importance":"HIGH"""")
        assertEquals(CommitmentStage.CONDITIONAL, found.track?.stage)
        assertEquals(CommitmentImportance.HIGH, found.track?.importance)
        val confirmed = said(sentence).with { it.copy(grounding = CommitmentGrounding.CONFIRMED) }
        assertEquals(CommitmentStage.ACTIVE, read(confirmed, """"condition":"إذا وصل العربون"""").track?.stage)
        assertEquals("", read(said(sentence), """"condition":"if it rains"""").track?.condition)
    }

    @Test fun windowsRepeatsAndLinksAreKeptAndHisOwnImportanceWins() {
        val target = said("I will send the report every week between Monday and Friday.")
            .with { it.copy(importance = CommitmentImportance.LOW) }
        val other = row("b2")
        val found = read(target, """"due":"2027-01-01","dueWords":"between Monday and Friday","from":"2026-12-28",
            "repeat":"WEEKLY","importance":"HIGH","needs":["b2","nobody"]""", listOf(target, other))
        assertEquals("2026-12-28", found.track?.timing?.from.toString())
        assertEquals(CommitmentRepeat.WEEKLY, found.track?.timing?.repeat)
        assertEquals(CommitmentImportance.LOW, found.track?.importance)
        assertEquals(setOf("b2"), found.track?.needs)
    }

    @Test fun aMissingAnswerLeavesTheRowForLaterAndTheQuestionCarriesNoAddress() {
        val target = said("I will send the offer.")
        assertEquals(listOf(target), CommitmentDetails.apply(listOf(target), listOf(target), """{"details":[]}"""))
        val prompt = CommitmentDetails.prompt(listOf(target), listOf(row("b2")))
        assertTrue("2026-12-23" in prompt && "WEDNESDAY" in prompt && "b2" in prompt)
        assertFalse("dana@example.test" in prompt)
    }
}
