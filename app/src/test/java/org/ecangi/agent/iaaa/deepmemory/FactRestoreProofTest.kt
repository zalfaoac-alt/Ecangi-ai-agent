package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FactRestoreProofTest {
    private fun store() = FactStore(File(Files.createTempDirectory("proof").toFile(), "facts.json"))
    private enum class FixtureState(val status: String, val trashed: Boolean) {
        CONFIRMED("CONFIRMED", false), PROVISIONAL("PROVISIONAL", false), TRASHED("CONFIRMED", true)
    }
    private fun row(id: String, words: String, scope: String, at: Long, state: FixtureState = FixtureState.CONFIRMED) =
        JSONObject().put("id", id).put("text", words).put("kind", "FACT").put("project", scope)
            .put("status", state.status).put("source", if (state.status == "CONFIRMED") "owner" else "model")
            .put("created", 1).put("updated", at).put("trashed", state.trashed)
    private fun rows(vararg entries: JSONObject) = JSONArray().apply { entries.forEach { put(it) } }
    private fun baseline(s: FactStore) = JSONObject().also { FactRestoreProof.capture(it, s.all(true)) }

    @Test fun wrongProjectAndMissingLocalOnlyFactCannotBeCertified() {
        val local = store()
        val alpha = row("a", "synthetic same wording", "Alpha", 10, state = FixtureState.TRASHED)
        val private = row("p", "synthetic baseline only", "Private", 12)
        local.mergeFrom(rows(alpha, private))
        val before = baseline(local)
        val incoming = rows(row("b", "synthetic same wording", "Beta", 20))
        val broken = store().also { it.mergeFrom(rows(alpha)) }
        assertEquals(2, FactRestoreProof.check(incoming, broken, before).missing)
        local.mergeFrom(incoming)
        val good = FactRestoreProof.check(incoming, local, before)
        assertEquals(0, good.missing)
        assertEquals(1, good.restored)
    }

    @Test fun ownerValueRetainedWithModelAlternativeIsVerifiedNotRejected() {
        val local = store()
        local.mergeFrom(rows(row("id", "synthetic owner value", "P", 10)))
        val before = baseline(local)
        val incoming = rows(row("id", "synthetic model value", "P", 20, FixtureState.PROVISIONAL))
        local.mergeFrom(incoming)
        assertEquals(0, FactRestoreProof.check(incoming, local, before).missing)
        val broken = store().also { it.mergeFrom(incoming) }
        assertTrue(FactRestoreProof.check(incoming, broken, before).missing > 0)
    }

    /** A wrong clock in the backup must not leave the whole restore pending for ever. */
    @Test fun aRecordFromTheFutureIsVerifiedWithTheTimeOfThisPhone() {
        val far = System.currentTimeMillis() * 50
        val local = store()
        local.mergeFrom(rows(row("known", "synthetic owner value", "P", 10), row("guess", "synthetic guess", "P",
            10, FixtureState.PROVISIONAL)))
        val before = baseline(local)
        val incoming = rows(row("known", "synthetic other value", "P", far), row("fresh", "synthetic fresh value",
            "P", far),
            row("sure", "synthetic guess", "P", far))
        local.mergeFrom(incoming)
        val good = FactRestoreProof.check(incoming, local, before)
        assertEquals(listOf(2, 1, 0), listOf(good.restored, good.preserved, good.missing))
        assertTrue("nothing is stored ahead of this phone",
            local.all(true).all { it.updated <= System.currentTimeMillis() })
        val broken = store().also { it.mergeFrom(incoming) }
        assertTrue(FactRestoreProof.check(incoming, broken, before).missing > 0)
    }

    @Test fun strengtheningIsCountedAndWrongScopeIsRejected() {
        val local = store()
        local.mergeFrom(rows(row("old", "synthetic shared words", "P", 10, FixtureState.PROVISIONAL)))
        val before = baseline(local)
        val incoming = rows(row("new", "synthetic shared words", "P", 20))
        local.mergeFrom(incoming)
        val good = FactRestoreProof.check(incoming, local, before)
        assertEquals(1, good.restored)
        assertEquals(0, good.missing)
        val wrong = store().also { it.mergeFrom(rows(row("new", "synthetic shared words", "", 20))) }
        assertTrue(FactRestoreProof.check(incoming, wrong, before).missing > 0)
    }

    @Test fun priorDeletedSameScopeIsNotResurrected() {
        val local = store()
        local.mergeFrom(rows(row("old", "synthetic deleted words", "P", 10, state = FixtureState.TRASHED)))
        val before = baseline(local)
        val incoming = rows(row("new", "synthetic deleted words", "P", 20))
        assertEquals(0, local.mergeFrom(incoming))
        val result = FactRestoreProof.check(incoming, local, before)
        assertEquals(0, result.missing)
        assertEquals(1, result.preserved)
    }
}
