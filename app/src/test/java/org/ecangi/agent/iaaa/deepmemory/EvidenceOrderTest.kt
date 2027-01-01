package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.predictive.PredictiveEvidenceChanged
import org.ecangi.agent.iaaa.predictive.PredictiveFixture
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicLong

class EvidenceOrderTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun nothingIsPublishedWhileAChangeRunsAlsoWhenItFails() {
        val revision = AtomicLong()
        var sent = 0
        EvidenceOrder.changing(revision) {
            assertEquals("different from its first moment", 1, revision.get())
            assertFalse(EvidenceOrder.publish({ true }) { sent++ })
        }
        assertEquals(2, revision.get())
        assertTrue(runCatching { EvidenceOrder.changing(revision) { error("disk") } }.isFailure)
        assertEquals(4, revision.get())
        assertFalse(EvidenceOrder.publish({ false }) { sent++ })
        assertEquals(0, sent)
        assertTrue(EvidenceOrder.publish({ true }) { sent++ })
        assertEquals(1, sent)
    }

    @Test fun aChangeThatComesDuringAnAlertBeginsOnlyAfterIt() {
        val order = mutableListOf<String>()
        val change = Thread { EvidenceOrder.changing { order += "change" } }
        assertTrue(EvidenceOrder.publish({ true }) {
            change.start()
            while (change.state != Thread.State.BLOCKED) {
                check(change.isAlive) { "the change did not wait" }
                Thread.onSpinWait()
            }
            order += "alert"
        })
        change.join()
        assertEquals(listOf("alert", "change"), order)
    }

    @Test fun aRestoreHoldsAlertsBackUntilItEnded() = runBlocking {
        val access = MemoryRestoreAccess()
        access.exclusive { assertFalse(EvidenceOrder.publish({ true }) { error("sent during a restore") }) }
        assertTrue(EvidenceOrder.publish({ true }) {})
    }

    /** The owner's Done on the promises screen, with the real store, at the last moment before the alert. */
    @Test fun hisDoneOnTheRealStoreIsNoticedAndAnotherAlertIsNotLost() = runBlocking {
        val store = PromiseStore(folder.newFolder("promises"))
        store.merge(listOf(PromiseRecord("p1", PromiseKind.OWED_BY_OWNER, "Reader", "reader@example.invalid",
            "I will send it.", null, "thread-a", "message-a", "I will send it.", 1L)))
        val fixture = PredictiveFixture(folder.newFolder("predictive"))
        val row = PredictiveFixture.signal("a")
        fixture.evidence.promises = { listOf(row) }
        fixture.evidence.source = PromiseStore.revision
        fixture.consent(daily = true)
        val result = checkNotNull(fixture.scan(background = true))
        fixture.device.whenAsked = { store.setStatus("p1", PromiseStatus.DONE) }
        assertTrue(runCatching { fixture.runtime.notify(fixture.registry, result) }
            .exceptionOrNull() is PredictiveEvidenceChanged)
        assertFalse("alert" in fixture.device.log)
        fixture.device.whenAsked = {}
        fixture.runtime.notify(fixture.registry, checkNotNull(fixture.scan(background = true)))
        assertEquals("what is still true is announced", 1, fixture.device.log.count { it == "alert" })
    }

    @Test fun aChangedFactIsNoticed() {
        val before = EvidenceOrder.facts.get()
        val facts = FactStore(folder.newFile("facts.json").also { it.delete() })
        assertTrue(facts.add("Works as a coordinator", FactStore.Kind.PROFILE) != null)
        assertTrue(EvidenceOrder.facts.get() > before)
    }
}
