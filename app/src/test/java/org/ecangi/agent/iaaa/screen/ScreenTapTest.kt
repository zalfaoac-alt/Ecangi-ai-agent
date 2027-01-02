package org.ecangi.agent.iaaa.screen

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTapTest {
    private fun element(label: String = "Settings") =
        ScreenElement(1, label, "Button", 10, 20, 110, 60, true, false, false)

    private fun arguments(value: Any = 1) = JSONObject().put("index", value)

    private fun assertFailure(result: String, reason: String): JSONObject {
        val json = JSONObject(result)
        assertFalse(json.getBoolean("ok"))
        assertEquals(reason, json.getJSONObject("error").getString("code"))
        assertEquals(reason, json.getString("failureReason"))
        return json.getJSONObject("error")
    }

    @Test fun invalidOrUnpublishedIndexDoesNotLookUpOrTap() = runTest {
        val badArguments = listOf(JSONObject(), arguments("1"), arguments(1.8), arguments(-1),
            arguments(true), arguments(121), arguments(4_294_967_297L), arguments(JSONObject.NULL))
        for (input in badArguments) {
            val out = ScreenTap.execute(input, { error("must not look up invalid index") }, { null },
                { error("must not dispatch") }, { error("must not observe") })
            assertFailure(out, "INVALID_ARGUMENT")
        }
    }

    @Test fun missingSettingsIndexAsksForFreshScreenWithoutDispatch() = runTest {
        val out = ScreenTap.execute(arguments(), { null }, { null },
            { error("must not dispatch") }, { error("must not observe") })
        assertTrue(assertFailure(out, "NOT_FOUND").getString("message").contains("screen again"))
    }

    @Test fun anActHeDidNotAllowNeverDispatchesOrLeaksLabel() = runTest {
        val label = "Delete contact Example Person"
        val out = ScreenTap.execute(arguments(), { element(label) }, { ScreenPolicy.error("NEEDS_OWNER", "no") },
            { error("must not dispatch") }, { error("must not observe") })
        assertFailure(out, "NEEDS_OWNER")
        assertFalse(out.contains(label))
    }

    @Test fun aResetButtonIsNeitherAskedNorPressed() = runTest {
        for (label in listOf("Erase all data", "إعادة ضبط المصنع")) assertFailure(
            ScreenTap.execute(arguments(), { element(label) },
            { error("must not ask") }, { error("must not dispatch") }, { error("must not observe") }),
                "OWNER_ABSOLUTE_BAN")
    }

    @Test fun changedScreenIsNotReportedAsAnAndroidDispatchRejection() = runTest {
        val out = ScreenTap.execute(arguments(), { element() }, { null },
            { TapDispatch.STALE_SCREEN }, { error("must not observe") })
        assertFailure(out, "TAP_SCREEN_CHANGED")
    }

    @Test fun rejectedAndUnconfirmedDispatchesDoNotObserveOrRetry() = runTest {
        for ((state, code) in listOf(TapDispatch.REJECTED to "TAP_REJECTED",
            TapDispatch.UNCONFIRMED to "TAP_OUTCOME_UNVERIFIED")) {
            var attempts = 0
            val out = ScreenTap.execute(arguments(), { element() }, { null },
                { attempts++; state }, { error("must not observe") })
            assertEquals(1, attempts)
            assertFailure(out, code)
        }
    }

    @Test fun completedGestureWithoutReadableResultIsNotSuccess() = runTest {
        val tooLittle = listOf(ScreenPolicy.toJson("com.android.settings", emptyList()),
            ScreenPolicy.error("PERMISSION_DENIED", "private"), "not a screen result")
        for (next in tooLittle) {
            val out = ScreenTap.execute(arguments(), { element() }, { null }, { TapDispatch.COMPLETED }, { next })
            assertFailure(out, "TAP_OUTCOME_UNVERIFIED")
            assertFalse(out.contains("private"))
        }
    }

    @Test fun readableResultSeparatesCompletedGestureFromGoalVerification() = runTest {
        val out = ScreenTap.execute(arguments(1L), { element() }, { null }, { TapDispatch.COMPLETED },
            { ScreenPolicy.toJson("com.android.settings", listOf(element("Network"))) })
        val json = JSONObject(out)
        assertTrue(json.getBoolean("gesture_completed"))
        assertTrue(json.getString("note").contains("verify the requested change"))
        assertEquals("Network", json.getJSONArray("elements").getJSONObject(0).getString("text"))
    }

    @Test fun nonClickableOrDifferentIndexNeverReachesTheGestureDispatcher() = runTest {
        var calls = 0
        for (target in listOf(element().copy(clickable = false), element().copy(index = 2))) {
            val out = ScreenTap.execute(arguments(), { target }, { null }, { calls++; TapDispatch.COMPLETED },
                { ScreenPolicy.toJson("com.android.settings", listOf(element())) })
            assertFailure(out, "TAP_SCREEN_CHANGED")
        }
        assertEquals(0, calls)
    }

    @Test fun stringSuccessFromObservationCannotCertifyGestureOutcome() = runTest {
        val out = ScreenTap.execute(arguments(), { element() }, { null }, { TapDispatch.COMPLETED },
            { """{"ok":"true","elements":[{}]}""" })
        assertFailure(out, "TAP_OUTCOME_UNVERIFIED")
    }
}
