package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditingBarTest {
    @Test fun theBarNamesTheProjectAndOnlyWhenThereIsOne() {
        assertEquals("📁 المعمل", projectLabel(" المعمل "))
        assertNull(projectLabel(" "))
    }
}
