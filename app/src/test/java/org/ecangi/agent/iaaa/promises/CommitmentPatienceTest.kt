package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommitmentPatienceTest {
    @get:Rule val folder = TemporaryFolder()

    private fun days(phone: FakeCommitmentPorts, hours: Int) = runBlocking {
        repeat(hours) { phone.engine().round(); phone.clock += DAY / 24 }
    }

    @Test fun detailsThatNeverFitAreNotAskedForEver() {
        val phone = FakeCommitmentPorts(folder.root)
        phone.register.merge(listOf("a1", "b2").map { id -> row(id).with { it.copy(detailed = false) } })
        phone.beforeAnswer = { require("\"details\"" !in phone.questions.last()) { "senseless" } }
        days(phone, 20)
        assertEquals("once together, then each alone", 5, phone.questions.count { "\"details\"" in it })
    }

    @Test fun aDraftThatNeverFitsStopsAndDoesNotBlockTheNextOne() {
        val phone = FakeCommitmentPorts(folder.root)
        phone.register.merge(listOf("a1", "b2").map { row(it, PromiseKind.OWED_TO_OWNER, TODAY.minusDays(1)) })
        phone.beforeAnswer = { require("a1 list" !in phone.questions.last()) { "senseless" } }
        days(phone, 20)
        assertEquals(CommitmentPatience.MOST, phone.questions.count { "a1 list" in it })
        assertTrue(phone.register.load().single { it.id == "b2" }.track?.draft.orEmpty().isNotEmpty())
    }
}
