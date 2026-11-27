package org.ecangi.agent.iaaa.media

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaModuleTest {
    @Test fun idIsStable() { assertEquals("media", MediaModule.ID) }
}
