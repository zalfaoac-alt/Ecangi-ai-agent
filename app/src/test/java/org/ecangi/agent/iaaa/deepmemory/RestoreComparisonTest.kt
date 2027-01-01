package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class RestoreComparisonTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = SecretKeySpec(ByteArray(32) { 7 }, "AES")
    @Before fun sealed() { DeviceKey.override = { key } }
    @After fun clear() { DeviceKey.override = null }

    @Test fun baselineChecksLocalTombstonesAndProjectHistoryWithoutCountingThemAsNewImports() {
        val facts = FactStore(File(temp.root, "facts.json"))
        val project = ProjectStore.Project("fixture", "Synthetic", "goal", "state",
            ProjectStore.Stage.DRAFT, ProjectStore.Status.ACTIVE, emptyList(), listOf(1L to "earlier choice"), 2)
        fun actual(p: ProjectStore.Project, deleted: Set<String>) = MemoryRestoreVerification.Actual(
            facts, JSONObject(), emptyList(), listOf(p),
            SovereignMemory.Snapshot(emptyList(), emptyList(), deleted), null)
        val before = actual(project, setOf("deleted-fixture"))
        val baseline = MemoryRestoreVerification.Baseline.capture(before)
        val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray())
        val control = RestoreComparison(input, before, baseline).compare { "" }
        assertEquals(emptyList<String>(), control.missing)
        assertEquals(0, control.restored)
        val after = actual(project.copy(history = emptyList()), emptySet())
        val result = RestoreComparison(input, after, baseline).compare { "" }
        assertEquals(setOf("project history (1)", "explicit note tombstones (1)"), result.missing.toSet())
    }
}
