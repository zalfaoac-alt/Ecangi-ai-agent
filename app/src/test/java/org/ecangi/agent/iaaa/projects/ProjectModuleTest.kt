package org.ecangi.agent.iaaa.projects

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectModuleTest {
    @Test fun idIsStable() { assertEquals("projects", ProjectModule.ID) }
}
