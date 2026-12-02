package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackgroundTaskStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store() = BackgroundTaskStore(temp.root)
    private val id = "123e4567-e89b-12d3-a456-426614174000"
    private fun verified(text: String) = BackgroundTaskStore.Verified(
        listOf(BackgroundTaskStore.Citation(text, text, id)), 0)

    @Test fun threeStepsCompleteInOrderWithDurableCheckpoints() {
        val task = store().create(listOf("first", "second", "third"))
        val seen = mutableListOf<String>()
        for (i in 0..2) {
            val step = requireNotNull(store().begin(task.id, "worker-$i"))
            seen += step.instruction
            assertEquals(i, store().get(task.id)!!.next)
            assertTrue(store().complete(task.id, "worker-$i", step.id, verified("verified-$i")))
        }
        assertEquals(listOf("first", "second", "third"), seen)
        assertEquals(BackgroundTaskStore.State.COMPLETED, store().get(task.id)!!.state)
        assertEquals(listOf("verified-0", "verified-1", "verified-2"),
            store().get(task.id)!!.steps.map { it.answer })
    }

    @Test fun stopMidSecondStepDoesNotStartThirdStep() {
        val task = store().create(listOf("one", "two", "three"))
        val first = requireNotNull(store().begin(task.id, "w1"))
        assertTrue(store().complete(task.id, "w1", first.id, verified("one verified")))
        val second = requireNotNull(store().begin(task.id, "w2"))
        assertTrue(store().cancel(task.id))
        assertFalse(store().complete(task.id, "w2", second.id, verified("late result")))
        assertNull(store().begin(task.id, "w3"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, store().get(task.id)!!.state)
        assertEquals(1, store().get(task.id)!!.next)
        assertEquals("one verified", store().get(task.id)!!.steps[0].answer)
        assertNull(store().get(task.id)!!.steps[2].answer)
        assertFalse(store().resume(task.id))
    }

    @Test fun interruptedStepRestartsOnlyItselfWithSameWorkId() {
        val task = store().create(listOf("one", "two", "three"))
        val first = requireNotNull(store().begin(task.id, "w1"))
        assertTrue(store().complete(task.id, "w1", first.id, verified("done first")))
        val interrupted = requireNotNull(store().begin(task.id, "w2"))
        val reloaded = store()
        assertEquals(1, reloaded.get(task.id)!!.next)
        assertNull(reloaded.begin(task.id, "new-worker"))
        val restarted = requireNotNull(reloaded.begin(task.id, "w2"))
        assertEquals(interrupted.id, restarted.id)
        assertTrue(reloaded.complete(task.id, "w2", restarted.id, verified("done second")))
        assertEquals("done first", store().get(task.id)!!.steps[0].answer)
        assertEquals(2, store().get(task.id)!!.next)
    }

    @Test fun completedStepCannotBeRepeatedAfterResume() {
        val task = store().create(listOf("one", "two"))
        val first = requireNotNull(store().begin(task.id, "w1"))
        assertTrue(store().complete(task.id, "w1", first.id, verified("verified")))
        assertFalse(store().complete(task.id, "w1", first.id, verified("duplicate")))
        val second = requireNotNull(store().begin(task.id, "w2"))
        assertTrue(store().pause(task.id, "w2", "temporary_error"))
        assertTrue(store().resume(task.id))
        val resumed = requireNotNull(store().begin(task.id, "w3"))
        assertEquals(second.id, resumed.id)
        assertTrue(store().complete(task.id, "w3", resumed.id, verified("second done")))
        assertEquals("verified", store().get(task.id)!!.steps[0].answer)
        assertEquals(2, store().get(task.id)!!.next)
    }

    @Test fun maximumTwelveStepsEnforced() {
        assertEquals(12, store().create((1..12).map { "step $it" }).steps.size)
        try { store().create((1..13).map { "step $it" }); fail("13 steps must fail") }
        catch (_: IllegalArgumentException) { }
        try { store().create(emptyList()); fail("No empty plan") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun threeNonEmptyInputLinesProduceThreeOrderedSteps() {
        val task = store().create(BackgroundTaskStore.plan(" one \n\n two \n three  "))
        assertEquals(listOf("one", "two", "three"), task.steps.map { it.instruction })
    }

    @Test fun thirteenInputLinesAreRejectedWithReadableMessage() {
        try { BackgroundTaskStore.plan((1..13).joinToString("\n") { "line $it" }); fail("Should reject") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("12")) }
    }

    @Test fun persistedFileContainsOnlyVerifiedSentenceFieldsAndNeverPageBody() {
        val task = store().create(listOf("Read synthetic research"))
        val step = requireNotNull(store().begin(task.id, "worker"))
        val quote = "Artificial rainfall observations increased in the experimental basin."
        val other = "SYNTHETIC_PAGE_BODY_SECRET_".repeat(800)
        val raw = JSONArray().put(JSONObject().put("text", quote).put("quote", quote)
            .put("sourceId", id)).put(JSONObject().put("text", "Unsupported metadata.")
            .put("quote", JSONObject.NULL).put("sourceId", JSONObject.NULL)).toString()
        val result = BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to "$other\n$quote\n$other"))
        assertEquals(1, result.discarded)
        assertTrue(store().complete(task.id, "worker", step.id, result))
        val saved = File(temp.root, "background_tasks.json").readText()
        assertTrue(saved.contains(quote))
        assertTrue(saved.contains(id))
        assertTrue(saved.contains("\"discarded\":1"))
        assertFalse(saved.contains("SYNTHETIC_PAGE_BODY_SECRET"))
        assertFalse(saved.contains("Unsupported metadata"))
        val savedStep = JSONArray(saved).getJSONObject(0).getJSONArray("steps").getJSONObject(0)
        val citation = savedStep.getJSONArray("citations").getJSONObject(0)
        assertEquals(setOf("text", "quote", "sourceId"), citation.keys().asSequence().toSet())
        assertEquals(citation.getString("text"), citation.getString("quote"))
        assertEquals(1, savedStep.getInt("discarded"))
    }

    @Test fun deadLeaseReclaimKeepsCompletedCheckpoints() {
        val task = store().create(listOf("one", "two"))
        val first = requireNotNull(store().begin(task.id, "old-first"))
        assertTrue(store().complete(task.id, "old-first", first.id, verified("first verified")))
        val second = requireNotNull(store().begin(task.id, "dead-worker"))
        assertFalse(store().reclaimDeadLease(task.id, "wrong-lease"))
        assertTrue(store().reclaimDeadLease(task.id, "dead-worker"))
        assertNull(store().get(task.id)!!.lease)
        val reclaimed = requireNotNull(store().begin(task.id, "new-worker"))
        assertEquals(second.id, reclaimed.id)
        assertEquals(1, store().get(task.id)!!.next)
        assertEquals("first verified", store().get(task.id)!!.steps[0].answer)
    }

    @Test fun completedAtIsCheckpointedAndDoesNotChangeOnReload() {
        var clock = 1_700_000_000_000L
        val store = BackgroundTaskStore(temp.root) { clock }
        val task = store.create(listOf("first", "second"))
        val first = requireNotNull(store.begin(task.id, "worker-1"))
        assertNull(store.get(task.id)!!.steps[0].completedAt)
        assertTrue(store.complete(task.id, "worker-1", first.id, verified("Verified first.")))
        assertEquals(clock, store.get(task.id)!!.steps[0].completedAt)
        clock += 600_000L
        val reloaded = BackgroundTaskStore(temp.root) { clock }
        assertEquals(1_700_000_000_000L, reloaded.get(task.id)!!.steps[0].completedAt)
        assertNull(reloaded.get(task.id)!!.steps[1].completedAt)
        val persisted = File(temp.root, "background_tasks.json").readText()
        assertTrue(persisted.contains("\"completedAt\":1700000000000"))
        val next = requireNotNull(reloaded.begin(task.id, "worker-2"))
        assertTrue(reloaded.complete(task.id, "worker-2", next.id, verified("Verified second.")))
        assertEquals(1_700_000_600_000L, store.get(task.id)!!.steps[1].completedAt)
        assertEquals(1_700_000_000_000L, store.get(task.id)!!.steps[0].completedAt)
    }

    @Test fun cancelledTaskKeepsCompletedStepResultsAndCompletionTime() {
        val clock = 1_700_000_000_000L
        val store = BackgroundTaskStore(temp.root) { clock }
        val task = store.create(listOf("first", "second", "third"))
        val first = requireNotNull(store.begin(task.id, "worker-1"))
        assertTrue(store.complete(task.id, "worker-1", first.id, verified("Verified first.")))
        requireNotNull(store.begin(task.id, "worker-2"))
        assertTrue(store.cancel(task.id))
        val persisted = BackgroundTaskStore(temp.root).get(task.id)!!
        assertEquals(BackgroundTaskStore.State.CANCELLED, persisted.state)
        assertEquals("Verified first.", persisted.steps[0].answer)
        assertEquals(clock, persisted.steps[0].completedAt)
        assertNull(persisted.steps[1].completedAt)
        assertEquals(1, persisted.next)
    }

    @Test fun loadingOldCheckpointWithoutCompletedAtStillSucceeds() {
        val task = store().create(listOf("legacy"))
        val file = File(temp.root, "background_tasks.json")
        val rows = JSONArray(file.readText())
        rows.getJSONObject(0).getJSONArray("steps").getJSONObject(0)
            .remove("completedAt")
        file.writeText(rows.toString())
        assertNull(store().get(task.id)!!.steps.single().completedAt)
    }

    @Test fun deletionRemovesTaskWithoutModifyingOtherTasks() {
        val first = store().create(listOf("one"))
        val other = store().create(listOf("two"))
        assertTrue(store().delete(first.id))
        assertNull(store().get(first.id))
        assertEquals(other.id, store().list().single().id)
    }

    /** Corrective F02/F07: the research store refuses any move the shared task table refuses. */
    @Test fun movesTheSharedTableRefusesAreRefusedHere() {
        val s = store()
        val task = s.create(listOf("only"))
        assertFalse(s.pause(task.id, "w", "x"))      // queued → paused is not a move
        assertFalse(s.resume(task.id))               // queued → queued is not a resume
        val step = requireNotNull(s.begin(task.id, "w"))
        assertTrue(s.pause(task.id, "w", "network"))  // running → paused is allowed
        assertTrue(s.resume(task.id))
        assertFalse(s.complete(task.id, "w", step.id, verified("x")))   // queued again after the pause: no finishing without a new start
        assertTrue(s.cancel(task.id))
        assertFalse(s.cancel(task.id))               // cancelled → cancelled is not a move
    }
}
