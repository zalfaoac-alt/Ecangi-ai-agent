package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneModuleTest {
    @Test fun idIsStable() { assertEquals("phone", PhoneModule.ID) }
}
