package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Fact
import org.ecangi.agent.iaaa.deepmemory.FactStore.Kind
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

class FactRestoreCasesTest {
    private class Shape(val status: Status = Status.CONFIRMED, val project: String = "", val origin: String = "",
                        val trashed: Boolean = false, val sensitive: Boolean = false, val kind: Kind = Kind.FACT)

    private fun store() = FactStore(File(Files.createTempDirectory("cases").toFile(), "facts.json"))
    private fun rows(facts: List<Fact>) = JSONArray().apply { facts.forEach { put(FactStore.encode(it)) } }
    private fun fact(id: String, text: String, at: Long, s: Shape = Shape()) = Fact(id, text, s.kind, 1, at,
        trashed = s.trashed, source = if (s.status == Status.CONFIRMED) "owner" else "model", status = s.status,
        sensitive = s.sensitive, project = s.project, origin = s.origin)

    private class Restored(val mine: List<Fact>, val sent: JSONArray, val after: List<Fact>, val baseline: JSONObject)

    private fun restore(mine: List<Fact>, sent: List<Fact>): Restored {
        val s = store()
        s.mergeFrom(rows(mine))
        val before = s.all(true)
        val baseline = JSONObject().also { FactRestoreProof.capture(it, before) }
        s.mergeFrom(rows(sent))
        return Restored(before, rows(sent), s.all(true), baseline)
    }

    private fun missing(r: Restored, after: List<Fact> = r.after): Int {
        val s = store()
        val file = File(Files.createTempDirectory("after").toFile(), "facts.json")
        SecureJson.write(file, rows(after).toString())
        return FactRestoreProof.check(r.sent, FactStore(file).takeIf { it.all(true).size == after.size } ?: s,
            r.baseline).missing
    }

    private fun proved(name: String, mine: Fact, sent: Fact) =
        assertEquals(name, 0, missing(restore(listOf(mine), listOf(sent))))

    @Test fun everyRightResultOfOneRecordIsRecognised() {
        proved("said himself after a note", fact("a", "tea", 10, Shape(origin = "note:1")), fact("x", "tea", 20))
        proved("his older word over a newer guess",
            fact("a", "tea", 30, Shape(Status.PROVISIONAL)), fact("a", "tea", 20))
        proved("his older other word over a guess",
            fact("a", "tea", 30, Shape(Status.PROVISIONAL)), fact("a", "milk", 20))
        proved("deleted there, known here", fact("a", "tea", 10), fact("x", "tea", 20, Shape(trashed = true)))
        proved("deleted there before", fact("a", "tea", 30), fact("x", "tea", 20, Shape(trashed = true)))
        proved("deleted in a project, general here", fact("a", "tea", 10),
            fact("x", "tea", 20, Shape(project = "P", trashed = true)))
        proved("moved to another project here", fact("a", "tea", 30), fact("a", "tea", 20, Shape(project = "P")))
        proved("marked private there", fact("a", "tea", 30), fact("a", "tea", 20, Shape(sensitive = true)))
        proved("a guess of another kind", fact("a", "tea", 10),
            fact("a", "milk", 20, Shape(Status.PROVISIONAL, kind = Kind.PROFILE)))
    }

    private fun any(r: Random, ids: List<String>) = List(r.nextInt(1, 5)) {
        fact(ids.random(r), listOf("tea", "milk", "bread").random(r), r.nextLong(1, 6) * 10,
            Shape(listOf(Status.CONFIRMED, Status.CONFIRMED, Status.PROVISIONAL).random(r),
                    listOf("", "", "P").random(r),
                if (r.nextInt(6) == 0) "note:1" else "", r.nextInt(4) == 0, r.nextInt(5) == 0,
                    if (r.nextInt(5) == 0) Kind.PROFILE else Kind.FACT))
    }.distinctBy { it.id }

    /** A phone with a past: what it holds came from two earlier merges, so guesses already wait beside his words. */
    private fun phone(r: Random, ids: List<String>): List<Fact> = store().let { s ->
        s.mergeFrom(rows(any(r, ids)))
        s.mergeFrom(rows(any(r, ids)))
        s.all(true)
    }

    /** Whatever two phones hold, the merge's result is proved: a right restore never stays unfinished. */
    @Test fun everyMergeOfTwoPhonesIsProved() {
        val wrong = (1..RUNS).mapNotNull { seed ->
            val r = Random(seed)
            val x = restore(phone(r, listOf("a", "b", "c", "d")), phone(r, listOf("a", "b", "x", "y")))
            if (missing(x) == 0) null else "seed $seed\n mine ${x.mine}\n sent ${x.sent}\n now ${x.after}"
        }
        assertEquals("${wrong.size} of $RUNS\n" + wrong.take(3).joinToString("\n"), 0, wrong.size)
    }

    /** The same results, damaged: his word lost, turned into a guess, replaced, or deleted. Each must be noticed. */
    @Test fun aDamagedResultIsNeverProved() {
        val unseen = ArrayList<String>()
        var tried = 0
        for (seed in 1..RUNS) {
            val r = Random(seed)
            val x = restore(phone(r, listOf("a", "b", "c", "d")), phone(r, listOf("a", "b", "x", "y")))
            val at = x.after.indexOfFirst { it.status == Status.CONFIRMED && !it.trashed }
            if (at < 0) continue
            val f = x.after[at]
            listOf(null, f.copy(text = "water"), f.copy(status = Status.PROVISIONAL), f.copy(trashed = true),
                f.copy(project = "Q")).forEach { bad ->
                tried++
                val now = x.after.filterIndexed { n, _ -> n != at } + listOfNotNull(bad)
                // His same words in general stand for the one of a project: only then may that one be absent.
                val covered = bad == null && now.any { it.project.isEmpty() && !it.trashed && it.text == f.text }
                if (!covered && missing(x,
                    now) == 0) unseen += "seed $seed bad=$bad\n mine ${x.mine}\n sent ${x.sent}\n now $now"
            }
        }
        assertTrue(tried > RUNS)
        assertEquals("${unseen.size} of $tried\n" + unseen.take(3).joinToString("\n"), 0, unseen.size)
    }

    private companion object { const val RUNS = 1000 }
}
