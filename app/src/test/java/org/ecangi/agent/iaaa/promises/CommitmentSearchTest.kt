package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommitmentSearchTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun everyUnreadRowGetsItsDetailsInBoundedBatches() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        phone.register.merge((1..20).map { index -> row("n$index").with { it.copy(detailed = false) } })
        CommitmentSearch(phone.work()).details()
        assertTrue(phone.register.load().all { it.track?.detailed == true })
        assertEquals(2, phone.questions.size)
    }

    @Test fun aFileIsReadForNewCommitmentsButNeverClosesOne() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        phone.register.merge(listOf(row("a1")))
        phone.discovery = { JSONArray().put(JSONObject().put("sourceId", "passage-1").put("side", "OWED_TO_OWNER")
            .put("party", "Orion").put("quote", "Orion delivers the units.").put("certainty", "clear")) }
        CommitmentSearch(phone.work()).understand(SourceThread(CommitmentChannel.FILE, "f".repeat(64),
            CommitmentFiles.ACCOUNT, "contract.pdf", "content://docs/1",
            listOf(SourceText("passage-1", NOW, null, "Orion delivers the units."))))
        assertEquals(2, phone.register.load().size)
        assertTrue(phone.questions.none { "\"changes\"" in it })
    }

    @Test fun hisPreferencesAreUsedOnlyWhileLearningIsOn() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        CommitmentSearch(phone.work()).understand(chat("Hello Dana."))
        assertTrue("the supplier" in phone.questions.last())
        phone.states.change { it.copy(settings = it.settings.copy(learn = false)) }
        CommitmentSearch(phone.work()).understand(chat("Hello again Dana."))
        assertTrue("the supplier" !in phone.questions.last())
    }
}
