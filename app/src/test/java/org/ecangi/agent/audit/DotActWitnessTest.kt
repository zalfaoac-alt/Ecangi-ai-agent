package org.ecangi.agent.audit

import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Dot's witnesses on 63accf68 for the actions area (ACT-R01), with Dot's own values. All were red there. */
class DotActWitnessTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(name: String) = ProjectStore(File(tmp.root, name))
    private fun backup(s: ProjectStore) = JSONArray().apply { s.all().forEach { put(ProjectStore.encode(it)) } }

    /** Two phones holding the same project with one planned action. */
    private fun phones(): Triple<ProjectStore, ProjectStore, Pair<String, String>> {
        val a = store("a.json"); val b = store("b.json")
        val p = a.create("Fixture project", "Synthetic objective", now = 1)
        val action = a.addEntry(p.id, "action", "Synthetic action", now = 2)!!
        b.mergeFrom(backup(a))
        return Triple(a, b, p.id to action.id)
    }

    @Test fun anUnrelatedLaterEditCannotReviveACancelledAction() {
        val (a, b, ids) = phones()
        a.markAction(ids.first, ids.second, ProjectStore.ActionState.CANCELLED, now = 3)
        b.setState(ids.first, "Unrelated remote update", now = 4)
        a.mergeFrom(backup(b))
        assertEquals(ProjectStore.ActionState.CANCELLED, a.all().single().entries.single().state)
    }

    @Test fun anUnrelatedLaterEditCannotUndoAVerifiedAction() {
        val (a, b, ids) = phones()
        a.markAction(ids.first, ids.second, ProjectStore.ActionState.EXECUTED, now = 3)
        a.markAction(ids.first, ids.second, ProjectStore.ActionState.VERIFIED, now = 4)
        b.setState(ids.first, "Unrelated remote update", now = 5)
        a.mergeFrom(backup(b))
        assertEquals(ProjectStore.ActionState.VERIFIED, a.all().single().entries.single().state)
    }

    @Test fun anUnrelatedLaterEditCannotReopenAClosedProject() {
        val (a, b, ids) = phones()
        a.setStatus(ids.first, ProjectStore.Status.CLOSED, now = 3)
        b.setState(ids.first, "Unrelated remote update", now = 4)
        a.mergeFrom(backup(b))
        assertEquals(ProjectStore.Status.CLOSED, a.all().single().status)
    }
}
