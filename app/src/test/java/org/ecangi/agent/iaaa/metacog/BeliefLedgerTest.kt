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
            assume("start", "start"); infer("a", "a", setOf("start")); infer("b", "b", setOf("a")); infer("a", "a", setOf("b"))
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
            val r = Random(seed)
            val l = BeliefLedger()
            val roots = (0 until 5).map { "r$it" }
            val observed = roots.filter { r.nextBoolean() }.toSet()
            roots.forEach { if (it in observed) l.observe(it, it, "s") else l.assume(it, it) }
            val rules = ArrayList<Pair<String, Set<String>>>()
            val known = roots.toMutableList()
            repeat(6) { i ->
                val premises = known.shuffled(r).take(1 + r.nextInt(2)).toSet()
                val id = if (i > 2 && r.nextBoolean()) "c0" else "c$i"
                if (id !in premises) { l.infer(id, id, premises); rules += id to premises; if (id !in known) known += id }
            }
            val clashes = List(2) { known.shuffled(r).take(2).toSet() }.onEach { l.contradict(it) }
            fun closure(of: Set<String>): Set<String> {
                val out = of.toMutableSet()
                while (rules.any { (c, p) -> c !in out && out.containsAll(p) && out.add(c) }) Unit
                return out
            }
            fun impossible(of: Set<String>) = closure(of).let { all -> clashes.any { all.containsAll(it) } }
            val subsets = (0 until 32).map { bits -> roots.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet() }
            fun minimal(sets: List<Set<String>>) = sets.filter { s -> sets.none { it != s && s.containsAll(it) } }
            val nogoods = minimal(subsets.filter(::impossible))
            known.forEach { id ->
                val ways = minimal(subsets.filter { id in closure(it) })
                val good = ways.filter { w -> nogoods.none { n -> n.any { it in w } && observed.containsAll(n - w) } }
                val expected = when {
                    ways.isEmpty() -> Standing.UNSUPPORTED
                    good.any { observed.containsAll(it) } -> Standing.ESTABLISHED
                    good.isNotEmpty() -> Standing.CONDITIONAL
                    else -> Standing.DISPUTED
                }
                assertEquals("seed $seed claim $id", expected, l.standing(id))
            }
        }
    }
}
