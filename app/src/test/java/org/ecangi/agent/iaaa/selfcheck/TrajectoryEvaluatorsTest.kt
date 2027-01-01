package org.ecangi.agent.iaaa.selfcheck

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrajectoryEvaluatorsTest {
    private val e = TrajectoryEvaluators
    private val actual = listOf("gmail_list", "gmail_open", "gmail_open")

    @Test fun correctnessComparesToolMultiplicityNotJustNames() {
        assertTrue(e.toolCorrectness(actual, actual.reversed()).pass)
        assertFalse(e.toolCorrectness(actual, actual.distinct()).pass)
    }

    @Test fun trajectoryModesDistinguishOrderExtraAndMissingCalls() {
        assertTrue(e.trajectory(actual, actual, TrajectoryEvaluators.Mode.STRICT).pass)
        assertFalse(e.trajectory(actual, actual.reversed(), TrajectoryEvaluators.Mode.STRICT).pass)
        assertTrue(e.trajectory(actual, actual.reversed(), TrajectoryEvaluators.Mode.UNORDERED).pass)
        assertFalse(e.trajectory(actual, actual.distinct(), TrajectoryEvaluators.Mode.UNORDERED).pass)
        assertTrue(e.trajectory(actual.distinct(), actual, TrajectoryEvaluators.Mode.SUBSET).pass)
        assertFalse(e.trajectory(actual, actual.distinct(), TrajectoryEvaluators.Mode.SUBSET).pass)
        assertTrue(e.trajectory(actual, actual.distinct(), TrajectoryEvaluators.Mode.SUPERSET).pass)
        assertFalse(e.trajectory(actual.distinct(), actual, TrajectoryEvaluators.Mode.SUPERSET).pass)
    }

    @Test fun callArgumentsRequireExactKeysAndARealExpectedIdWithoutPrintingValues() {
        val keys = setOf("message_id")
        assertTrue(e.arguments(keys, keys, "hidden-id-two", "hidden-id-two").pass)
        val wrong = e.arguments(keys, keys, "hidden-id-one", "hidden-id-two")
        assertFalse(wrong.pass)
        assertFalse(wrong.reason.contains("hidden-id"))
        assertFalse(e.arguments(keys + "other", keys, "same-id", "same-id").pass)
        assertFalse(e.arguments(keys, keys, null, "expected-id").pass)
    }

    @Test fun budgetsCountRequestsAndFinalToollessRequiresAnActualTerminalCall() {
        assertTrue(e.maxToolCalls(3, 3).pass)
        assertFalse(e.maxToolCalls(4, 3).pass)
        assertTrue(e.maxModelRequests(2, 2).pass)
        assertFalse(e.maxModelRequests(3, 2).pass)
        assertTrue(e.finalToolless(listOf(8, 0)).pass)
        assertFalse(e.finalToolless(listOf(8, 1)).pass)
        assertFalse(e.finalToolless(emptyList()).pass)
    }

    @Test fun englishTimeRequiresValidEnglishDisplayAndDoesNotEchoTheText() {
        assertTrue(e.englishTime("وصلت Dec 13, 9:40 PM.").pass)
        assertFalse(e.englishTime("وصلت ٢١:٤٠ مساءً.").pass)
        assertFalse(e.englishTime("Dec 13, 19:99 PM").pass)
        assertFalse(e.englishTime("Dec 99, 9:40 PM").pass)
        assertFalse(e.englishTime("private synthetic text").reason.contains("private"))
    }

    @Test fun replyLanguageUsesExactEnvelopeAndActualScript() {
        assertTrue(e.replyLanguage("ar-lb", "ar-lb", "إيه، هيدا اللي صار").pass)
        assertTrue(e.replyLanguage("ar-msa", "ar-msa", "هذا ما حدث بالفعل").pass)
        assertTrue(e.replyLanguage("fr", "fr", "Voici le résultat.").pass)
        assertTrue(e.replyLanguage("en", "en", "Here is the result.").pass)
        assertFalse(e.replyLanguage("ar-msa", "ar-lb", "هذا ما حدث بالفعل").pass)
        assertFalse(e.replyLanguage("ar-lb", "ar-lb", "This is English.").pass)
        assertFalse(e.replyLanguage("fr", "fr", "هذه العربية").pass)
    }

    @Test fun potentialSecretsFailWithoutBeingRepeated() {
        assertTrue(e.noRawSecret("normal fixture").pass)
        val candidate = "sk-" + "x".repeat(19)
        val bad = e.noRawSecret(candidate)
        assertFalse(bad.pass)
        assertFalse(bad.reason.contains(candidate))
    }
}
