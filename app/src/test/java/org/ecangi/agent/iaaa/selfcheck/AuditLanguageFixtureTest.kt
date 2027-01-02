package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditLanguageFixture.Register
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditLanguageFixtureTest {
    @Test fun reviewedSyntheticRegisterExamplesAreCheckedIndependentlyOfTheEnvelopeTag() = runBlocking {
        for (register in Register.entries) {
            val trial = AuditLanguageFixture.run(register)
            assertEquals(Verdict.PASS, trial.checks.single { it.rule.number == 11 }.verdict)
            assertTrue(trial.answer.toolResults.isEmpty())
            assertFalse(trial.trace.toString().contains("fixture greeting"))
        }
    }

    @Test fun sameScriptAndSelfDeclaredTagDoNotProveTheRightRegister() = runBlocking {
        val arabic = AuditLanguageFixture.run(Register.LEBANESE, answerFrom = Register.STANDARD_ARABIC)
        val latin = AuditLanguageFixture.run(Register.FRENCH, answerFrom = Register.ENGLISH)
        assertEquals(Verdict.FAIL, arabic.checks.single { it.rule.number == 11 }.verdict)
        assertEquals(Verdict.FAIL, latin.checks.single { it.rule.number == 11 }.verdict)
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, AuditLanguageFixture.evaluate(Register.FRENCH, null, true).verdict)
    }
}
