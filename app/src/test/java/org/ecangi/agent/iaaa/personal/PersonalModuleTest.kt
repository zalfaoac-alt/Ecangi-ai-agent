package org.ecangi.agent.iaaa.personal

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalModuleTest {
    @Test fun idIsStable() { assertEquals("personal", PersonalModule.ID) }
}
