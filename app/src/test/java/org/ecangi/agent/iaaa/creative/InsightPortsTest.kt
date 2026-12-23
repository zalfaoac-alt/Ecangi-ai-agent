package org.ecangi.agent.iaaa.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class InsightPortsTest {
    @Test fun sourceIdsDependOnlyOnTheAddressNotOnArrivalOrder() {
        val a = SourceRegistry(); val b = SourceRegistry()
        val x = a.register("https://Example.com/p/?utm_source=z", "t", "s", Basis.SNIPPET_ONLY, 1)
        b.register("https://other.example/q", "t", "s", Basis.SNIPPET_ONLY, 1)
        val y = b.register("https://example.com/p", "t", "s", Basis.SNIPPET_ONLY, 2)
        assertEquals(x.sourceId, y.sourceId)
    }

    @Test fun aPageReadUpgradesASnippetButASnippetNeverReplacesAPage() {
        val r = SourceRegistry()
        r.register("https://a.example/x", "t", "snippet", Basis.SNIPPET_ONLY, 1)
        val page = r.register("https://a.example/x", "t", "full page text", Basis.PAGE_READ, 2)
        assertEquals(Basis.PAGE_READ, page.basis)
        assertEquals("full page text", r.register("https://a.example/x", "t", "snippet", Basis.SNIPPET_ONLY, 3).text)
        assertEquals(1, r.all().size)
    }

    @Test fun stopAndBudgetBlockEveryKindOfCall() {
        var stopped = false
        val g = Guard({ stopped }, Budget(providerCalls = 1, reasonerCalls = 1, searches = 1, pageReads = 1))
        assertTrue(g.tryUse(Guard.Kind.SEARCH))
        assertFalse(g.tryUse(Guard.Kind.SEARCH))
        assertTrue(Guard.Kind.SEARCH in g.exhausted())
        stopped = true
        assertFalse(g.tryUse(Guard.Kind.PROVIDER))
        assertEquals(1, g.usage().searches)
    }

    /** Many callers at the same instant: exactly the allowed number of calls, never one more and never one lost. */
    @Test fun theBudgetIsExactWhenManyCallersCompete() {
        val allowed = 400_000
        val callers = 8
        val g = Guard({ false }, Budget(searches = allowed))
        val granted = AtomicInteger()
        val go = CountDownLatch(1)
        val threads = (1..callers).map {
            thread { go.await(); while (g.tryUse(Guard.Kind.SEARCH)) granted.incrementAndGet() }
        }
        go.countDown()
        threads.forEach { it.join() }
        assertEquals(allowed, granted.get())
        assertEquals(allowed, g.usage().searches)
        assertTrue(Guard.Kind.SEARCH in g.exhausted())
    }

    @Test fun aQuoteMustReallyBeInTheBodyAndLongEnough() {
        assertTrue(Text.contains("Bakeries that sell by subscription keep customers.", "sell by subscription keep customers"))
        assertFalse(Text.contains("anything", "short"))
        assertFalse(Text.contains("Something else entirely here.", "sell by subscription keep customers"))
    }

    @Test fun feedbackOnlyOrdersAndUnknownIsNeutral() = kotlinx.coroutines.runBlocking {
        val s = InMemoryFeedbackStore()
        assertEquals(0.0, s.weight("a", ""), 0.0)
        s.record(OwnerFeedback("a", approved = false))
        assertTrue(s.weight("a", "") < 0.0)
        assertEquals(0.0, s.weight("b", ""), 0.0)
    }
}
