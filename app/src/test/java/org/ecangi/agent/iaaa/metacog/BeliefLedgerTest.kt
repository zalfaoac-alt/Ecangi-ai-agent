package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BeliefLedgerTest {
    private fun ledger(build: BeliefLedger.() -> Unit) = BeliefLedger().apply(build)
    private fun BeliefLedger.standing(id: String) = judge(id).standing

    @Test fun `a conclusion from sources is established and one from an assumption is conditional`() {
        val l = ledger {
            observe("price", "The price is 100", "invoice")
            assume("demand", "Demand stays the same")
            infer("cost", "He pays 100", setOf("price"))
            infer("profit", "He earns the same", setOf("cost", "demand"))
        }
        assertEquals(Standing.ESTABLISHED, l.standing("cost"))
        assertEquals(Judgement(Standing.CONDITIONAL, listOf(setOf("demand"))), l.judge("profit"))
    }

    @Test fun `an observation without a source is refused`() {
        assertThrows(IllegalArgumentException::class.java) { BeliefLedger().observe("x", "x", " ") }
    }

    @Test fun `a different statement cannot borrow the reasons of an earlier one`() {
        val l = ledger { assume("a", "a"); observe("b", "b", "s"); infer("c", "open", setOf("a")) }
        assertThrows(IllegalArgumentException::class.java) { l.infer("c", "closed", setOf("b")) }
        assertEquals(Standing.CONDITIONAL, l.standing("c"))
    }

    @Test fun `withdrawing a source changes everything that rested on it and nothing else`() {
        val l = ledger {
            observe("a", "a", "s1"); observe("b", "b", "s2")
            infer("c", "c", setOf("a")); infer("d", "d", setOf("c")); infer("e", "e", setOf("b"))
        }
        assertEquals(setOf("a", "c", "d"), l.withdraw("a").keys)
        assertEquals(Standing.UNSUPPORTED, l.standing("d"))
        assertEquals(Standing.ESTABLISHED, l.standing("e"))
    }

    @Test fun `a conclusion with a second independent reason survives`() {
        val l = ledger {
            observe("a", "a", "s1"); observe("b", "b", "s2")
            infer("c", "c", setOf("a")); infer("c", "c", setOf("b"))
        }
        assertTrue(l.withdraw("a").keys == setOf("a"))
        assertEquals(Standing.ESTABLISHED, l.standing("c"))
    }

    @Test fun `claims that only support each other are not supported`() {
        val l = ledger {
            assume("start", "start"); infer("a", "a", setOf("start"))
            infer("b", "b", setOf("a")); infer("a", "a", setOf("b"))
        }
        l.withdraw("start")
        assertEquals(Standing.UNSUPPORTED, l.standing("a"))
        assertEquals(Standing.UNSUPPORTED, l.standing("b"))
    }

    @Test fun `new evidence against an assumption defeats what rested on it`() {
        val l = ledger { assume("open", "The shop is open"); infer("go", "Go now", setOf("open")) }
        assertEquals(Standing.CONDITIONAL, l.standing("go"))
        l.observe("sign", "The sign says closed", "photo")
        l.contradict(setOf("open", "sign"))
        assertEquals(Judgement(Standing.DISPUTED, opposedBy = setOf("sign")), l.judge("go"))
        assertEquals(Standing.ESTABLISHED, l.standing("sign"))
    }

    @Test fun `two sources that clash are both disputed`() {
        val l = ledger { observe("a", "10", "s1"); observe("b", "12", "s2"); contradict(setOf("a", "b")) }
        assertEquals(Standing.DISPUTED, l.standing("a"))
        assertEquals(Standing.DISPUTED, l.standing("b"))
        l.withdraw("b")
        assertEquals(Standing.ESTABLISHED, l.standing("a"))
    }

    @Test fun `an assumption never defeats an observation`() {
        val l = ledger { observe("a", "a", "s"); assume("b", "b"); contradict(setOf("a", "b")) }
        assertEquals(Standing.ESTABLISHED, l.standing("a"))
        assertEquals(Standing.DISPUTED, l.standing("b"))
    }

    @Test fun `two assumptions that clash stay conditional and cannot be combined`() {
        val l = ledger {
            assume("a", "a"); assume("b", "b"); contradict(setOf("a", "b")); infer("both", "both", setOf("a", "b"))
        }
        assertEquals(Standing.CONDITIONAL, l.standing("a"))
        assertEquals(Standing.DISPUTED, l.standing("both"))
    }

    @Test fun `too many combinations are reported as unresolved, never as established`() {
        val l = BeliefLedger(maxSupports = 8)
        l.observe("fact", "fact", "s")
        (1..4).forEach { i ->
            l.assume("a$i", "a"); l.assume("b$i", "b")
            l.infer("c$i", "c", setOf("a$i")); l.infer("c$i", "c", setOf("b$i"))
        }
        l.infer("all", "all", setOf("c1", "c2", "c3", "c4"))
        assertEquals(Standing.UNRESOLVED, l.standing("all"))
        assertEquals(Standing.UNRESOLVED, l.standing("fact"))
    }

    /** Against a brute-force definition: which subsets of roots derive the claim. */
    @Test fun `standing equals the exhaustive definition on random ledgers`() {
        repeat(400) { seed ->
            val c = RandomCase(Random(seed))
            c.known.forEach { assertEquals("seed $seed claim $it", c.expected(it), c.ledger.standing(it)) }
        }
    }

    private class RandomCase(r: Random) {
        val ledger = BeliefLedger()
        private val roots = List(5) { "r$it" }
        private val observed = roots.filter { r.nextBoolean() }.toSet()
        private val rules = ArrayList<Pair<String, Set<String>>>()
        val known = roots.toMutableList()
        private val clashes: List<Set<String>>
        private val subsets = List(32) { bits -> roots.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet() }

        init {
            roots.forEach { if (it in observed) ledger.observe(it, it, "s") else ledger.assume(it, it) }
            repeat(6) { i ->
                val id = if (i > 2 && r.nextBoolean()) "c0" else "c$i"
                rule(id, known.shuffled(r).take(1 + r.nextInt(2)))
            }
            clashes = List(2) { known.shuffled(r).take(2).toSet() }.onEach { ledger.contradict(it) }
        }

        private fun rule(id: String, from: List<String>) {
            if (id in from) return
            ledger.infer(id, id, from.toSet())
            rules += id to from.toSet()
            if (id !in known) known += id
        }

        private fun closure(of: Set<String>): Set<String> {
            val out = of.toMutableSet()
            while (rules.any { (c, p) -> c !in out && out.containsAll(p) && out.add(c) }) Unit
            return out
        }

        private fun minimal(all: List<Set<String>>) = all.filter { s -> all.none { it != s && s.containsAll(it) } }

        private fun opposed(way: Set<String>) =
            minimal(subsets.filter { s -> closure(s).let { all -> clashes.any { all.containsAll(it) } } })
                .any { n -> n.any { it in way } && observed.containsAll(n - way) }

        fun expected(id: String): Standing {
            val ways = minimal(subsets.filter { id in closure(it) })
            val good = ways.filterNot(::opposed)
            return when {
                ways.isEmpty() -> Standing.UNSUPPORTED
                good.any { observed.containsAll(it) } -> Standing.ESTABLISHED
                good.isNotEmpty() -> Standing.CONDITIONAL
                else -> Standing.DISPUTED
            }
        }
    }
}
