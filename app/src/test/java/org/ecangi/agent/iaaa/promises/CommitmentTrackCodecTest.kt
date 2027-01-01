package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalTime

class CommitmentTrackCodecTest {
    @get:Rule val folder = TemporaryFolder()

    private val full = CommitmentTrack(version = 4, stage = CommitmentStage.CONDITIONAL,
        grounding = CommitmentGrounding.PROBABLE, importance = CommitmentImportance.HIGH,
        origin = CommitmentOrigin(CommitmentChannel.FILE, "offer.pdf", "content://docs/1", NOW),
        timing = CommitmentTiming("by Friday at 5", LocalTime.of(17, 0), TODAY, CommitmentRepeat.WEEKLY, true),
        condition = "once the deposit arrives", needs = setOf("b2", "a1"),
        history = listOf(CommitmentChange(3, NOW, CommitmentStage.PARTIAL, CommitmentActor.EVIDENCE, proof(), TODAY)),
        suggestion = CommitmentSuggestion(CommitmentStage.RENEGOTIATED, proof("Next week is fine."), TODAY.plusDays(7)),
        snoozedUntil = NOW, postponed = 2, alerts = mapOf("OVERDUE:2026-12-20" to NOW), draft = "Any news?",
        detailed = true)

    @Test fun everyFieldSurvivesSavingAndReading() {
        assertEquals(full, CommitmentTrackCodec.decode(CommitmentTrackCodec.encode(full)))
        val saved = row("c3", track = full)
        assertEquals(saved, PromiseStore.decode(JSONArray(PromiseStore.encode(listOf(saved)).toString())).single())
        val plain = row("c3").copy(track = null)
        assertFalse(PromiseStore.encode(listOf(plain)).getJSONObject(0).has(CommitmentTrackCodec.FIELD))
        assertEquals(plain, PromiseStore.decode(PromiseStore.encode(listOf(plain))).single())
    }

    @Test fun theEncryptedBackupSectionBringsBackEveryDetailAndKeepsLocalDecisions() {
        val from = PromiseStore(folder.newFolder())
        from.merge(listOf(row("c3", track = full), row("d4")))
        val section = JSONArray(PromiseStore.encode(from.load()).toString())
        val target = PromiseStore(folder.newFolder())
        val local = row("d4").copy(status = PromiseStatus.DISMISSED)
        target.merge(listOf(local))
        repeat(2) { target.restore(PromiseStore.decode(section)) }
        assertEquals(setOf(local, row("c3", track = full)), target.load().toSet())
    }

    @Test fun aDamagedTrackIsRefusedNotGuessed() {
        val wrong = CommitmentTrackCodec.encode(full).put("stage", "FINISHED_MAYBE")
        assertThrows(IllegalArgumentException::class.java) { CommitmentTrackCodec.decode(wrong) }
        val zero = CommitmentTrackCodec.encode(full).put("version", 0)
        assertThrows(IllegalArgumentException::class.java) { CommitmentTrackCodec.decode(zero) }
        assertFalse(CommitmentTrackCodec.valid(full.copy(draft = "x".repeat(601))))
    }

    @Test fun privateNumbersInTheTrackAreRefusedLikeThoseInThePromise() {
        assertTrue(PromiseStore.isPersistable(row("c3", track = full)))
        val card = full.copy(draft = "Pay with 4111 1111 1111 1111 please")
        assertFalse(PromiseStore.isPersistable(row("c3", track = card)))
    }

    @Test fun onlyMailMustNameAnAddress() {
        val file = row("c3", track = full).copy(counterpartyAddress = "")
        assertTrue(PromiseStore.isPersistable(file))
        assertFalse(PromiseStore.isPersistable(row("c3").copy(counterpartyAddress = "")))
    }

    @Test fun whatWasFoundAndRefusedSurvives() {
        val kept = full.copy(found = CommitmentFound(PromiseKind.OWED_TO_OWNER, null), refused = setOf("m1/FULFILLED"),
            timing = full.timing.copy(day = 31))
        assertEquals(kept, CommitmentTrackCodec.decode(CommitmentTrackCodec.encode(kept)))
    }
}
