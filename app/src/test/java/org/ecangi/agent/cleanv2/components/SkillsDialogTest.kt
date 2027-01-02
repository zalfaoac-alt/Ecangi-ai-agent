package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.skills.Skill
import org.junit.Assert.assertEquals
import org.junit.Test

class SkillsDialogTest {
    @Test fun heReadsWhereEachStands() = speaking("en") {
        val s = Skill("a", "t", "w", listOf("x"))
        assertEquals("On trial · worked 1 · failed 0", skillState(s))
        assertEquals("Proven · worked 2 · failed 0", skillState(s.copy(worked = 2)))
        assertEquals("Put aside because it failed · worked 1 · failed 2",
            skillState(s.copy(failed = 2, failedInARow = 2)))
    }
}
