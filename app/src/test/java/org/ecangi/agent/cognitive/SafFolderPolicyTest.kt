package org.ecangi.agent.cognitive

import org.junit.Assert.*
import org.junit.Test

class SafFolderPolicyTest {
    @Test fun permitsOrdinaryFolderNames() {
        assertTrue(SafFolderPolicy.safeFolderName("Invoices 2026"))
        assertTrue(SafFolderPolicy.safeFolderName("مستنداتي"))
        assertTrue(SafFolderPolicy.safeFolderName("Rapports"))
    }
    @Test fun rejectsTraversalAndInvalidNames() {
        for (name in listOf("", "..", ".", " data ", "a/b", "a\\\\b", "x\nnext")) {
            assertFalse("Unsafe: " + name, SafFolderPolicy.safeFolderName(name))
        }
        assertFalse(SafFolderPolicy.safeFolderName("x".repeat(101)))
    }
}
