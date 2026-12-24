package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.BackupTarget.CLOUD
import org.ecangi.agent.iaaa.deepmemory.BackupTarget.FOLDER
import org.ecangi.agent.iaaa.deepmemory.BackupTarget.OFFLINE
import org.ecangi.agent.iaaa.deepmemory.BackupTarget.PHONE
import org.ecangi.agent.iaaa.deepmemory.Credential.CODE_ONE
import org.ecangi.agent.iaaa.deepmemory.Credential.PASSPHRASE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryReadinessTest {
    private val day = 86_400_000L
    private val now = 1_000 * day
    private val both = setOf(PASSPHRASE, CODE_ONE)
    private fun copy(away: Boolean, age: Long = 0, failing: Long = 0) =
        TargetStatus(true, away, now - age * day, failing)
    private val good = mapOf(PHONE to copy(false), FOLDER to copy(false), CLOUD to copy(true))
    private fun missing(enrolled: Set<Credential> = both, verified: Set<Credential> = both,
                        targets: Map<BackupTarget, TargetStatus> = good, problem: BackupProblem? = null) =
        RecoveryReadiness.missing(enrolled, verified, targets, problem, now)

    @Test fun protectionIsActiveOnlyWhenEverythingWasEnrolledAndChecked() {
        assertTrue(missing().isEmpty())
        assertEquals(setOf(Missing.CREDENTIAL_CHECK), missing(verified = setOf(CODE_ONE)))
        assertEquals(setOf(Missing.SECOND_CREDENTIAL), missing(setOf(CODE_ONE), setOf(CODE_ONE)))
        assertEquals(setOf(Missing.SECOND_CREDENTIAL, Missing.CREDENTIAL_CHECK), missing(emptySet(), emptySet()))
        assertEquals(setOf(Missing.BACKUP_WORKS), missing(problem = BackupProblem.TOO_LARGE))
    }

    @Test fun aCredentialThatOpensOnlyOlderCopiesIsSaid() = assertEquals(setOf(Missing.CREDENTIAL_CHECK),
        RecoveryReadiness.missing(both, both, good, null, now, setOf(Credential.CODE_TWO)))

    @Test fun copiesInsideThePhoneAreNeverEnough() {
        assertEquals(setOf(Missing.SECOND_COPY, Missing.COPY_AWAY_FROM_PHONE),
            missing(targets = mapOf(PHONE to copy(false))))
        assertEquals(setOf(Missing.COPY_AWAY_FROM_PHONE), missing(targets =
            mapOf(FOLDER to copy(false), BackupTarget.SECOND_FOLDER to copy(false))))
        assertEquals(setOf(Missing.SECOND_COPY), missing(targets = mapOf(CLOUD to copy(true))))
    }

    @Test fun onePlaceChosenTwiceIsOneCopy() {
        val folder = copy(true).copy(places = setOf("x|Eagle"))
        fun with(place: String) = missing(targets = mapOf(FOLDER to folder,
            BackupTarget.SECOND_FOLDER to folder.copy(places = setOf(place))))
        assertEquals(setOf(Missing.SECOND_COPY), with("x|Eagle"))
        assertTrue(with("x|Other").isEmpty())
    }

    @Test fun anOldOrFailingCopyIsSaid() {
        assertEquals(setOf(Missing.FRESH_COPY),
            missing(targets = mapOf(FOLDER to copy(false), CLOUD to copy(true, age = 8))))
        assertTrue(missing(targets = mapOf(FOLDER to copy(false), OFFLINE to copy(true, age = 80))).isEmpty())
        assertEquals(setOf(Missing.FRESH_COPY),
            missing(targets = mapOf(FOLDER to copy(false), OFFLINE to copy(true, age = 91))))
        assertEquals(setOf(Missing.BACKUP_WORKS), missing(targets = good + (FOLDER to copy(false, failing = now))))
    }

    @Test fun aClockThatWasAheadNeverSilencesTheWarning() {
        val ahead = now + 400 * day
        assertTrue(RecoveryReadiness.shouldAlert(listOf(ahead), 0, now))
        assertTrue(RecoveryReadiness.shouldAlert(listOf(now - 9 * day), ahead, now))
        assertFalse(RecoveryReadiness.shouldAlert(listOf(0), ahead, now))
        assertEquals("told once, then the usual rhythm", false, RecoveryReadiness.shouldAlert(listOf(ahead), now, now))
    }

    @Test fun aCopyDatedInTheFutureIsNotCalledFresh() {
        assertEquals(setOf(Missing.FRESH_COPY),
            missing(targets = mapOf(FOLDER to copy(false), CLOUD to copy(true, age = -400))))
        assertTrue(RecoveryReadiness.passed(now + day, now, day))
        assertFalse(RecoveryReadiness.passed(now - day, now, day))
        assertTrue(RecoveryReadiness.passed(now - day - 1, now, day))
        // A copy that ended a moment after the comparison began is an ordinary fresh one.
        val justNow = TargetStatus(true, true, now + 1_000, 0)
        assertTrue(missing(targets = mapOf(FOLDER to copy(false), CLOUD to justNow)).isEmpty())
    }

    @Test fun heIsToldAfterTwoDaysAndNotEveryDay() {
        assertFalse(RecoveryReadiness.shouldAlert(listOf(0, now - day), 0, now))
        assertTrue(RecoveryReadiness.shouldAlert(listOf(0, now - 2 * day), 0, now))
        assertFalse(RecoveryReadiness.shouldAlert(listOf(now - 9 * day), now - 2 * day, now))
        assertTrue(RecoveryReadiness.shouldAlert(listOf(now - 9 * day), now - 3 * day, now))
    }
}
