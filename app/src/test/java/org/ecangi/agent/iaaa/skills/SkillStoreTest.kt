package org.ecangi.agent.iaaa.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkillStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store get() = SkillStore(File(tmp.root, SkillStore.FILE_NAME))
    private val way = Skill("", "تقرير أسعار", "عندما يطلب مقارنة أسعار",
        listOf("web_search in the local language", "table"), listOf("one source only"))

    @Test fun itIsOnTrialUntilItWorksAgain() {
        val s = store.keep(null, way, 10)!!
        assertEquals(Skill.State.TRIAL, s.state)
        store.outcome(setOf(s.id), true, 20)
        assertEquals(Skill.State.PROVEN to 2, store.all().single().let { it.state to it.worked })
    }

    @Test fun whatFailsTwiceInARowIsPutAsideAndNotOffered() {
        val s = store.keep(null, way, 10)!!
        store.outcome(setOf(s.id), false); assertEquals(Skill.State.TRIAL, store.all().single().state)
        store.outcome(setOf(s.id), false); assertEquals(Skill.State.ASIDE, store.all().single().state)
        assertNull(SkillTool.hint(store.all()))
    }

    /** Other steps are another way: what the old ones achieved stays on record and proves nothing for the new ones. */
    @Test fun changedStepsMustProveThemselvesAndAnUnknownIdIsANewWay() {
        val s = store.keep(null, way, 10)!!
        store.outcome(setOf(s.id), true); store.outcome(setOf(s.id), false)
        assertEquals("a better name only", Skill.State.PROVEN to 1,
            store.keep(s.id, way.copy(title = "اسم"))!!.let { it.state to it.version })
        val new = store.keep(s.id, way.copy(steps = listOf("better")))!!
        assertEquals(Skill.State.TRIAL, new.state)
        assertEquals(listOf(1, 0, 2, 2, 1), new.run { listOf(worked, failed, version, workedBefore, failedBefore) })
        assertEquals(new, store.all().single())
        store.keep("invented", way.copy(title = "أخرى"))
        assertEquals(2, store.all().size)
        assertTrue(store.delete(s.id)); assertFalse(store.delete(s.id))
    }

    @Test fun aSecretIsNeverWrittenAndAnEmptyWayNeither() {
        assertNull(store.keep(null, way.copy(steps = listOf(" "))))
        store.keep(null, way.copy(steps = listOf("log in with password: Hunter2secret99")))
        assertFalse(store.all().single().steps.single().contains("Hunter2secret99"))
    }

    @Test fun aRestoreAddsOnlyWhatIsMissingAndADamagedListIsNotHalfRead() {
        val mine = store.keep(null, way, 10)!!
        assertEquals(1, store.mergeFrom(listOf(mine.copy(title = "changed"), way.copy(id = "b"))))
        assertEquals("تقرير أسعار", store.all().first { it.id == mine.id }.title)
        assertEquals(store.all(), SkillStore.decode(SkillStore.encode(store.all())))
        assertThrows(Exception::class.java) { SkillStore.decode(SkillStore.encode(listOf(mine, mine))) }
    }

    /** Two failures in a row put it aside, whatever it did before; two with a success between them do not. */
    @Test fun onlyFailuresInARowPutItAside() {
        fun after(vararg went: Boolean): Skill {
            val s = store.keep(null, way, 10)!!
            went.forEach { store.outcome(setOf(s.id), it) }
            return store.all().first { it.id == s.id }.also { store.clear() }
        }
        assertEquals(Skill.State.ASIDE, after(true, true, true, false, false).state)
        assertEquals(Skill.State.PROVEN, after(true, false, true, false).state)
        assertEquals(Skill.State.PROVEN, after(false, true, false, true, false)
            .also { assertEquals(3 to 1, it.failed to it.failedInARow) }.state)
    }

    @Test fun aListFromBeforeVersionsIsStillRead() {
        val row = SkillStore.encode(listOf(way.copy(id = "a"))).getJSONObject(0)
        listOf("version", "workedBefore", "failedBefore", "failedInARow").forEach(row::remove)
        assertEquals(1, SkillStore.decode(org.json.JSONArray().put(row)).single().version)
    }

    /** Dot M4-27, M4-28. */
    @Test fun theTimesOfAWayAreTheTimesItWasMadeAndChanged() {
        val s = store.keep(null, way, 10)!!
        assertEquals(10L to 10L, s.made to s.used)
        assertEquals(10L to 30L, store.keep(s.id, way.copy(steps = listOf("better")), 30)!!.let { it.made to it.used })
    }
}
