package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.metacog.ReasonContext
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ReasonTurnDataTest {
    @Test fun capturedOwnerContextStaysInItsTurnAndNestedTurnCannotReplaceIt() = runBlocking {
        val original = ReasonContext.capture(listOf("fictional original fact"), emptyList())
        val nested = ReasonContext.capture(listOf("fictional distinct fact"), emptyList())
        assertNull(coroutineContext[ReasonTurnData])
        withContext(ReasonTurnData(original)) {
            assertSame(original, coroutineContext[ReasonTurnData]?.context)
            assertSame(original, async { coroutineContext[ReasonTurnData]?.context }.await())
            withContext(ReasonTurnData(nested)) {
                assertSame(nested, coroutineContext[ReasonTurnData]?.context)
            }
            assertSame(original, coroutineContext[ReasonTurnData]?.context)
        }
        assertNull(coroutineContext[ReasonTurnData])
    }
}
