package org.ecangi.agent.iaaa

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StructuredReplyScopeTest {
    @Test fun onlyTheStructuredCoroutineAndItsChildrenCarryTheScope() = runBlocking {
        assertFalse(StructuredReplyScope.active())
        withContext(StructuredReplyScope()) {
            assertTrue(StructuredReplyScope.active())
            assertTrue(async { StructuredReplyScope.active() }.await())
        }
        assertFalse(StructuredReplyScope.active())
    }
}
