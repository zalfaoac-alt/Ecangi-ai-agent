package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.mail
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

/** Months of invented use in random order. Whatever happens, the promises of the engine itself must hold. */
class CommitmentLongRunTest {
    @get:Rule val folder = TemporaryFolder()

    private inner class Life(private val seed: Int) {
        private val chance = Random(seed)
        private val phone = FakeCommitmentPorts(folder.newFolder())
        private val ids = linkedSetOf<String>()
        private val keys = mutableMapOf<String, Any>()
        private var count = 0
        private var said = 0
        private var senseless = false

        private fun rows() = PromiseStore(phone.home).load()

        private suspend fun round() {
            phone.beforeAnswer = { require(!senseless) { "senseless" } }
            val before = rows().associateBy { it.id }
            phone.engine().round(chance.nextBoolean())
            rows().forEach { after -> fair(before[after.id], after) }
            phone.alerts.drop(said).flatten().forEach { notice ->
                assertEquals("seed $seed: a finished item spoke", PromiseStatus.OPEN, notice.row.status)
            }
            said = phone.alerts.size
        }

        /** Whatever a round alone closed was closed by the words of the side that was waiting. */
        private fun fair(before: PromiseRecord?, after: PromiseRecord) {
            if (before?.status == PromiseStatus.OPEN && after.status != PromiseStatus.OPEN) {
                val proof = after.track?.history?.last { it.stage.closed }?.proof
                assertTrue("seed $seed: closed without the right proof", proof != null && "waiting" in proof.quote)
            }
            if (before != null && before.status != PromiseStatus.OPEN && after.status == PromiseStatus.OPEN) {
                throw AssertionError("seed $seed: reopened alone")
            }
        }

        private fun found() {
            val kind = if (chance.nextBoolean()) PromiseKind.OWED_BY_OWNER else PromiseKind.OWED_TO_OWNER
            val due = CommitmentLifecycle.today(phone.clock).plusDays(chance.nextLong(0, 20))
                .takeIf { chance.nextBoolean() }
            // Often the same sentence in the same conversation again, with another message or date.
            val number = if (chance.nextInt(3) == 0) chance.nextInt(count + 1) else ++count
            val repeat = listOf(CommitmentRepeat.NONE, CommitmentRepeat.MONTHLY, CommitmentRepeat.DAILY).random(chance)
            val fresh = row("n$number", kind, due, CommitmentFixtures.tracked(kind, phone.clock - 1)
                .let { it.copy(timing = it.timing.copy(repeat = repeat)) })
            phone.mailRows = listOf(fresh.copy(id = "n${number}_${kind}_${chance.nextInt(2)}",
                sourceMessageId = "message_${number}_${chance.nextInt(2)}"))
                .map { it.copy(id = CommitmentReader.digest(it.sourceMessageId + it.kind + it.evidenceQuote + it.due)) }
        }

        private fun heard() {
            val open = rows().filter { it.status == PromiseStatus.OPEN }.randomOrNull(chance) ?: return
            val waitingSide = chance.nextBoolean()
            val words = if (waitingSide) "The waiting side has it." else "The other side says it is done."
            val change = listOf("FULFILLED", "CANCELLED", "PARTIAL", "NEW_DATE", "DISPUTED").random(chance)
            val at = phone.clock - chance.nextLong(0, 3 * DAY)
            phone.mailbox = listOf(mail(open, words, waitingSide == (open.kind == PromiseKind.OWED_TO_OWNER), at,
                "message_h${chance.nextInt(1_000_000)}"))
            phone.changes = { JSONArray().put(JSONObject().put("id", open.id).put("change", change)
                .put("sourceId", phone.mailbox.first().texts.last().id).put("quote", words).put("certainty", "clear")) }
        }

        private fun decided() {
            val target = rows().randomOrNull(chance) ?: return
            val decision = CommitmentOwner.Decision(CommitmentOwner.Action.entries.random(chance), phone.clock,
                CommitmentLifecycle.today(phone.clock).plusDays(chance.nextLong(0, 40)), chance.nextLong(1, 5))
            phone.register.update(PromisePublication.ownerDecision) { all ->
                all.map { if (it.id == target.id) CommitmentOwner.decide(it, decision) else it }
            }
        }

        private fun restored() {
            val copy = PromiseStore.decode(JSONArray(PromiseStore.encode(rows()).toString()))
            phone.register.restore(copy)
        }

        suspend fun live(steps: Int) {
            repeat(steps) {
                when (chance.nextInt(9)) {
                    0, 1 -> found()
                    2, 3 -> heard()
                    4, 5 -> decided()
                    6 -> restored()
                    7 -> phone.online = chance.nextInt(4) != 0
                    else -> { senseless = chance.nextInt(5) == 0; phone.notes = listOf(chat("Note $it", phone.clock)) }
                }
                phone.accepted = chance.nextInt(6) != 0
                phone.clock += chance.nextLong(DAY / 48, 2 * DAY)
                round()
                sound()
            }
        }

        private fun sound() {
            val rows = rows()
            ids += rows.map { it.id }
            assertEquals("seed $seed: a commitment disappeared", ids, rows.map { it.id }.toSet())
            assertEquals("seed $seed: repaired by itself", rows, CommitmentHealth.repair(rows))
            rows.forEach { row ->
                assertEquals("seed $seed: identity changed", keys.getOrPut(row.id) { PromiseIdentity.dedupeKey(row) },
                    PromiseIdentity.dedupeKey(row))
            }
            assertTrue("seed $seed: ${phone.states.load().health}", phone.states.load().health.serious.isEmpty())
        }
    }

    @Test fun nothingIsLostClosedWronglyOrRepeatedOverMonths() = runBlocking {
        val lives = System.getProperty("commitment.lives")?.toInt() ?: 12
        repeat(lives) { Life(it).live(60) }
    }
}
