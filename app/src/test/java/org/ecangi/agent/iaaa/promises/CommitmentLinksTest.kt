package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentLinksTest {
    private val a = row("a1")
    private val b = row("b2").with { it.copy(needs = setOf("a1")) }
    private val c = row("c3").with { it.copy(needs = setOf("b2")) }
    private val all = listOf(a, b, c)

    @Test fun whatWaitsIsFoundThroughTheWholeChain() {
        assertEquals(setOf("b2", "c3"), CommitmentLinks.dependents("a1", all))
        assertTrue(CommitmentLinks.dependents("c3", all).isEmpty())
        assertEquals(listOf("a1"), CommitmentLinks.block(b, all.associateBy { it.id }).waitingFor.map { it.id })
    }

    @Test fun aCircleAnUnknownIdAndItselfAreRefused() {
        val (same, refused) = CommitmentLinks.link(a, setOf("c3", "a1", "zz"), all)
        assertEquals(a, same)
        assertEquals(setOf("c3", "a1", "zz"), refused)
        val (linked, none) = CommitmentLinks.link(c, setOf("a1"), all)
        assertEquals(setOf("b2", "a1"), linked.track?.needs)
        assertTrue(none.isEmpty())
    }

    @Test fun finishingOneFreesTheNextAndACancelledOneBreaksIt() {
        val done = a.copy(status = PromiseStatus.DONE).with { it.copy(stage = CommitmentStage.FULFILLED) }
        assertFalse(CommitmentLinks.block(b, listOf(done, b).associateBy { it.id }).blocked)
        val off = a.copy(status = PromiseStatus.DISMISSED).with { it.copy(stage = CommitmentStage.CANCELLED) }
        val block = CommitmentLinks.block(b, listOf(off, b).associateBy { it.id })
        assertEquals(listOf("a1"), block.broken.map { it.id })
        assertTrue(block.waitingFor.isEmpty())
    }

    @Test fun aMissingPrerequisiteIsNotEvidenceThatItWasFulfilled() {
        assertTrue(CommitmentLinks.block(b, mapOf(b.id to b)).blocked)
    }

}
