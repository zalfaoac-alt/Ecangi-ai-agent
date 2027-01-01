package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Test

class FolderGrantsTest {
    @Test fun aFolderHeTookOffIsGivenBackUnlessAnotherChoiceNeedsIt() {
        assertEquals(setOf("a"), FolderGrants.unused(listOf("a", "b"), listOf("b", "c")))
        assertEquals(emptySet<String>(), FolderGrants.unused(listOf("b"), listOf("b")))
    }
}
